import { inject, Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable } from 'rxjs';
import { map } from 'rxjs/operators';
import {
  Client, ClientRequest, Devis, DevisRequest, EnvoiRequest, LigneDevisRequest, ProduitCatalogue, ServiceRequest, StatutVersion, VersionDevis
} from '../models/devis.model';
import { environment } from '../../environments/environment';

/** Appels à devis-service, client-service et produit-service pour le back-office des devis. */
@Injectable({ providedIn: 'root' })
export class DevisService {
  private readonly http = inject(HttpClient);
  private readonly apiUrl = environment.apiUrl + '/api/devis';

  lister(): Observable<Devis[]> {
    return this.http.get<Devis[]>(this.apiUrl);
  }

  detail(id: number): Observable<Devis> {
    return this.http.get<Devis>(`${this.apiUrl}/${id}`);
  }

  creer(request: DevisRequest): Observable<Devis> {
    return this.http.post<Devis>(this.apiUrl, request);
  }

  ajouterLigne(id: number, request: LigneDevisRequest): Observable<Devis> {
    return this.http.post<Devis>(`${this.apiUrl}/${id}/lignes`, request);
  }

  modifierQuantite(id: number, ligneId: number, quantite: number): Observable<Devis> {
    return this.http.patch<Devis>(`${this.apiUrl}/${id}/lignes/${ligneId}`, { quantite });
  }

  supprimerLigne(id: number, ligneId: number): Observable<Devis> {
    return this.http.delete<Devis>(`${this.apiUrl}/${id}/lignes/${ligneId}`);
  }

  ajouterService(id: number, request: ServiceRequest): Observable<Devis> {
    return this.http.post<Devis>(`${this.apiUrl}/${id}/services`, request);
  }

  modifierQuantiteService(id: number, serviceId: number, quantite: number): Observable<Devis> {
    return this.http.patch<Devis>(`${this.apiUrl}/${id}/services/${serviceId}`, { quantite });
  }

  supprimerService(id: number, serviceId: number): Observable<Devis> {
    return this.http.delete<Devis>(`${this.apiUrl}/${id}/services/${serviceId}`);
  }

  /** Envoie la version brouillon ; « email » : résultat de l'e-mail au client (en-tête X-Devis-Email). */
  envoyer(id: number, request: EnvoiRequest): Observable<{ devis: Devis; email: string | null }> {
    return this.http.post<Devis>(`${this.apiUrl}/${id}/envoyer`, request, { observe: 'response' })
      .pipe(map((r) => ({ devis: r.body as Devis, email: r.headers.get('X-Devis-Email') })));
  }

  accepter(id: number): Observable<Devis> {
    return this.http.post<Devis>(`${this.apiUrl}/${id}/accepter`, {});
  }

  refuser(id: number): Observable<Devis> {
    return this.http.post<Devis>(`${this.apiUrl}/${id}/refuser`, {});
  }

  nouvelleVersion(id: number): Observable<Devis> {
    return this.http.post<Devis>(`${this.apiUrl}/${id}/versions`, {});
  }

  clients(): Observable<Client[]> {
    return this.http.get<Client[]>(environment.apiUrl + '/api/clients');
  }

  creerClient(request: ClientRequest): Observable<Client> {
    return this.http.post<Client>(environment.apiUrl + '/api/clients', request);
  }

  produits(): Observable<ProduitCatalogue[]> {
    return this.http.get<ProduitCatalogue[]>(environment.apiUrl + '/api/products');
  }
}

// ----------------------------------------------------------------------------- règles d'affichage

/** Statut affiché : une version envoyée dont la date de validité est dépassée apparaît « expirée ». */
export type StatutAffiche = StatutVersion;

export const LIBELLES_STATUT: Record<StatutVersion, string> = {
  BROUILLON: 'Brouillon',
  ENVOYEE: 'Envoyée',
  ACCEPTEE: 'Acceptée',
  REFUSEE: 'Refusée',
  EXPIREE: 'Expirée',
  REMPLACEE: 'Remplacée'
};

/** Date du jour au format ISO (AAAA-MM-JJ), comme les dates renvoyées par l'API. */
export function aujourdhui(maintenant: Date = new Date()): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${maintenant.getFullYear()}-${p(maintenant.getMonth() + 1)}-${p(maintenant.getDate())}`;
}

export function versionCourante(devis: Devis): VersionDevis | undefined {
  return devis.versions.reduce<VersionDevis | undefined>(
    (der, v) => (!der || v.numeroVersion > der.numeroVersion ? v : der), undefined);
}

export function statutAffiche(v: VersionDevis, jour: string = aujourdhui()): StatutAffiche {
  if (v.statut === 'ENVOYEE' && v.dateValidite && v.dateValidite < jour) return 'EXPIREE';
  return v.statut;
}

/** Jours restants avant la fin de validité (0 = dernier jour), ou null sans date. */
export function joursRestants(v: VersionDevis, jour: string = aujourdhui()): number | null {
  if (!v.dateValidite) return null;
  const ms = Date.parse(v.dateValidite + 'T00:00:00') - Date.parse(jour + 'T00:00:00');
  return Math.round(ms / 86_400_000);
}

/** Nombre de lignes d'une version : produits et prestations. */
export function nbLignes(v: VersionDevis): number {
  return v.lignes.length + (v.services?.length ?? 0);
}

/** Totaux : figés à l'envoi ; en brouillon, recalculés à partir des produits et prestations (provisoires). */
export function totaux(v: VersionDevis): { ht: number; tva: number; ttc: number; provisoire: boolean } {
  if (v.totalTTC != null && v.totalHT != null && v.totalTVA != null) {
    return { ht: v.totalHT, tva: v.totalTVA, ttc: v.totalTTC, provisoire: false };
  }
  const elements = [...v.lignes, ...(v.services ?? [])];
  const ht = elements.reduce((s, l) => s + l.totalLigneHT, 0);
  const ttc = elements.reduce((s, l) => s + l.totalLigneTTC, 0);
  return { ht, tva: ttc - ht, ttc, provisoire: true };
}

/** Message du résultat de l'e-mail envoyé au client avec le devis (code renvoyé par devis-service). */
export function messageEmail(code: string | null, adresse?: string | null): { ok: boolean; texte: string } {
  switch (code) {
    case 'envoye': return { ok: true, texte: `Devis envoyé par e-mail${adresse ? ' à ' + adresse : ''}.` };
    case 'client-sans-email': return { ok: false, texte: 'Devis enregistré comme envoyé, mais le client n\'a pas d\'adresse e-mail : aucun e-mail n\'est parti.' };
    case 'client-introuvable': return { ok: false, texte: 'Devis enregistré comme envoyé, mais le client est introuvable : aucun e-mail n\'est parti.' };
    case 'echec': return { ok: false, texte: 'Devis enregistré comme envoyé, mais l\'e-mail n\'a pas pu partir (serveur de messagerie ou client-service injoignable).' };
    default: return { ok: false, texte: 'Devis enregistré comme envoyé. Résultat de l\'e-mail inconnu.' };
  }
}

/** Message lisible d'une erreur HTTP : devis-service renvoie le motif en texte (400 / 409). */
export function messageErreur(e: unknown): string {
  if (e instanceof HttpErrorResponse) {
    if (typeof e.error === 'string' && e.error.trim()) return e.error;
    if (e.status === 403) return 'Accès refusé : la gestion des devis est réservée aux administrateurs.';
    if (e.status === 404) return 'Devis introuvable.';
    if (e.status === 0) return 'Service injoignable. Réessayez dans un instant.';
    return `Erreur ${e.status}`;
  }
  return e instanceof Error ? e.message : 'Erreur inattendue';
}

export function nomClient(c: Client | undefined, clientId: number): string {
  if (!c) return `Client n° ${clientId}`;
  return [c.firstName, c.lastName].filter(Boolean).join(' ') || `Client n° ${clientId}`;
}
