import { dansCatalogue, libelleProduit, paginer, prixTTC, SANS_CATALOGUE, tagsCatalogues, TOUS } from './produit-admin.service';

describe('catalogue des produits', () => {
  it('calcule le prix TTC arrondi au centime', () => {
    expect(prixTTC({ price: 5.83, tauxTVA: 20 })).toBe(7);
    expect(prixTTC({ price: 2.84, tauxTVA: 5.5 })).toBe(3);
    expect(prixTTC({ price: 10, tauxTVA: 0 })).toBe(10);
  });

  it('affiche la description, sinon le code', () => {
    expect(libelleProduit({ name: 'vin_blanc', description: 'Effervescent - Saulnes - 75cl' })).toBe('Effervescent - Saulnes - 75cl');
    expect(libelleProduit({ name: 'miel', description: '  ' })).toBe('miel');
    expect(libelleProduit({ name: 'miel', description: null })).toBe('miel');
  });

  it('construit les tags de catalogue avec leur nombre de produits', () => {
    const produits = [{ catalogue: 'Vin' }, { catalogue: 'Miel' }, { catalogue: 'Miel' }, { catalogue: null }, { catalogue: ' ' }];
    expect(tagsCatalogues(produits)).toEqual([
      { cle: TOUS, libelle: 'Tous', nombre: 5 },
      { cle: 'Miel', libelle: 'Miel', nombre: 2 },
      { cle: 'Vin', libelle: 'Vin', nombre: 1 },
      { cle: SANS_CATALOGUE, libelle: 'Sans catalogue', nombre: 2 }
    ]);
    expect(dansCatalogue({ catalogue: 'Miel' }, 'Miel')).toBe(true);
    expect(dansCatalogue({ catalogue: 'Miel' }, SANS_CATALOGUE)).toBe(false);
    expect(dansCatalogue({ catalogue: null }, SANS_CATALOGUE)).toBe(true);
    expect(dansCatalogue({ catalogue: 'Vin' }, TOUS)).toBe(true);
  });

  it('pagine et ramène la page demandée dans les bornes', () => {
    const liste = Array.from({ length: 23 }, (_, i) => i);
    expect(paginer(liste, 1, 10)).toEqual({ elements: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9], page: 1, pages: 3 });
    expect(paginer(liste, 3, 10).elements).toEqual([20, 21, 22]);
    expect(paginer(liste, 9, 10).page).toBe(3);
    expect(paginer(liste, 2, 0)).toEqual({ elements: liste, page: 1, pages: 1 });
    expect(paginer([], 1, 10)).toEqual({ elements: [], page: 1, pages: 1 });
  });
});
