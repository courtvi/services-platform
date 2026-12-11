#!/bin/sh
# Exécuté par l'image nginx au démarrage (/docker-entrypoint.d) : génère env.js avec
# les adresses publiques que le front lit avant son lancement.
#   PUBLIC_URL           adresse du site (le front et /api)
#   KEYCLOAK_PUBLIC_URL  adresse de Keycloak, si elle diffère (ex. sous-domaine dédié)
set -e
# Écrit dans /tmp (seul emplacement modifiable : système de fichiers en lecture seule dans k8s) ;
# nginx le sert à l'adresse /assets/env.js (voir nginx.conf).
TARGET=/tmp/env.js
URL="${PUBLIC_URL%/}"
KC="${KEYCLOAK_PUBLIC_URL%/}"
printf 'window.__env = { publicUrl: "%s", keycloakUrl: "%s" };\n' "$URL" "$KC" > "$TARGET"
echo "env.js : site=${URL:-localhost} keycloak=${KC:-${URL:-localhost}}"
