#!/bin/bash

set -e

NAMESPACE="lorrconnect"

echo "🔧 STEP -1 - Chargement des variables OVH"
if [ ! -f ../k8s/.ovh-env ]; then
  echo "❌ ../k8s/.ovh-env introuvable. Lance d'abord : ./ovh-info.sh status (ou start)"
  exit 1
fi
source ../k8s/.ovh-env
# Mot de passe des comptes applicatifs créés plus bas : défini dans ../k8s/.ovh-env (hors dépôt),
# jamais en dur dans le script. Sans guillemet ni antislash (il est inséré dans du JSON).
if [ -z "${OVH_USER_PASSWORD:-}" ]; then
  echo "❌ OVH_USER_PASSWORD absent de ../k8s/.ovh-env (mot de passe des comptes applicatifs)"
  exit 1
fi
echo "✅ IP OVH : $OVH_PUBLIC_IP ($OVH_NIP_HOST)"

echo "📝 STEP -0.5 - Génération des fichiers depuis les templates"
sed "s/__OVH_HOST__/$OVH_NIP_HOST/g" ../k8s/keycloak/deployment-ovh.yml.template > ../k8s/keycloak/deployment-ovh.yml
sed "s/__OVH_HOST__/$OVH_NIP_HOST/g" ../k8s/api-gateway/deployment-ovh.yml.template > ../k8s/api-gateway/deployment-ovh.yml
sed -e "s/__OVH_HOST__/$OVH_NIP_HOST/g" -e "s#__MAIL_FROM__#$MAIL_FROM#g" ../k8s/commande-service/deployment-ovh.yml.template > ../k8s/commande-service/deployment-ovh.yml
sed "s#__OVH_URL__#https://$OVH_NIP_HOST#g" ../frontend/src/app/environments/environment.ovh.ts.template > ../frontend/src/app/environments/environment.ovh.ts
sed "s/__OVH_HOST__/$OVH_NIP_HOST/g" ../k8s/ingress.yml.template > ../k8s/ingress.yml
echo "✅ Fichiers générés avec l'hôte $OVH_NIP_HOST"

echo "🚀 STEP 0 - Checking cluster"
kubectl cluster-info

kubectl get namespace $NAMESPACE &>/dev/null || kubectl create namespace $NAMESPACE

# Administrateur Keycloak (realm master) : mot de passe aléatoire dans un secret, créé une seule fois
# (remplace l'ancien admin/admin du manifeste). Lecture : kubectl get secret keycloak-admin-secret
#   -n lorrconnect -o jsonpath='{.data.KC_BOOTSTRAP_ADMIN_PASSWORD}' | base64 -d
kubectl get secret keycloak-admin-secret -n $NAMESPACE &>/dev/null || \
  kubectl create secret generic keycloak-admin-secret -n $NAMESPACE \
    --from-literal=KC_BOOTSTRAP_ADMIN_USERNAME=admin \
    --from-literal=KC_BOOTSTRAP_ADMIN_PASSWORD="$(openssl rand -hex 16)"

echo "📦 STEP 1 - Build Maven + Docker images"

# ⚠️ Vérifie ce chemin sur le serveur OVH, il vient de la config locale
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"

echo "➡️ Maven build api-gateway"
cd ../api-gateway && mvn clean package -DskipTests && cd ../script

echo "➡️ Maven build eureka-server"
cd ../eureka-server && mvn clean package -DskipTests && cd ../script

echo "➡️ Maven build commande-service"
cd ../commande-service && mvn clean package -DskipTests && cd ../script

echo "➡️ Docker builds"
cd ../frontend && rm -rf dist && cd ../script
docker build --no-cache -f ../frontend/Dockerfile-ovh -t frontend:latest ../frontend
docker build --no-cache -t api-gateway:latest ../api-gateway
docker build --no-cache -t eureka-server:latest ../eureka-server
docker build --no-cache -t commande-service:latest ../commande-service

echo "📥 Import des images dans le containerd de k3s (docker build != k3s ctr, sinon k3s réutilise l'ancienne image en cache)"
docker save frontend:latest         | sudo k3s ctr images import -
docker save api-gateway:latest      | sudo k3s ctr images import -
docker save eureka-server:latest    | sudo k3s ctr images import -
docker save commande-service:latest | sudo k3s ctr images import -


echo "☸️ STEP 2 - Apply Kubernetes manifests (variantes OVH)"
kubectl apply -f ../k8s/keycloak/postgres.yml
kubectl apply -f ../k8s/keycloak/deployment-ovh.yml
kubectl apply -f ../k8s/keycloak/service.yml

kubectl apply -f ../k8s/eureka-server/deployment.yml
kubectl apply -f ../k8s/eureka-server/service.yml

kubectl apply -f ../k8s/api-gateway/deployment-ovh.yml
kubectl apply -f ../k8s/api-gateway/service.yml

kubectl apply -f ../k8s/commande-service/postgres.yml
kubectl apply -f ../k8s/commande-service/deployment-ovh.yml
kubectl apply -f ../k8s/commande-service/service.yml

kubectl apply -f ../k8s/front-end/deployment.yml
kubectl apply -f ../k8s/front-end/service.yml

# Traefik (TLS/Let's Encrypt) + Ingress
kubectl apply -f ../k8s/traefik-tls.yml
kubectl apply -f ../k8s/ingress.yml

echo "⏳ STEP 3 - Restart + wait"
kubectl rollout restart deployment/keycloak -n $NAMESPACE
kubectl rollout restart deployment/frontend -n $NAMESPACE
kubectl rollout restart deployment/api-gateway -n $NAMESPACE
kubectl rollout restart deployment/eureka -n $NAMESPACE
kubectl rollout restart deployment/commande-service -n $NAMESPACE

kubectl rollout status deployment/keycloak -n $NAMESPACE --timeout=180s
kubectl rollout status deployment/eureka -n $NAMESPACE --timeout=120s
kubectl rollout status deployment/commande-service -n $NAMESPACE --timeout=120s
kubectl rollout status deployment/api-gateway -n $NAMESPACE --timeout=120s
kubectl rollout status deployment/frontend -n $NAMESPACE --timeout=120s

echo "🔍 STEP 4 - Health checks"
kubectl get pods -n $NAMESPACE -o wide
kubectl get svc -n $NAMESPACE

echo "🌐 STEP 5 - URLs"
echo "Frontend:    https://$OVH_NIP_HOST"
echo "Keycloak:    https://$OVH_NIP_HOST/realms/lorrconnect | /realms/chabeille"

echo "✅ DONE - OVH cluster ready"

# STEP 6 - Setup lorrconnect Keycloak (idempotent, ne casse rien si déjà fait)
echo "🔐 STEP 6 - Setup lorrconnect Keycloak"
for i in $(seq 1 24); do
  STATUS=$(curl -s -o /dev/null -w "%{http_code}" http://localhost:30090/realms/lorrconnect)
  if [ "$STATUS" = "200" ]; then
    echo "✅ Realm lorrconnect ready!"
    break
  fi
  echo "⏳ Waiting... ($i/24)"
  sleep 5
done

# Jeton d'administration avec le mot de passe du secret (jamais affiché). Une base Keycloak créée
# avant ce changement a encore admin/admin (Keycloak ne lit le secret qu'à la création du compte) :
# dans ce cas, on se connecte une dernière fois avec admin/admin et on applique le mot de passe du secret.
KC_ADMIN_PWD=$(kubectl get secret keycloak-admin-secret -n $NAMESPACE -o jsonpath='{.data.KC_BOOTSTRAP_ADMIN_PASSWORD}' | base64 -d)
kc_token() {
  curl -s -X POST http://localhost:30090/realms/master/protocol/openid-connect/token \
    -H "Content-Type: application/x-www-form-urlencoded" \
    --data-urlencode "grant_type=password" --data-urlencode "client_id=admin-cli" \
    --data-urlencode "username=admin" --data-urlencode "password=$1" \
    | grep -o '"access_token":"[^"]*"' | cut -d'"' -f4
}
ADMIN_TOKEN=$(kc_token "$KC_ADMIN_PWD")
if [ -z "$ADMIN_TOKEN" ]; then
  LEGACY_TOKEN=$(kc_token admin)
  if [ -z "$LEGACY_TOKEN" ]; then
    echo "❌ Connexion admin Keycloak impossible (ni le mot de passe du secret, ni admin/admin)"
    exit 1
  fi
  echo "🔑 Ancien mot de passe admin/admin détecté : remplacement par celui du secret"
  ADMIN_UID=$(curl -s "http://localhost:30090/admin/realms/master/users?username=admin&exact=true" \
    -H "Authorization: Bearer $LEGACY_TOKEN" | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)
  curl -s -f -X PUT "http://localhost:30090/admin/realms/master/users/$ADMIN_UID/reset-password" \
    -H "Authorization: Bearer $LEGACY_TOKEN" -H "Content-Type: application/json" \
    -d "{\"type\":\"password\",\"value\":\"$KC_ADMIN_PWD\",\"temporary\":false}"
  ADMIN_TOKEN=$(kc_token "$KC_ADMIN_PWD")
  [ -n "$ADMIN_TOKEN" ] || { echo "❌ Rotation du mot de passe admin Keycloak échouée"; exit 1; }
fi

CLIENT_ID=$(curl -s "http://localhost:30090/admin/realms/lorrconnect/clients?clientId=haller" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

curl -s -X POST "http://localhost:30090/admin/realms/lorrconnect/clients/$CLIENT_ID/roles" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"CLIENT"}' 2>/dev/null || true
curl -s -X POST "http://localhost:30090/admin/realms/lorrconnect/clients/$CLIENT_ID/roles" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"ADMIN"}' 2>/dev/null || true

curl -s -X POST "http://localhost:30090/admin/realms/lorrconnect/users" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"username":"vincent.courtois0@gmail.com","email":"vincent.courtois0@gmail.com","firstName":"vincent","lastName":"courtois","enabled":true,"emailVerified":true,"credentials":[{"type":"password","value":"'"$OVH_USER_PASSWORD"'","temporary":false}]}' 2>/dev/null || true

USER_ID=$(curl -s "http://localhost:30090/admin/realms/lorrconnect/users?username=vincent.courtois0%40gmail.com" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

CLIENT_ROLE_ID=$(curl -s "http://localhost:30090/admin/realms/lorrconnect/clients/$CLIENT_ID/roles/CLIENT" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)
ADMIN_ROLE_ID=$(curl -s "http://localhost:30090/admin/realms/lorrconnect/clients/$CLIENT_ID/roles/ADMIN" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

curl -s -X POST "http://localhost:30090/admin/realms/lorrconnect/users/$USER_ID/role-mappings/clients/$CLIENT_ID" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "[{\"id\":\"$CLIENT_ROLE_ID\",\"name\":\"CLIENT\"},{\"id\":\"$ADMIN_ROLE_ID\",\"name\":\"ADMIN\"}]" 2>/dev/null || true

echo "✅ lorrconnect Keycloak configured!"

# STEP 7 - Setup chabeille realm (idempotent)
echo "🐝 STEP 7 - Setup chabeille realm"
REALM="chabeille"
CLIENT_NAME="chabeille"

curl -s -X POST "http://localhost:30090/admin/realms" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "{\"realm\":\"$REALM\",\"enabled\":true}" 2>/dev/null || true

curl -s -X POST "http://localhost:30090/admin/realms/$REALM/clients" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "{\"clientId\":\"$CLIENT_NAME\",\"publicClient\":true,\"redirectUris\":[\"*\"],\"webOrigins\":[\"*\"],\"standardFlowEnabled\":true,\"directAccessGrantsEnabled\":true}" 2>/dev/null || true

CLIENT_ID=$(curl -s "http://localhost:30090/admin/realms/$REALM/clients?clientId=$CLIENT_NAME" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

curl -s -X POST "http://localhost:30090/admin/realms/$REALM/clients/$CLIENT_ID/roles" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"CLIENT"}' 2>/dev/null || true
curl -s -X POST "http://localhost:30090/admin/realms/$REALM/clients/$CLIENT_ID/roles" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"ADMIN"}' 2>/dev/null || true

curl -s -X POST "http://localhost:30090/admin/realms/$REALM/users" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"username":"vincent.courtois0@gmail.com","email":"vincent.courtois0@gmail.com","firstName":"vincent","lastName":"courtois","enabled":true,"emailVerified":true,"credentials":[{"type":"password","value":"'"$OVH_USER_PASSWORD"'","temporary":false}]}' 2>/dev/null || true

USER_ID=$(curl -s "http://localhost:30090/admin/realms/$REALM/users?username=vincent.courtois0%40gmail.com" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

CLIENT_ROLE_ID=$(curl -s "http://localhost:30090/admin/realms/$REALM/clients/$CLIENT_ID/roles/CLIENT" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)
ADMIN_ROLE_ID=$(curl -s "http://localhost:30090/admin/realms/$REALM/clients/$CLIENT_ID/roles/ADMIN" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

curl -s -X POST "http://localhost:30090/admin/realms/$REALM/users/$USER_ID/role-mappings/clients/$CLIENT_ID" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "[{\"id\":\"$CLIENT_ROLE_ID\",\"name\":\"CLIENT\"},{\"id\":\"$ADMIN_ROLE_ID\",\"name\":\"ADMIN\"}]" 2>/dev/null || true

curl -s -X POST "http://localhost:30090/admin/realms/$REALM/users" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"username":"chocobonette@hotmail.fr","email":"chocobonette@hotmail.fr","enabled":true,"emailVerified":true,"credentials":[{"type":"password","value":"'"$OVH_USER_PASSWORD"'","temporary":false}]}' 2>/dev/null || true

USER_ID_2=$(curl -s "http://localhost:30090/admin/realms/$REALM/users?username=chocobonette%40hotmail.fr" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)

curl -s -X POST "http://localhost:30090/admin/realms/$REALM/users/$USER_ID_2/role-mappings/clients/$CLIENT_ID" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "[{\"id\":\"$CLIENT_ROLE_ID\",\"name\":\"CLIENT\"},{\"id\":\"$ADMIN_ROLE_ID\",\"name\":\"ADMIN\"}]" 2>/dev/null || true

echo "✅ Realm $REALM configuré !"
echo "➡️  Login 1: vincent.courtois0@gmail.com (mot de passe : OVH_USER_PASSWORD de k8s/.ovh-env)"
echo "➡️  Login 2: chocobonette@hotmail.fr (même mot de passe)"
