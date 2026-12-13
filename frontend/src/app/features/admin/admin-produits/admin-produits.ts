import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { CurrencyPipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Observable } from 'rxjs';
import { ProduitCatalogue } from '../../../core/models/devis.model';
import { messageErreur } from '../../../core/services/devis.service';
import { libelleProduit, prixTTC, ProduitAdminService } from '../../../core/services/produit-admin.service';

/** Back-office du catalogue : créer, modifier et supprimer les produits de produit-service. */
@Component({
  selector: 'app-admin-produits',
  imports: [CurrencyPipe, DecimalPipe, FormsModule],
  templateUrl: './admin-produits.html',
  styleUrls: ['../admin-devis.css', './admin-produits.css']
})
export class AdminProduits implements OnInit {
  private readonly produitService = inject(ProduitAdminService);

  readonly tauxTVA = [20, 10, 5.5, 2.1, 0];
  readonly libelle = libelleProduit;
  readonly ttc = prixTTC;

  produits = signal<ProduitCatalogue[]>([]);
  chargement = signal(true);
  actionEnCours = signal(false);
  error = signal<string | null>(null);
  info = signal<string | null>(null);
  recherche = signal('');

  // Formulaire (création si enEdition() === null, sinon modification de ce produit)
  formulaireOuvert = signal(false);
  enEdition = signal<ProduitCatalogue | null>(null);
  code = signal('');
  description = signal('');
  prix = signal<number | null>(null);
  tva = signal(20);

  /** Produit dont la suppression attend confirmation. */
  aSupprimer = signal<number | null>(null);

  produitsAffiches = computed(() => {
    const terme = this.recherche().trim().toLowerCase();
    return [...this.produits()]
      .filter((p) => !terme || `${p.name} ${p.description ?? ''}`.toLowerCase().includes(terme))
      .sort((a, b) => libelleProduit(a).localeCompare(libelleProduit(b), 'fr'));
  });

  ngOnInit(): void {
    this.charger();
  }

  charger(): void {
    this.chargement.set(true);
    this.produitService.lister().subscribe({
      next: (produits) => { this.produits.set(produits); this.chargement.set(false); },
      error: (e) => { this.error.set(messageErreur(e)); this.chargement.set(false); }
    });
  }

  ouvrirCreation(): void {
    this.enEdition.set(null);
    this.code.set('');
    this.description.set('');
    this.prix.set(null);
    this.tva.set(20);
    this.ouvrirFormulaire();
  }

  ouvrirEdition(p: ProduitCatalogue): void {
    this.enEdition.set(p);
    this.code.set(p.name);
    this.description.set(p.description ?? '');
    this.prix.set(p.price);
    this.tva.set(Number(p.tauxTVA));
    this.ouvrirFormulaire();
  }

  private ouvrirFormulaire(): void {
    this.aSupprimer.set(null);
    this.info.set(null);
    this.error.set(null);
    this.formulaireOuvert.set(true);
  }

  fermerFormulaire(): void {
    this.formulaireOuvert.set(false);
    this.enEdition.set(null);
  }

  formulaireValide(): boolean {
    const prix = this.prix();
    return !!this.code().trim() && prix !== null && Number(prix) >= 0;
  }

  enregistrer(): void {
    if (!this.formulaireValide()) return;
    const request = {
      name: this.code().trim(),
      description: this.description().trim() || null,
      price: Number(this.prix()),
      tauxTVA: Number(this.tva())
    };
    const edite = this.enEdition();
    this.executer(
      edite ? this.produitService.modifier(edite.id, request) : this.produitService.creer(request),
      edite ? `Produit « ${libelleProduit(request)} » modifié.` : `Produit « ${libelleProduit(request)} » ajouté au catalogue.`,
      () => this.fermerFormulaire()
    );
  }

  demanderSuppression(p: ProduitCatalogue): void {
    this.info.set(null);
    this.aSupprimer.set(p.id);
  }

  supprimer(p: ProduitCatalogue): void {
    this.executer(this.produitService.supprimer(p.id), `Produit « ${libelleProduit(p)} » supprimé.`,
      () => this.aSupprimer.set(null));
  }

  private executer(action: Observable<unknown>, succes: string, apres: () => void): void {
    this.actionEnCours.set(true);
    this.error.set(null);
    this.info.set(null);
    action.subscribe({
      next: () => {
        this.actionEnCours.set(false);
        this.info.set(succes);
        apres();
        this.charger();
      },
      error: (e) => {
        this.actionEnCours.set(false);
        this.error.set(messageErreur(e));
      }
    });
  }
}
