-- Postgres (base persistante) : prochain id des produits créés par l'API = au moins 1000, et toujours
-- après le plus grand id existant (rejoué à chaque démarrage sans jamais réutiliser un id).
SELECT setval(pg_get_serial_sequence('produit', 'id'), GREATEST(1000, COALESCE((SELECT MAX(id) FROM produit), 0) + 1), false);
