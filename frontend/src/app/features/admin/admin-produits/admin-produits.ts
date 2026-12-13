import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { CurrencyPipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Observable } from 'rxjs';
import { ProduitCatalogue } from '../../../core/models/devis.model';
import { messageErreur } from '../../../core/services/devis.service';
import {
  dansCatalogue, libelleProduit, paginer, prixTTC, ProduitAdminService, SANS_CATALOGUE, tagsCatalogues, TOUS
} from '../../../core/services/produit-admin.service';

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
  readonly taillesPage = [10, 25, 50, 0];   // 0 = tout afficher

  produits = signal<ProduitCatalogue[]>([]);
  chargement = signal(true);
  actionEnCours = signal(false);
  error = signal<string | null>(null);
  info = signal<string | null>(null);
  recherche = signal('');
  filtreCatalogue = signal<string>(TOUS);
  taillePage = signal(10);
  page = signal(1);

  // Formulaire (création si enEdition() === null, sinon modification de ce produit)
  formulaireOuvert = signal(false);
  enEdition = signal<ProduitCatalogue | null>(null);
  code = signal('');
  description = signal('');
  prix = signal<number | null>(null);
  tva = signal(20);
  catalogue = signal('');

  /** Produit dont la suppression attend confirmation. */
  aSupprimer = signal<number | null>(null);

  /** Tags de catalogue (comptés sur tout le catalogue, sans tenir compte de la recherche). */
  tags = computed(() => tagsCatalogues(this.produits()));
  /** Noms des catalogues existants, proposés dans le formulaire. */
  catalogues = computed(() => this.tags().filter((t) => t.cle !== TOUS && t.cle !== SANS_CATALOGUE).map((t) => t.libelle));

  produitsAffiches = computed(() => {
    const terme = this.recherche().trim().toLowerCase();
    const filtre = this.filtreCatalogue();
    return [...this.produits()]
      .filter((p) => dansCatalogue(p, filtre))
      .filter((p) => !terme || `${p.name} ${p.description ?? ''} ${p.catalogue ?? ''}`.toLowerCase().includes(terme))
      .sort((a, b) => libelleProduit(a).localeCompare(libelleProduit(b), 'fr'));
  });

  pagination = computed(() => paginer(this.produitsAffiches(), this.page(), this.taillePage()));

  choisirCatalogue(cle: string): void {
    this.filtreCatalogue.set(cle);
    this.page.set(1);
  }

  rechercher(terme: string): void {
    this.recherche.set(terme);
    this.page.set(1);
  }

  changerTaillePage(taille: number): void {
    this.taillePage.set(Number(taille));
    this.page.set(1);
  }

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
    // nouveau produit rangé par défaut dans le catalogue affiché
    const filtre = this.filtreCatalogue();
    this.catalogue.set(filtre === TOUS || filtre === SANS_CATALOGUE ? '' : filtre);
    this.ouvrirFormulaire();
  }

  ouvrirEdition(p: ProduitCatalogue): void {
    this.enEdition.set(p);
    this.code.set(p.name);
    this.description.set(p.description ?? '');
    this.prix.set(p.price);
    this.tva.set(Number(p.tauxTVA));
    this.catalogue.set(p.catalogue ?? '');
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
      tauxTVA: Number(this.tva()),
      catalogue: this.catalogue().trim() || null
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
