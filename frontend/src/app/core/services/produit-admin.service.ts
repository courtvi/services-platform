import { inject, Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { ProduitCatalogue } from '../models/devis.model';
import { environment } from '../../environments/environment';

/** Données d'un produit envoyées à produit-service (création ou modification). */
export interface ProduitRequest {
  name: string;
  description: string | null;
  price: number;
  tauxTVA: number;
  catalogue: string | null;
}

/** Catalogue de produit-service (/api/products) : lecture publique, écriture réservée au rôle ADMIN. */
@Injectable({ providedIn: 'root' })
export class ProduitAdminService {
  private readonly http = inject(HttpClient);
  private readonly apiUrl = environment.apiUrl + '/api/products';

  lister(): Observable<ProduitCatalogue[]> {
    return this.http.get<ProduitCatalogue[]>(this.apiUrl);
  }

  creer(request: ProduitRequest): Observable<ProduitCatalogue> {
    return this.http.post<ProduitCatalogue>(this.apiUrl, request);
  }

  modifier(id: number, request: ProduitRequest): Observable<ProduitCatalogue> {
    return this.http.put<ProduitCatalogue>(`${this.apiUrl}/${id}`, request);
  }

  supprimer(id: number): Observable<void> {
    return this.http.delete<void>(`${this.apiUrl}/${id}`);
  }
}

/** Prix TTC arrondi au centime. */
export function prixTTC(p: Pick<ProduitCatalogue, 'price' | 'tauxTVA'>): number {
  return Math.round(p.price * (1 + p.tauxTVA / 100) * 100) / 100;
}

/** Libellé affiché : la description si elle existe, sinon le code. */
export function libelleProduit(p: Pick<ProduitCatalogue, 'name' | 'description'>): string {
  return p.description?.trim() || p.name;
}

/** Filtre de catalogue : tous les produits, ceux sans catalogue, ou un catalogue précis. */
export const TOUS = '__tous__';
export const SANS_CATALOGUE = '__sans__';

export interface TagCatalogue {
  cle: string;
  libelle: string;
  nombre: number;
}

/** Tags affichés au-dessus du tableau : « Tous », puis chaque catalogue (ordre alphabétique), puis « Sans catalogue ». */
export function tagsCatalogues(produits: Pick<ProduitCatalogue, 'catalogue'>[]): TagCatalogue[] {
  const compte = new Map<string, number>();
  let sans = 0;
  for (const p of produits) {
    const c = p.catalogue?.trim();
    if (c) compte.set(c, (compte.get(c) ?? 0) + 1); else sans++;
  }
  const tags: TagCatalogue[] = [{ cle: TOUS, libelle: 'Tous', nombre: produits.length }];
  [...compte.keys()].sort((a, b) => a.localeCompare(b, 'fr'))
    .forEach((c) => tags.push({ cle: c, libelle: c, nombre: compte.get(c)! }));
  if (sans > 0) tags.push({ cle: SANS_CATALOGUE, libelle: 'Sans catalogue', nombre: sans });
  return tags;
}

export function dansCatalogue(p: Pick<ProduitCatalogue, 'catalogue'>, filtre: string): boolean {
  if (filtre === TOUS) return true;
  const c = p.catalogue?.trim() || null;
  return filtre === SANS_CATALOGUE ? c === null : c === filtre;
}

/** Découpe une liste en pages (taille 0 = tout sur une page). Page demandée ramenée dans les bornes. */
export function paginer<T>(liste: T[], page: number, taille: number): { elements: T[]; page: number; pages: number } {
  if (taille <= 0) return { elements: liste, page: 1, pages: 1 };
  const pages = Math.max(1, Math.ceil(liste.length / taille));
  const p = Math.min(Math.max(1, page), pages);
  return { elements: liste.slice((p - 1) * taille, p * taille), page: p, pages };
}
