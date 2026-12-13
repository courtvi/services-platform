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
