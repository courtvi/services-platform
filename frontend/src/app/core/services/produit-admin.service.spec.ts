import { libelleProduit, prixTTC } from './produit-admin.service';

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
});
