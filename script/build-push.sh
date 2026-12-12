#!/usr/bin/env bash
# =============================================================================
# Construit les 7 images de la plateforme et les pousse vers le registry.
# Les jars doivent déjà être construits (mvn verify / package).
# Fonctionne sous Linux et sous Git Bash (Windows, avec Docker Desktop).
#
# Variables :
#   IMAGE_TAG   (obligatoire) tag des images, en pratique le commit Git court
#   REGISTRY    défaut : ghcr.io/courtvi
#   GHCR_USER / GHCR_TOKEN   identifiants du registry (token GitHub avec write:packages)
#   MODE        all (défaut) : construire puis pousser ; build : construire seulement (le pipeline
#               Jenkins scanne les images avant de les pousser) ; push : pousser des images déjà construites
# Chaque image est poussée avec IMAGE_TAG et avec « latest ».
# =============================================================================
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
# shellcheck source=lib/deploy-common.sh
source "$ROOT/script/lib/deploy-common.sh"

: "${IMAGE_TAG:?IMAGE_TAG obligatoire (ex. le commit court : git rev-parse --short HEAD)}"
REGISTRY="${REGISTRY:-ghcr.io/courtvi}"
REPO_URL="${REPO_URL:-https://github.com/courtvi/services-platform}"
MODE="${MODE:-all}"
case "$MODE" in all|build|push) ;; *) fail "MODE inconnu : $MODE (all, build ou push)" ;; esac
need docker "Installe Docker Desktop (Windows) ou Docker Engine (Linux)"

if [ "$MODE" != build ] && [ -n "${GHCR_TOKEN:-}" ]; then
  printf '%s' "$GHCR_TOKEN" | docker login "${REGISTRY%%/*}" -u "${GHCR_USER:?GHCR_USER obligatoire avec GHCR_TOKEN}" --password-stdin >/dev/null
  ok "connecté à ${REGISTRY%%/*}"
fi

# image -> dossier du Dockerfile
IMAGES=(
  "eureka-server:eureka-server"
  "api-gateway:api-gateway"
  "product-service:produit-service"
  "client-service:client-service"
  "commande-service:commande-service"
  "devis-service:devis-service"
  "frontend:frontend"
)

case "$MODE" in
  all)   log "Build et push vers $REGISTRY (tag $IMAGE_TAG)" ;;
  build) log "Build des images $REGISTRY/*:$IMAGE_TAG (sans push)" ;;
  push)  log "Push vers $REGISTRY (tag $IMAGE_TAG)" ;;
esac
# ONLY_IMAGES : limite le travail à ces images (noms séparés par des espaces), choisies par
# script/select-images.sh ; vide ou absent : toutes. Le pipeline ne reconstruit que ce qui a changé.
ONLY_IMAGES="${ONLY_IMAGES-__toutes__}"
n=0
for entry in "${IMAGES[@]}"; do
  name="${entry%%:*}"; dir="${entry#*:}"
  if [ "$ONLY_IMAGES" != "__toutes__" ] && [[ " $ONLY_IMAGES " != *" $name "* ]]; then continue; fi
  n=$((n + 1))
  ref="$REGISTRY/$name"
  echo "  → $ref:$IMAGE_TAG"
  if [ "$MODE" != push ]; then
    # --pull : image de base toujours à jour (correctifs de sécurité)
    docker build -q --pull \
      --label "org.opencontainers.image.source=$REPO_URL" \
      --label "org.opencontainers.image.revision=$IMAGE_TAG" \
      -t "$ref:$IMAGE_TAG" -t "$ref:latest" \
      "$(native_path "$ROOT/$dir")" >/dev/null
  fi
  if [ "$MODE" != build ]; then
    docker push -q "$ref:$IMAGE_TAG" >/dev/null
    docker push -q "$ref:latest" >/dev/null
  fi
done
case "$MODE" in
  all)   ok "$n image(s) construite(s) et poussée(s)" ;;
  build) ok "$n image(s) construite(s)" ;;
  push)  ok "$n image(s) poussée(s)" ;;
esac
