# shellcheck shell=bash
# =============================================================================
# Fonctions communes aux scripts de déploiement :
#   deploy-ubuntu.sh   (images construites et importées sur la machine k3s)
#   deploy-registry.sh (images tirées depuis le registry, cluster local ou distant)
#
# À sourcer après avoir défini ROOT (racine du dépôt). Fonctionne sous Linux
# et sous Git Bash (Windows), d'où native_path() pour les .exe Windows.
# =============================================================================

NS="${NS:-lorrconnect}"
TARGET_HOST="${TARGET_HOST:-localhost}"        # machine qui expose les NodePorts (30080, 30090, 31803)
MTLS_DIR="$ROOT/k8s/mtls"

log()  { echo -e "\n\033[1;34m▶ $*\033[0m"; }
ok()   { echo -e "\033[0;32m✔ $*\033[0m"; }
fail() { echo -e "\033[0;31m✘ $*\033[0m" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || fail "$1 introuvable. $2"; }

# --- Git Bash (Windows) ------------------------------------------------------
# - pas de conversion automatique des arguments en chemins (sinon openssl -subj "/CN=..." est cassé)
# - les chemins passés aux programmes Windows (kubectl.exe, docker.exe, java, python) sont
#   donnés sous la forme C:/... que comprennent aussi les outils de Git Bash
if [[ "$(uname -s)" =~ ^(MINGW|MSYS|CYGWIN) ]]; then
  export MSYS_NO_PATHCONV=1
  native_path() { cygpath -m "$1"; }
else
  native_path() { printf '%s' "$1"; }
fi

export MTLS_OUT_DIR
MTLS_OUT_DIR="${MTLS_OUT_DIR:-$MTLS_DIR/out}"
MTLS_OUT_DIR="${MTLS_OUT_DIR/#\~/$HOME}"   # « ~ » venu de Jenkins : le HOME de l'agent, pas celui du contrôleur
MTLS_OUT_DIR="$(native_path "$MTLS_OUT_DIR")"

# Python écrit en UTF-8 même sans console (Jenkins sous Windows utilise sinon cp1252,
# qui ne sait pas encoder ✓ et casse les accents)
export PYTHONUTF8=1 PYTHONIOENCODING=utf-8

python_cmd() {  # premier Python 3 réellement utilisable (sous Windows, « python » peut être un raccourci du Store)
  local p
  for p in python3 python; do
    if command -v "$p" >/dev/null 2>&1 && "$p" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)' >/dev/null 2>&1; then
      echo "$p"; return
    fi
  done
  fail "Python 3 introuvable (nécessaire pour configurer Keycloak)"
}

ensure_namespaces() {
  local n
  for n in "$NS" default; do
    kubectl get namespace "$n" >/dev/null 2>&1 || kubectl create namespace "$n" >/dev/null
  done
  ok "namespaces $NS et default"
}

# --- Secrets applicatifs (créés une seule fois) -------------------------------
secret_if_absent() {  # secret_if_absent <nom> <arguments de kubectl create secret generic...>
  local name=$1; shift
  if kubectl get secret "$name" -n "$NS" >/dev/null 2>&1; then
    echo "  = $name (existe déjà)"
  else
    kubectl create secret generic "$name" -n "$NS" "$@" >/dev/null && echo "  + $name"
  fi
}

create_app_secrets() {
  log "Secrets applicatifs (créés une seule fois)"
  local kc_db_pwd
  # Keycloak : le même mot de passe sert à Postgres et à Keycloak
  kc_db_pwd=$(kubectl get secret postgres-keycloak-secret -n "$NS" -o jsonpath='{.data.POSTGRES_PASSWORD}' 2>/dev/null | base64 -d 2>/dev/null || true)
  [ -n "$kc_db_pwd" ] || kc_db_pwd=$(openssl rand -hex 16)
  secret_if_absent postgres-keycloak-secret \
    --from-literal=POSTGRES_USER=keycloak --from-literal=POSTGRES_PASSWORD="$kc_db_pwd" --from-literal=POSTGRES_DB=keycloak
  secret_if_absent keycloak-db-secret --from-literal=KC_DB_PASSWORD="$kc_db_pwd"
  # Administrateur Keycloak (realm master) : remplace l'ancien admin/admin du manifeste
  secret_if_absent keycloak-admin-secret \
    --from-literal=KC_BOOTSTRAP_ADMIN_USERNAME=admin --from-literal=KC_BOOTSTRAP_ADMIN_PASSWORD="$(openssl rand -hex 16)"
  secret_if_absent postgres-commande-secret \
    --from-literal=POSTGRES_USER=commande --from-literal=POSTGRES_PASSWORD="$(openssl rand -hex 16)" --from-literal=POSTGRES_DB=commandedb
  # Compte « monitoring » des exporteurs Postgres (lecture seule, rôle pg_monitor)
  secret_if_absent postgres-exporter-secret --from-literal=DATA_SOURCE_PASS="$(openssl rand -hex 16)"
  secret_if_absent mail-secret \
    --from-literal=MAIL_USERNAME="${MAIL_USERNAME:-}" --from-literal=MAIL_PASSWORD="${MAIL_PASSWORD:-}"
}

# Les bases Postgres passent en stratégie Recreate (jamais deux Postgres sur les mêmes données).
# kubectl apply ne sait pas retirer seul le bloc rollingUpdate ajouté par Kubernetes : on bascule
# la stratégie une fois, avant d'appliquer les manifestes (sans redémarrer les pods).
prepare_postgres_strategy() {
  local d
  for d in postgres-keycloak postgres-commande; do
    if [ "$(kubectl get deployment "$d" -n "$NS" -o jsonpath='{.spec.strategy.type}' 2>/dev/null)" = "RollingUpdate" ]; then
      kubectl patch deployment "$d" -n "$NS" --type=json \
        -p '[{"op":"remove","path":"/spec/strategy/rollingUpdate"},{"op":"replace","path":"/spec/strategy/type","value":"Recreate"}]' >/dev/null
      echo "  ✓ $d : stratégie Recreate"
    fi
  done
}

# Compte « monitoring » (rôle pg_monitor, lecture seule) utilisé par les exporteurs de métriques.
# Créé s'il manque, mot de passe resynchronisé avec le secret à chaque déploiement.
setup_db_monitoring() {
  log "Supervision des bases Postgres (compte monitoring, lecture seule)"
  local pass d
  pass=$(kubectl get secret postgres-exporter-secret -n "$NS" -o jsonpath='{.data.DATA_SOURCE_PASS}' | base64 -d)
  [[ "$pass" =~ ^[0-9a-f]+$ ]] || fail "mot de passe du compte monitoring inattendu (secret postgres-exporter-secret)"
  for d in postgres-keycloak postgres-commande; do
    # SQL passé par l'entrée standard : le mot de passe n'apparaît pas dans la ligne de commande
    kubectl exec -i -n "$NS" deploy/"$d" -c "$d" -- sh -c 'psql -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres' >/dev/null <<SQL \
      && ok "$d" || fail "$d : création du compte monitoring impossible"
\\set pass '$pass'
SET client_min_messages = warning;
SELECT 'CREATE ROLE monitoring LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'monitoring') \\gexec
ALTER ROLE monitoring WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'pass';
GRANT pg_monitor TO monitoring;
SQL
  done
}

# --- Certificats et secrets mTLS ----------------------------------------------
setup_mtls() {
  log "Certificats et secrets mTLS ($MTLS_OUT_DIR)"
  local pwd_file="$MTLS_OUT_DIR/.p12-password" cluster_ca=""
  # CA actuellement installée dans le cluster (clé ca.crt ajoutée par create-secrets.sh)
  cluster_ca=$(kubectl get secret client-service-mtls -n "$NS" -o jsonpath='{.data.ca\.crt}' 2>/dev/null | base64 -d 2>/dev/null || true)

  if [ ! -f "$MTLS_OUT_DIR/truststore.p12" ] && kubectl get secret client-service-mtls -n "$NS" >/dev/null 2>&1; then
    # Le cluster a déjà ses certificats, générés depuis une autre machine (Jenkins, ou un autre poste) :
    # on les garde. En générer de nouveaux ici casserait la confiance entre les services.
    echo "  = certificats déjà présents dans le cluster, conservés (pas de copie locale dans $MTLS_OUT_DIR)"
    return
  fi
  if [ -n "$cluster_ca" ] && [ -f "$MTLS_OUT_DIR/ca.crt" ] && [ "$cluster_ca" != "$(cat "$MTLS_OUT_DIR/ca.crt")" ]; then
    fail "La CA de $MTLS_OUT_DIR n'est pas celle du cluster : ces certificats viennent d'une autre machine. Pointe MTLS_OUT_DIR vers le bon dossier (par ex. celui de Jenkins), ou supprime ce dossier local pour garder ceux du cluster."
  fi

  if [ -z "${P12_PASSWORD:-}" ]; then
    if [ -f "$pwd_file" ]; then P12_PASSWORD=$(cat "$pwd_file"); else P12_PASSWORD=$(openssl rand -hex 12); fi
  fi
  export P12_PASSWORD
  if [ -f "$pwd_file" ] && [ "$(cat "$pwd_file")" != "$P12_PASSWORD" ]; then
    fail "P12_PASSWORD ne correspond pas aux certificats existants ($MTLS_OUT_DIR). Remets l'ancien mot de passe, ou supprime ce dossier pour tout régénérer."
  fi
  if [ -f "$MTLS_OUT_DIR/truststore.p12" ]; then
    echo "  = certificats existants réutilisés"
  else
    bash "$MTLS_DIR/gen-certs.sh"
  fi
  mkdir -p "$MTLS_OUT_DIR"
  ( umask 077; echo "$P12_PASSWORD" > "$pwd_file" )
  bash "$MTLS_DIR/create-secrets.sh" >/dev/null
  ok "secrets mTLS à jour (5 services)"
}

# --- Attente du démarrage -----------------------------------------------------
# Variante des manifestes : publique (adresse Internet, PUBLIC_URL) ou locale. Définit KUSTOMIZE_DIR, ADMIN_URL.
select_variant() {
  if [ -n "${PUBLIC_URL:-}" ]; then
    PUBLIC_URL="${PUBLIC_URL%/}"
    [[ "$PUBLIC_URL" =~ ^https:// ]] || fail "PUBLIC_URL doit commencer par https:// (Keycloak l'exige hors localhost)"
    KEYCLOAK_PUBLIC_URL="${KEYCLOAK_PUBLIC_URL:-$PUBLIC_URL}"
    KEYCLOAK_PUBLIC_URL="${KEYCLOAK_PUBLIC_URL%/}"
    [[ "$KEYCLOAK_PUBLIC_URL" =~ ^https:// ]] || fail "KEYCLOAK_PUBLIC_URL doit commencer par https://"
    export PUBLIC_URL KEYCLOAK_PUBLIC_URL
    KUSTOMIZE_DIR="$ROOT/k8s-overlays/public"
    ADMIN_URL="http://$TARGET_HOST:30090"
  else
    KUSTOMIZE_DIR="$ROOT/k8s"
    ADMIN_URL=""
  fi
}

# Manifestes prêts à appliquer, sur la sortie standard. kustomize réécrit les images vers
# ghcr.io/courtvi/<image>:latest ; on y met le registry et le tag déployés (IMAGE_TAGS « nom=tag … »
# par image, sinon IMAGE_TAG), puis l'adresse publique à la place des marqueurs de la variante « public ».
render_manifests() {
  local tag_sed=() it
  for it in ${IMAGE_TAGS:-}; do
    [[ "$it" =~ ^[a-z0-9-]+=[A-Za-z0-9._-]+$ ]] || fail "IMAGE_TAGS invalide : $it"
    tag_sed+=(-e "s#image: ghcr\.io/courtvi/${it%%=*}:latest#image: ${REGISTRY}/${it%%=*}:${it#*=}#")
  done
  kubectl kustomize "$(native_path "$KUSTOMIZE_DIR")" \
    | sed -E "${tag_sed[@]}" -e "s#image: ghcr\.io/courtvi/([a-z0-9-]+):latest#image: ${REGISTRY}/\1:${IMAGE_TAG}#" \
             -e "s#__PUBLIC_URL__#${PUBLIC_URL:-}#g" \
             -e "s#__KEYCLOAK_URL__#${KEYCLOAK_PUBLIC_URL:-}#g" -e "s#__ADMIN_URL__#${ADMIN_URL:-}#g"
}

wait_for() {  # wait_for <deployment> <namespace> <timeout>
  if kubectl rollout status deployment/"$1" -n "$2" --timeout="$3" >/dev/null 2>&1; then
    ok "$1"
  else
    echo -e "\033[0;31m✘ $1 ne démarre pas — derniers logs :\033[0m"
    kubectl logs -n "$2" -l app="$1" --tail=30 --all-containers 2>/dev/null || true
    exit 1
  fi
}

wait_platform() {
  log "Attente du démarrage"
  wait_for postgres-keycloak "$NS" 180s
  wait_for keycloak          "$NS" 300s
  wait_for eureka            "$NS" 180s
  wait_for postgres-commande "$NS" 180s
  wait_for product-service   default 240s
  wait_for client-service    "$NS" 240s
  wait_for commande-service  "$NS" 240s
  wait_for devis-service     "$NS" 240s
  wait_for api-gateway       "$NS" 240s
  wait_for frontend          "$NS" 120s
  # L'observabilité ne bloque pas le déploiement : les services fonctionnent sans elle
  if kubectl rollout status deployment/otel-collector -n "$NS" --timeout=120s >/dev/null 2>&1; then
    ok "otel-collector"
  else
    echo -e "\033[1;33m! otel-collector pas encore prêt (télémétrie indisponible) : kubectl logs -n $NS deploy/otel-collector\033[0m"
  fi
  push_dashboards
}

# Tableaux de bord du projet → Grafana de la stack d'observabilité commune (dossier « services-platform »).
# Non bloquant : si la stack n'est pas démarrée, un avertissement suffit (GRAFANA_URL pour une autre adresse).
push_dashboards() {
  local files=() f
  for f in "$ROOT"/k8s/observability/dashboards/*.json; do files+=("$(native_path "$f")"); done
  "$(python_cmd)" "$(native_path "$ROOT/script/push-dashboards.py")" services-platform "${files[@]}" || true
}

# --- Keycloak -------------------------------------------------------------------
setup_keycloak() {
  log "Keycloak (realm, clients du front, rôles, compte de connexion)"
  local cred_file="$MTLS_OUT_DIR/.app-credentials"
  mkdir -p "$MTLS_OUT_DIR"     # absent quand les certificats du cluster ont été conservés
  APP_USER="${APP_USER:-admin@lorrconnect.local}"
  # Le mot de passe du compte n'est imposé que s'il est connu (fourni, ou conservé par un déploiement
  # précédent depuis cette machine). Un mot de passe tiré au hasard ne sert qu'à créer le compte :
  # il n'écrase pas celui d'un compte existant (cas d'un déploiement depuis une autre machine).
  KC_RESET_PASSWORD=1
  if [ -z "${APP_PASSWORD:-}" ]; then
    if [ -f "$cred_file" ] && grep -q "^$APP_USER " "$cred_file"; then
      APP_PASSWORD=$(grep "^$APP_USER " "$cred_file" | cut -d' ' -f2)
    else
      APP_PASSWORD=$(openssl rand -hex 8)
      KC_RESET_PASSWORD=0
    fi
  fi
  ( umask 077; echo "$APP_USER $APP_PASSWORD" > "$cred_file" )
  # Identifiants d'administration Keycloak : lus dans le secret, passés par l'environnement (jamais affichés)
  local kc_admin kc_admin_pwd
  kc_admin=$(kubectl get secret keycloak-admin-secret -n "$NS" -o jsonpath='{.data.KC_BOOTSTRAP_ADMIN_USERNAME}' | base64 -d)
  kc_admin_pwd=$(kubectl get secret keycloak-admin-secret -n "$NS" -o jsonpath='{.data.KC_BOOTSTRAP_ADMIN_PASSWORD}' | base64 -d)
  KC_ADMIN="$kc_admin" KC_ADMIN_PASSWORD="$kc_admin_pwd" \
  APP_USER="$APP_USER" APP_PASSWORD="$APP_PASSWORD" KC_RESET_PASSWORD="$KC_RESET_PASSWORD" KC_URL="http://$TARGET_HOST:30090" PUBLIC_URL="${PUBLIC_URL:-}" \
    "$(python_cmd)" "$(native_path "$ROOT/script/keycloak-setup.py")" \
                    "$(native_path "$ROOT/k8s/keycloak/realm/realm-export.json")"
}

print_status() {
  log "État final"
  kubectl get pods -n "$NS" -o wide
  kubectl get pods -n default -l app=product-service -o wide
  echo
  ok "Plateforme déployée"
  [ -z "${PUBLIC_URL:-}" ] || echo "  En ligne  : $PUBLIC_URL  (Keycloak : ${KEYCLOAK_PUBLIC_URL:-$PUBLIC_URL})"
  echo "  Front     : http://$TARGET_HOST:30080"
  echo "  Keycloak  : http://$TARGET_HOST:30090  (console admin : admin, mot de passe :"
  echo "              kubectl get secret keycloak-admin-secret -n $NS -o jsonpath='{.data.KC_BOOTSTRAP_ADMIN_PASSWORD}' | base64 -d)"
  echo "  Gateway   : http://$TARGET_HOST:31803"
  echo "  Grafana   : http://localhost:3000  (stack d'observabilité commune, dossier « services-platform »)"
  if [ -n "${JENKINS_URL:-}" ]; then
    # pas de mot de passe dans la console Jenkins
    echo "  Connexion : $APP_USER (mot de passe dans $MTLS_OUT_DIR/.app-credentials)"
  else
    echo "  Connexion : $APP_USER / $APP_PASSWORD   (conservé dans $MTLS_OUT_DIR/.app-credentials)"
  fi
}
