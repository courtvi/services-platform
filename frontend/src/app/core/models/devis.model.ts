// Contrat de devis-service (/api/devis) : un devis (en-tête stable) et ses versions successives.
// Seule la dernière version évolue ; les précédentes restent consultables en lecture seule.

export type StatutVersion = 'BROUILLON' | 'ENVOYEE' | 'ACCEPTEE' | 'REFUSEE' | 'EXPIREE' | 'REMPLACEE';

export interface LigneDevis {
  id: number;
  produitId: number;
  name: string;              // copié du produit au moment de l'ajout
  quantite: number;
  prixUnitaireHT: number;
  tauxTVA: number;
  totalLigneHT: number;
  totalLigneTTC: number;
}

export interface VersionDevis {
  id: number;
  numeroVersion: number;
  statut: StatutVersion;
  dateEmission: string | null;   // fixée à l'envoi
  dateValidite: string | null;   // fixée à l'envoi
  commentaire: string | null;
  totalHT: number | null;        // figés à l'envoi, null en brouillon
  totalTVA: number | null;
  totalTTC: number | null;
  lignes: LigneDevis[];       // produits du catalogue
  services?: LigneService[];  // prestations saisies à la main (table dédiée) ; absent si devis-service est plus ancien que le front
}

/** Prestation forfaitaire saisie à la main (pose, livraison…) : sans quantité, indépendante du catalogue. */
export interface LigneService {
  id: number;
  libelle: string;
  montantHT: number;
  tauxTVA: number;
  montantTTC: number;
}

export interface Devis {
  id: number;
  reference: string;
  clientId: number;
  dateCreation: string;
  versions: VersionDevis[];
}

export interface DevisRequest {
  clientId: number;
}

/** Produit du catalogue : prix, nom et TVA sont lus par devis-service dans produit-service. */
export interface LigneDevisRequest {
  produitId: number;
  quantite: number;
}

/** Prestation forfaitaire saisie à la main. */
export interface ServiceRequest {
  libelle: string;
  montantHT: number;
  tauxTVA: number;
}

export interface EnvoiRequest {
  joursValidite: number;
  commentaire: string | null;
}

/** Création d'un client dans client-service (prénom et nom obligatoires). */
export interface ClientRequest {
  firstName: string;
  lastName: string;
  telephone: string | null;
  mail: string | null;
  adresse: string | null;
}

/** Client tel que renvoyé par client-service (/api/clients, rôle ADMIN). */
export interface Client {
  id: number;
  firstName: string;
  lastName: string;
  telephone: string | null;
  mail: string | null;
  adresse: string | null;
}

/** Produit tel que renvoyé par produit-service (/api/products). */
export interface ProduitCatalogue {
  id: number;
  name: string;
  description: string | null;
  price: number;
  tauxTVA: number;
  catalogue?: string | null;   // regroupement du back-office (Miel, Vin, Boulangerie…)
}
