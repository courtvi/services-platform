#!/usr/bin/env bash
# =============================================================================
# Déploie UN service de la plateforme sur k3s, sans toucher aux autres : ses manifestes seulement
# (Deployment et Service portant son label « app »), avec l'image poussée au préalable.
# Utilisé par les pipelines dédiés (ci/service.groovy). Le socle (namespaces, secrets, mTLS, Keycloak,
# Postgres, observabilité) est déployé par le job services-platform : ce script exige qu'il soit en place.
#
# Usage : IMAGE_TAG=<tag> bash script/deploy-service.sh <image>
#   <image>  nom de l'image dans le registry (api-gateway, product-service, frontend…)
# Variables : KUBECONFIG, REGISTRY (défaut ghcr.io/courtvi), PUBLIC_URL, KEYCLOAK_PUBLIC_URL, TARGET_HOST
# =============================================================================
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
# shellcheck source=lib/deploy-common.sh
source "$ROOT/script/lib/deploy-common.sh"

IMAGE="${1:?image à déployer (ex. api-gateway)}"
: "${IMAGE_TAG:?IMAGE_TAG obligatoire (le tag poussé)}"
REGISTRY="${REGISTRY:-ghcr.io/courtvi}"
[[ "$IMAGE" =~ ^[a-z0-9-]+$ ]] || fail "nom d'image invalide : $IMAGE"

need kubectl "https://kubernetes.io/docs/tasks/tools/"
kubectl get nodes >/dev/null 2>&1 || fail "cluster injoignable : vérifie KUBECONFIG"
kubectl get secret ghcr-pull -n "$NS" >/dev/null 2>&1 \
  || fail "socle absent du cluster (secret ghcr-pull) : lancer d'abord le job services-platform"

select_variant
log "Déploiement de $IMAGE ($REGISTRY/$IMAGE:$IMAGE_TAG)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
IMAGE_TAGS="$IMAGE=$IMAGE_TAG" render_manifests > "$TMP/all.yaml"
kubectl create --dry-run=client -o json -f "$TMP/all.yaml" > "$TMP/all.json"

# Ressources du service : les Deployments qui utilisent l'image, puis tout ce qui porte le même label
# « app » (ou le sélectionne, pour les Services sans label propre). Bibliothèque standard Python seulement.
"$(python_cmd)" - "$TMP/all.json" "$REGISTRY/$IMAGE:" "$TMP/service.json" "$TMP/deployments.txt" <<'PYEOF'
import json, sys
src, prefix, out, deps = sys.argv[1:5]
# kubectl --dry-run -o json écrit les objets les uns à la suite des autres (pas une liste) : on les lit
# un par un ; une éventuelle « List » est dépliée.
texte = open(src, encoding="utf-8").read()
dec, pos, items = json.JSONDecoder(), 0, []
while True:
    while pos < len(texte) and texte[pos].isspace():
        pos += 1
    if pos >= len(texte):
        break
    obj, pos = dec.raw_decode(texte, pos)
    items.extend(obj.get("items", []) if obj.get("kind") == "List" else [obj])

def app_label(o):
    return ((o.get("metadata") or {}).get("labels") or {}).get("app")

def selecteur(o):
    sel = (o.get("spec") or {}).get("selector") or {}
    return sel.get("app") or (sel.get("matchLabels") or {}).get("app")

apps, lignes = set(), []
for o in items:
    if o.get("kind") != "Deployment":
        continue
    conteneurs = o["spec"]["template"]["spec"].get("containers", [])
    if any(c.get("image", "").startswith(prefix) for c in conteneurs):
        apps.add(app_label(o) or selecteur(o))
        lignes.append(f'{o["metadata"].get("namespace") or "default"} {o["metadata"]["name"]}')
if not lignes:
    sys.exit(f"aucun Deployment n'utilise l'image {prefix.rstrip(':')}")
garde = [o for o in items
         if app_label(o) in apps or (o.get("kind") == "Service" and selecteur(o) in apps)]
json.dump({"apiVersion": "v1", "kind": "List", "items": garde}, open(out, "w", encoding="utf-8"))
open(deps, "w", encoding="utf-8").write("\n".join(lignes) + "\n")
for o in garde:
    print(f'  {o["kind"]}/{o["metadata"]["name"]}')
PYEOF

kubectl apply -f "$TMP/service.json"
while read -r ns dep; do
  kubectl rollout status "deployment/$dep" -n "$ns" --timeout=300s
  ok "$dep ($ns) à jour"
done < "$TMP/deployments.txt"
