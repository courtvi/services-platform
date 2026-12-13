import { HttpErrorResponse } from '@angular/common/http';
import { Devis, VersionDevis } from '../models/devis.model';
import { aujourdhui, joursRestants, messageEmail, messageErreur, nbLignes, nomClient, statutAffiche, totaux, versionCourante } from './devis.service';

function version(partiel: Partial<VersionDevis>): VersionDevis {
  return {
    id: 1, numeroVersion: 1, statut: 'BROUILLON', dateEmission: null, dateValidite: null, commentaire: null,
    totalHT: null, totalTVA: null, totalTTC: null, lignes: [], services: [], ...partiel
  };
}

const ligne = (ht: number, ttc: number) => ({
  id: 1, produitId: 102, name: 'vin_blanc', quantite: 1, prixUnitaireHT: ht, tauxTVA: 20, totalLigneHT: ht, totalLigneTTC: ttc
});

describe('règles d\'affichage des devis', () => {
  it('formate la date du jour comme l\'API (AAAA-MM-JJ)', () => {
    expect(aujourdhui(new Date(2026, 11, 2))).toBe('2026-12-02');
  });

  it('prend la version de plus haut numéro comme version courante', () => {
    const devis: Devis = {
      id: 1, reference: 'DEV-2026-001', clientId: 7, dateCreation: '2026-12-01T10:00:00',
      versions: [version({ numeroVersion: 2, id: 2 }), version({ numeroVersion: 1, statut: 'REMPLACEE' })]
    };
    expect(versionCourante(devis)?.numeroVersion).toBe(2);
    expect(versionCourante({ ...devis, versions: [] })).toBeUndefined();
  });

  it('affiche « expirée » une version envoyée dont la validité est dépassée', () => {
    const v = version({ statut: 'ENVOYEE', dateValidite: '2026-12-10' });
    expect(statutAffiche(v, '2026-12-10')).toBe('ENVOYEE');   // dernier jour : encore valable
    expect(statutAffiche(v, '2026-12-11')).toBe('EXPIREE');
    expect(statutAffiche(version({ statut: 'ACCEPTEE', dateValidite: '2026-12-10' }), '2026-12-20')).toBe('ACCEPTEE');
  });

  it('compte les jours restants avant la fin de validité', () => {
    expect(joursRestants(version({ dateValidite: '2026-12-14' }), '2026-12-12')).toBe(2);
    expect(joursRestants(version({ dateValidite: '2026-12-12' }), '2026-12-12')).toBe(0);
    expect(joursRestants(version({}), '2026-12-12')).toBeNull();
  });

  it('recalcule des totaux provisoires en brouillon et garde les totaux figés après l\'envoi', () => {
    const brouillon = totaux(version({ lignes: [ligne(209.88, 251.86), ligne(61.6, 64.99)] }));
    expect(brouillon.provisoire).toBe(true);
    expect(brouillon.ht).toBeCloseTo(271.48, 2);
    expect(brouillon.ttc).toBeCloseTo(316.85, 2);
    expect(brouillon.tva).toBeCloseTo(45.37, 2);

    const envoye = totaux(version({ statut: 'ENVOYEE', totalHT: 768.3, totalTVA: 143.7, totalTTC: 912, lignes: [ligne(1, 1.2)] }));
    expect(envoye).toEqual({ ht: 768.3, tva: 143.7, ttc: 912, provisoire: false });
  });

  it('reprend le motif renvoyé par devis-service et traduit les cas courants', () => {
    expect(messageErreur(new HttpErrorResponse({ status: 409, error: 'Impossible d\'envoyer un devis sans ligne' })))
      .toBe('Impossible d\'envoyer un devis sans ligne');
    expect(messageErreur(new HttpErrorResponse({ status: 403 }))).toContain('administrateurs');
    expect(messageErreur(new HttpErrorResponse({ status: 0 }))).toContain('injoignable');
  });

  it('nomme le client, ou son numéro s\'il est inconnu', () => {
    expect(nomClient({ id: 7, firstName: 'Anne', lastName: 'Haller', telephone: null, mail: null, adresse: null }, 7)).toBe('Anne Haller');
    expect(nomClient(undefined, 7)).toBe('Client n° 7');
  });

  it('traduit le résultat de l\'e-mail envoyé avec le devis', () => {
    expect(messageEmail('envoye', 'a@b.fr')).toEqual({ ok: true, texte: 'Devis envoyé par e-mail à a@b.fr.' });
    expect(messageEmail('client-sans-email').ok).toBe(false);
    expect(messageEmail('echec').texte).toContain('n\'a pas pu partir');
    expect(messageEmail(null).ok).toBe(false);
  });

  it('compte les services dans les totaux provisoires et le nombre de lignes', () => {
    const service = { id: 9, libelle: 'Pose', montantHT: 100, tauxTVA: 20, montantTTC: 120 };
    const v = version({ lignes: [ligne(10, 12)], services: [service] });
    expect(totaux(v)).toEqual({ ht: 110, tva: 22, ttc: 132, provisoire: true });
    expect(nbLignes(v)).toBe(2);
  });

  it('garde les totaux provisoires tant que la version est en brouillon', () => {
    const v = version({ statut: 'BROUILLON', totalHT: 10, totalTVA: 2, totalTTC: 12, lignes: [ligne(10, 12)] });
    expect(totaux(v).provisoire).toBe(true);
    expect(totaux(version({ statut: 'ENVOYEE', totalHT: 10, totalTVA: 2, totalTTC: 12 })).provisoire).toBe(false);
  });
});
