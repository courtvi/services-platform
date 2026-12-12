#!/usr/bin/env bash
# =============================================================================
# Choisit les images à reconstruire et redéployer : seulement celles dont le code a changé depuis
# la version qui tourne dans le cluster. Les autres gardent leur tag actuel, donc leurs pods ne
# redémarrent pas (kubectl apply ne relance un pod que si son image ou sa configuration change).
#
# Pour chaque image, le tag en service (le commit de son dernier déploiement) est lu dans k3s, puis
# comparé au commit courant sur les chemins qui la composent (son dossier, plus le pom parent pour
# les services qui en héritent ; les tests, README et scripts k6 n'entrent pas dans l'image).
# Image reconstruite si : code modifié, image absente du cluster, tag inconnu de l'historique git
# (clone partiel, image « latest »…), ou DEPLOY_ALL=true.
#
# Variables : IMAGE_TAG (commit courant, obligatoire), REGISTRY (défaut ghcr.io/courtvi),
#             DEPLOY_ALL (true : tout reconstruire), KUBECONFIG (accès au cluster).
# Sortie (stdout) : deux lignes à lire par le pipeline
#   BUILD_IMAGES=<images à construire, séparées par des espaces>
#   IMAGE_TAGS=<image=tag pour chaque image, séparés par des espaces>
# Le détail du choix part sur stderr (console Jenkins).
# =============================================================================
set -euo pipefail
cd "$(dirname "$0")/.."

: "${IMAGE_TAG:?IMAGE_TAG obligatoire (commit court)}"
REGISTRY="${REGISTRY:-ghcr.io/courtvi}"
DEPLOY_ALL="${DEPLOY_ALL:-false}"

# image | chemins qui la composent
IMAGES=(
  "eureka-server|eureka-server"
  "api-gateway|api-gateway pom.xml"
  "product-service|produit-service pom.xml"
  "client-service|client-service pom.xml"
  "commande-service|commande-service pom.xml"
  "devis-service|devis-service pom.xml"
  "frontend|frontend"
)
# Ce qui n'entre pas dans les images : un changement ici ne redéploie rien
EXCLUDES=(':(exclude,glob)**/src/test/**' ':(exclude,glob)**/*.md' ':(exclude,glob)**/k6/**' ':(exclude,glob)**/*.spec.ts')

# Images en service : « registry/nom:tag » de tous les conteneurs du cluster (vide si injoignable)
EN_SERVICE="$(kubectl get deployments -A -o jsonpath='{range .items[*]}{range .spec.template.spec.containers[*]}{.image}{"\n"}{end}{end}' 2>/dev/null || true)"
[ -n "$EN_SERVICE" ] || echo "! cluster injoignable ou vide : toutes les images seront reconstruites" >&2

build=() tags=()
for entry in "${IMAGES[@]}"; do
  name="${entry%%|*}"; read -r -a paths <<< "${entry#*|}"
  actuel="$(printf '%s\n' "$EN_SERVICE" | sed -n "s#^${REGISTRY}/${name}:##p" | head -1)"
  raison=""
  if [ "$DEPLOY_ALL" = true ]; then
    raison="reconstruction complète demandée"
  elif [ -z "$actuel" ]; then
    raison="absente du cluster"
  elif [ "$actuel" = "$IMAGE_TAG" ]; then
    raison=""
  elif ! git cat-file -e "${actuel}^{commit}" 2>/dev/null; then
    raison="tag en service ($actuel) inconnu de l'historique git"
  elif ! git diff --quiet "$actuel" HEAD -- "${paths[@]}" "${EXCLUDES[@]}"; then
    raison="modifiée depuis $actuel"
  fi
  if [ -n "$raison" ]; then
    build+=("$name"); tags+=("$name=$IMAGE_TAG")
    echo "  ↻ $name : à reconstruire ($raison)" >&2
  else
    tags+=("$name=$actuel")
    echo "  = $name : inchangée, reste en $actuel" >&2
  fi
done

echo "BUILD_IMAGES=${build[*]:-}"
echo "IMAGE_TAGS=${tags[*]}"
