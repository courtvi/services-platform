import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { CurrencyPipe, DatePipe, DecimalPipe, LowerCasePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { forkJoin, Observable, of } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { Client, Devis, ProduitCatalogue, VersionDevis } from '../../../core/models/devis.model';
import {
  DevisService, LIBELLES_STATUT, aujourdhui, joursRestants, messageErreur, nomClient, statutAffiche, totaux, versionCourante
} from '../../../core/services/devis.service';

@Component({
  selector: 'app-admin-devis-detail',
  imports: [CurrencyPipe, DatePipe, DecimalPipe, LowerCasePipe, FormsModule, RouterLink],
  templateUrl: './admin-devis-detail.html',
  styleUrls: ['../admin-devis.css', './admin-devis-detail.css']
})
export class AdminDevisDetail implements OnInit {
  private readonly devisService = inject(DevisService);
  private readonly route = inject(ActivatedRoute);

  readonly libelles = LIBELLES_STATUT;
  readonly dureesProposees = [15, 30, 60];

  loading = signal(true);
  error = signal<string | null>(null);
  actionEnCours = signal(false);

  devis = signal<Devis | null>(null);
  client = signal<Client | undefined>(undefined);
  produits = signal<ProduitCatalogue[]>([]);
  /** Version consultée ; null = la version courante (la plus récente). */
  versionChoisie = signal<number | null>(null);

  // Ajout de ligne
  produitChoisi = signal<number | null>(null);
  quantite = signal(1);

  // Dialogue d'envoi
  envoiOuvert = signal(false);
  joursValidite = signal(30);
  commentaire = signal('');

  courante = computed(() => {
    const d = this.devis();
    return d ? versionCourante(d) : undefined;
  });

  version = computed<VersionDevis | undefined>(() => {
    const d = this.devis();
    const num = this.versionChoisie();
    if (!d) return undefined;
    return (num != null && d.versions.find((v) => v.numeroVersion === num)) || this.courante();
  });

  versionsTriees = computed(() => [...(this.devis()?.versions ?? [])].sort((a, b) => b.numeroVersion - a.numeroVersion));

  estCourante = computed(() => this.version()?.numeroVersion === this.courante()?.numeroVersion);
  statut = computed(() => (this.version() ? statutAffiche(this.version()!) : undefined));
  statutCourant = computed(() => (this.courante() ? statutAffiche(this.courante()!) : undefined));
  totauxVersion = computed(() => (this.version() ? totaux(this.version()!) : undefined));
  jours = computed(() => (this.courante() ? joursRestants(this.courante()!) : null));

  modifiable = computed(() => this.estCourante() && this.courante()?.statut === 'BROUILLON');
  peutRepondre = computed(() => this.statutCourant() === 'ENVOYEE');
  peutNouvelleVersion = computed(() => ['ENVOYEE', 'REFUSEE', 'EXPIREE'].includes(this.statutCourant() ?? ''));

  nomClient = computed(() => (this.devis() ? nomClient(this.client(), this.devis()!.clientId) : ''));

  /** Libellé lisible des produits : la description du catalogue (le nom est une clé technique). */
  libelles_produits = computed(() => new Map(this.produits().map((p) => [p.id, p.description || p.name])));

  produitsTries = computed(() =>
    [...this.produits()].sort((a, b) => (a.description || a.name).localeCompare(b.description || b.name, 'fr')));

  dateFinValidite = computed(() => {
    const fin = new Date(aujourdhui() + 'T00:00:00');
    fin.setDate(fin.getDate() + (this.joursValidite() || 0));
    return fin;
  });

  ngOnInit(): void {
    const id = Number(this.route.snapshot.paramMap.get('id'));
    this.loading.set(true);
    forkJoin({
      devis: this.devisService.detail(id),
      // Le catalogue et le client sont un plus : sans eux, le devis reste consultable
      produits: this.devisService.produits().pipe(catchError(() => of([] as ProduitCatalogue[]))),
      clients: this.devisService.clients().pipe(catchError(() => of([] as Client[])))
    }).subscribe({
      next: ({ devis, produits, clients }) => {
        this.devis.set(devis);
        this.produits.set(produits);
        this.client.set(clients.find((c) => c.id === devis.clientId));
        this.loading.set(false);
      },
      error: (e) => {
        this.error.set(messageErreur(e));
        this.loading.set(false);
      }
    });
  }

  libelleLigne(produitId: number, nom: string): string {
    return this.libelles_produits().get(produitId) ?? nom;
  }

  choisirVersion(v: VersionDevis): void {
    this.versionChoisie.set(v.numeroVersion === this.courante()?.numeroVersion ? null : v.numeroVersion);
  }

  ajouterLigne(): void {
    const produitId = this.produitChoisi();
    const quantite = Math.floor(Number(this.quantite()));
    if (produitId == null || !(quantite > 0)) return;
    this.executer(this.devisService.ajouterLigne(this.devis()!.id, { produitId, quantite }), () => {
      this.produitChoisi.set(null);
      this.quantite.set(1);
    });
  }

  supprimerLigne(ligneId: number): void {
    this.executer(this.devisService.supprimerLigne(this.devis()!.id, ligneId));
  }

  ouvrirEnvoi(): void {
    this.joursValidite.set(30);
    this.commentaire.set(this.courante()?.commentaire ?? '');
    this.envoiOuvert.set(true);
  }

  envoyer(): void {
    const jours = Math.floor(Number(this.joursValidite()));
    if (!(jours > 0)) return;
    const commentaire = this.commentaire().trim() || null;
    this.executer(this.devisService.envoyer(this.devis()!.id, { joursValidite: jours, commentaire }),
      () => this.envoiOuvert.set(false));
  }

  accepter(): void {
    if (confirm(`Confirmer que le client a accepté le devis ${this.devis()!.reference} ? Le devis devient définitif.`)) {
      this.executer(this.devisService.accepter(this.devis()!.id));
    }
  }

  refuser(): void {
    if (confirm(`Confirmer que le client a refusé le devis ${this.devis()!.reference} ?`)) {
      this.executer(this.devisService.refuser(this.devis()!.id));
    }
  }

  nouvelleVersion(): void {
    this.executer(this.devisService.nouvelleVersion(this.devis()!.id), () => this.versionChoisie.set(null));
  }

  /** Lance une action : le serveur renvoie le devis à jour, qui remplace l'affichage. */
  private executer(action: Observable<Devis>, apres?: () => void): void {
    this.actionEnCours.set(true);
    this.error.set(null);
    action.subscribe({
      next: (d) => {
        this.devis.set(d);
        this.actionEnCours.set(false);
        apres?.();
      },
      error: (e) => {
        this.error.set(messageErreur(e));
        this.actionEnCours.set(false);
      }
    });
  }
}
