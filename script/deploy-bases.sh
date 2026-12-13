#!/usr/bin/env bash
# =============================================================================
# Bases de données de la plateforme, AVANT les services : secrets applicatifs (créés une seule fois),
# Postgres (Keycloak, commande, services métier) et bases/comptes des services. Rien d'autre n'est touché.
# Lancé par le job services-platform avant les pipelines des services : un service qui passe sur une
# nouvelle base la trouve prête à son démarrage. Idempotent : sans changement, aucun pod ne redémarre.
#
# Variables : KUBECONFIG, REGISTRY (défaut ghcr.io/courtvi), PUBLIC_URL, KEYCLOAK_PUBLIC_URL
# =============================================================================
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
# shellcheck source=lib/deploy-common.sh
source "$ROOT/script/lib/deploy-common.sh"

REGISTRY="${REGISTRY:-ghcr.io/courtvi}"
IMAGE_TAG="${IMAGE_TAG:-latest}"   # sans effet ici : les images Postgres ne viennent pas du registry

need kubectl "https://kubernetes.io/docs/tasks/tools/"
need openssl "sudo apt install -y openssl"
python_cmd >/dev/null
kubectl get nodes >/dev/null 2>&1 || fail "cluster injoignable : vérifie KUBECONFIG"
ensure_namespaces
create_app_secrets

select_variant
log "Bases Postgres"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
render_manifests > "$TMP/all.yaml"
kubectl create --dry-run=client -o json -f "$TMP/all.yaml" > "$TMP/all.json"
# Les objets « postgres-* » (volume, Deployment, Service), rendus comme par le déploiement complet :
# les appliquer ici ou plus tard dans « Socle et configuration » donne le même résultat (pas de redémarrage).
"$(python_cmd)" - "$TMP/all.json" "$TMP/bases.json" <<'PYEOF'
import json, sys
src, out = sys.argv[1:3]
texte = open(src, encoding="utf-8").read()
dec, pos, items = json.JSONDecoder(), 0, []
while True:
    while pos < len(texte) and texte[pos].isspace():
        pos += 1
    if pos >= len(texte):
        break
    obj, pos = dec.raw_decode(texte, pos)
    items.extend(obj.get("items", []) if obj.get("kind") == "List" else [obj])
garde = [o for o in items if o["metadata"]["name"].startswith("postgres-")
         and o.get("kind") in ("PersistentVolumeClaim", "Deployment", "Service")]
if not garde:
    sys.exit("aucune base postgres-* dans les manifestes")
json.dump({"apiVersion": "v1", "kind": "List", "items": garde}, open(out, "w", encoding="utf-8"))
for o in garde:
    print(f'  {o["kind"]}/{o["metadata"]["name"]}')
PYEOF
prepare_postgres_strategy
kubectl apply -f "$TMP/bases.json" >/dev/null
wait_for postgres-keycloak "$NS" 180s
wait_for postgres-commande "$NS" 180s
wait_for postgres-services "$NS" 180s
log "Bases des services (postgres-services)"
setup_service_databases
