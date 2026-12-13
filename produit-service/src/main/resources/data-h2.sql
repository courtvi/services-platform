-- H2 (tests, lancement local ; base en mémoire, vide à chaque démarrage) : les produits créés
-- par l'API prennent des ids à partir de 1000, sans collision avec les ids fixes du catalogue initial.
ALTER TABLE produit ALTER COLUMN id RESTART WITH 1000;
