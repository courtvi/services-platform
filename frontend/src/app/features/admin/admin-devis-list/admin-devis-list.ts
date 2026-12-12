import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { forkJoin, of } from 'rxjs';
import { catchError, switchMap } from 'rxjs/operators';
import { Client, Devis, StatutVersion, VersionDevis } from '../../../core/models/devis.model';
import {
  DevisService, LIBELLES_STATUT, joursRestants, messageErreur, nomClient, statutAffiche, totaux, versionCourante
} from '../../../core/services/devis.service';

type Filtre = 'TOUS' | 'BROUILLON' | 'ENVOYEE' | 'ACCEPTEE' | 'REFUSEE' | 'EXPIREE';

interface LigneListe {
  devis: Devis;
  version: VersionDevis;
  statut: StatutVersion;
  client: string;
  totalTTC: number;
  provisoire: boolean;
  joursRestants: number | null;
}

@Component({
  selector: 'app-admin-devis-list',
  imports: [CurrencyPipe, DatePipe, FormsModule, RouterLink],
  templateUrl: './admin-devis-list.html',
  styleUrls: ['../admin-devis.css', './admin-devis-list.css']
})
export class AdminDevisList implements OnInit {
  private readonly devisService = inject(DevisService);
  private readonly router = inject(Router);

  readonly libelles = LIBELLES_STATUT;
  readonly filtres: { id: Filtre; label: string }[] = [
    { id: 'TOUS', label: 'Tous' },
    { id: 'BROUILLON', label: 'Brouillons' },
    { id: 'ENVOYEE', label: 'Envoyés' },
    { id: 'ACCEPTEE', label: 'Acceptés' },
    { id: 'REFUSEE', label: 'Refusés' },
    { id: 'EXPIREE', label: 'Expirés' }
  ];

  loading = signal(true);
  error = signal<string | null>(null);
  devis = signal<Devis[]>([]);
  clients = signal<Map<number, Client>>(new Map());
  filtre = signal<Filtre>('TOUS');
  recherche = signal('');

  /** Message si client-service n'a pas répondu (la liste des devis reste utilisable). */
  clientsErreur = signal<string | null>(null);

  // Création d'un devis : client existant, ou nouveau client créé dans la foulée
  creationOuverte = signal(false);
  clientChoisi = signal<number | null>(null);
  nouveauClient = signal(false);
  prenom = signal('');
  nom = signal('');
  mail = signal('');
  telephone = signal('');
  adresse = signal('');
  creationEnCours = signal(false);
  creationErreur = signal<string | null>(null);

  lignes = computed<LigneListe[]>(() => {
    const clients = this.clients();
    return this.devis()
      .map((d) => {
        const v = versionCourante(d);
        if (!v) return null;
        const t = totaux(v);
        return {
          devis: d,
          version: v,
          statut: statutAffiche(v),
          client: nomClient(clients.get(d.clientId), d.clientId),
          totalTTC: t.ttc,
          provisoire: t.provisoire,
          joursRestants: v.statut === 'ENVOYEE' ? joursRestants(v) : null
        } as LigneListe;
      })
      .filter((l): l is LigneListe => l !== null)
      .sort((a, b) => b.devis.id - a.devis.id);
  });

  lignesAffichees = computed(() => {
    const f = this.filtre();
    const q = this.recherche().trim().toLowerCase();
    return this.lignes().filter((l) =>
      (f === 'TOUS' || l.statut === f) &&
      (!q || l.devis.reference.toLowerCase().includes(q) || l.client.toLowerCase().includes(q)));
  });

  indicateurs = computed(() => {
    const ls = this.lignes();
    const enAttente = ls.filter((l) => l.statut === 'ENVOYEE');
    const acceptes = ls.filter((l) => l.statut === 'ACCEPTEE');
    return {
      brouillons: ls.filter((l) => l.statut === 'BROUILLON').length,
      enAttente: enAttente.length,
      expirentBientot: enAttente.filter((l) => l.joursRestants !== null && l.joursRestants <= 3).length,
      montantEnAttente: enAttente.reduce((s, l) => s + l.totalTTC, 0),
      acceptes: acceptes.length,
      montantAccepte: acceptes.reduce((s, l) => s + l.totalTTC, 0)
    };
  });

  clientsTries = computed(() =>
    [...this.clients().values()].sort((a, b) => nomClient(a, a.id).localeCompare(nomClient(b, b.id), 'fr')));

  ngOnInit(): void {
    this.charger();
  }

  charger(): void {
    this.loading.set(true);
    this.error.set(null);
    this.clientsErreur.set(null);
    forkJoin({
      devis: this.devisService.lister(),
      // Sans client-service, la liste reste utilisable : les clients s'affichent par numéro
      clients: this.devisService.clients().pipe(catchError((e) => {
        this.clientsErreur.set(messageErreur(e));
        return of([] as Client[]);
      }))
    }).subscribe({
      next: ({ devis, clients }) => {
        this.devis.set(devis);
        this.clients.set(new Map(clients.map((c) => [c.id, c])));
        this.loading.set(false);
      },
      error: (e) => {
        this.error.set(messageErreur(e));
        this.loading.set(false);
      }
    });
  }

  compter(f: Filtre): number {
    return f === 'TOUS' ? this.lignes().length : this.lignes().filter((l) => l.statut === f).length;
  }

  ouvrirCreation(): void {
    this.clientChoisi.set(null);
    // Sans client existant, on propose directement d'en créer un
    this.nouveauClient.set(this.clients().size === 0);
    this.prenom.set(''); this.nom.set(''); this.mail.set(''); this.telephone.set(''); this.adresse.set('');
    this.creationErreur.set(null);
    this.creationOuverte.set(true);
  }

  peutCreer(): boolean {
    return this.nouveauClient()
      ? !!this.prenom().trim() && !!this.nom().trim()
      : this.clientChoisi() !== null;
  }

  /** Crée le devis (brouillon v1), après avoir créé le client s'il est nouveau, puis ouvre le devis. */
  creer(): void {
    if (!this.peutCreer() || this.creationEnCours()) return;
    const vide = (v: string) => v.trim() || null;
    const clientId$ = this.nouveauClient()
      ? this.devisService.creerClient({
          firstName: this.prenom().trim(), lastName: this.nom().trim(),
          mail: vide(this.mail()), telephone: vide(this.telephone()), adresse: vide(this.adresse())
        }).pipe(switchMap((c) => of(c.id)))
      : of(this.clientChoisi()!);
    this.creationEnCours.set(true);
    this.creationErreur.set(null);
    clientId$.pipe(switchMap((clientId) => this.devisService.creer({ clientId }))).subscribe({
      next: (d) => {
        this.creationEnCours.set(false);
        this.creationOuverte.set(false);
        this.router.navigate(['/admin/devis', d.id]);
      },
      error: (e) => {
        this.creationEnCours.set(false);
        this.creationErreur.set(messageErreur(e));
      }
    });
  }
}
