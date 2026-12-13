#!/usr/bin/env python3
"""
Prépare Keycloak pour la plateforme (idempotent) :
  - realm lorrconnect importé depuis realm-export.json s'il n'existe pas
  - clients publics du front (chabeille, cuvedesaulnes) s'ils n'existent pas
  - rôles CLIENT et ADMIN du realm (lus par le front et les microservices dans realm_access.roles)
  - migration : l'ancien client « haller » et ses rôles sont retirés (droits recopiés en rôles du realm)
  - compte APP_USER avec les deux rôles. Son mot de passe n'est JAMAIS modifié par ce script : il se gère
    dans la console Keycloak. Si le compte n'existe pas, il n'est créé que si APP_PASSWORD est fourni.
  - attribut utilisateur numeroClient (exigé par commande-service pour passer commande) :
    déclaré dans le profil utilisateur, copié dans les jetons des clients du front,
    renseigné sur le compte (APP_NUMERO_CLIENT, défaut CLI-00001) s'il ne l'est pas déjà
Usage : APP_USER=... [APP_PASSWORD=...] python3 keycloak-setup.py <realm-export.json>
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

KC = os.environ.get("KC_URL", "http://localhost:30090")
REALM = "lorrconnect"
FRONT = "http://localhost:30080"
PUBLIC_URL = os.environ.get("PUBLIC_URL", "").rstrip("/")
# Origines autorisées pour les clients du front : local, plus l'adresse publique si elle est définie
FRONT_ORIGINS = [FRONT] + ([PUBLIC_URL] if PUBLIC_URL else [])
FRONT_CLIENTS = ["chabeille", "cuvedesaulnes"]
ROLES = ["CLIENT", "ADMIN"]
NUMERO_CLIENT_ATTR = "numeroClient"


def call(method, path, token=None, body=None, form=None):
    headers = {}
    data = None
    if token:
        headers["Authorization"] = "Bearer " + token
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    if form is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        data = urllib.parse.urlencode(form).encode()
    req = urllib.request.Request(KC + path, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return resp.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        return e.code, None


def login(user, password):
    return call("POST", "/realms/master/protocol/openid-connect/token", form={
        "grant_type": "password", "client_id": "admin-cli", "username": user, "password": password})


def rotate_legacy_admin(token, user, password):
    """Le compte admin a encore l'ancien mot de passe « admin » (manifeste d'avant le secret) : on le remplace."""
    _, users = call("GET", f"/admin/realms/master/users?username={urllib.parse.quote(user)}&exact=true", token)
    if not users:
        sys.exit(f"✘ compte {user} introuvable dans le realm master")
    status, _ = call("PUT", f"/admin/realms/master/users/{users[0]['id']}/reset-password", token,
                     {"type": "password", "value": password, "temporary": False})
    if status != 204:
        sys.exit(f"✘ remplacement du mot de passe admin Keycloak impossible ({status})")
    print("  ✓ mot de passe admin Keycloak remplacé (admin/admin retiré, nouveau mot de passe dans keycloak-admin-secret)")


def admin_token():
    user = os.environ.get("KC_ADMIN", "admin")
    password = os.environ.get("KC_ADMIN_PASSWORD", "admin")
    status = None
    for _ in range(36):  # jusqu'à 3 minutes : Keycloak met du temps au premier démarrage
        try:
            status, data = login(user, password)
            if status == 200:
                return data["access_token"]
            if password != "admin":
                legacy_status, legacy = login(user, "admin")
                if legacy_status == 200:
                    rotate_legacy_admin(legacy["access_token"], user, password)
                    continue
        except OSError:
            status = None
        time.sleep(5)
    if status in (400, 401):
        sys.exit(f"✘ identifiants d'administration Keycloak refusés ({status}) : vérifier keycloak-admin-secret")
    sys.exit("✘ Keycloak injoignable sur " + KC)


def client_uuid(token, client_id):
    _, found = call("GET", f"/admin/realms/{REALM}/clients?clientId={client_id}", token)
    return found[0]["id"] if found else None


def main():
    export_file = sys.argv[1]
    user, password = os.environ["APP_USER"], os.environ.get("APP_PASSWORD", "")
    token = admin_token()

    # 1. Realm
    status, _ = call("GET", f"/admin/realms/{REALM}", token)
    if status == 404:
        with open(export_file, encoding="utf-8") as f:
            realm = json.load(f)
        status, _ = call("POST", "/admin/realms", token, realm)
        print(f"  + realm {REALM} importé" if status == 201 else f"  ✘ import du realm : HTTP {status}")
    else:
        print(f"  = realm {REALM}")

    # 2. Clients publics du front (créés, ou complétés avec les origines manquantes)
    redirects = [o + "/*" for o in FRONT_ORIGINS]
    for cid in FRONT_CLIENTS:
        uuid = client_uuid(token, cid)
        if not uuid:
            status, _ = call("POST", f"/admin/realms/{REALM}/clients", token, {
                "clientId": cid, "enabled": True, "publicClient": True,
                "standardFlowEnabled": True, "directAccessGrantsEnabled": False,
                "redirectUris": redirects, "webOrigins": FRONT_ORIGINS,
                "attributes": {"post.logout.redirect.uris": "+", "pkce.code.challenge.method": "S256"}})
            print(f"  + client {cid}" if status == 201 else f"  ✘ client {cid} : HTTP {status}")
            continue
        _, client = call("GET", f"/admin/realms/{REALM}/clients/{uuid}", token)
        missing_r = [r for r in redirects if r not in client.get("redirectUris", [])]
        missing_o = [o for o in FRONT_ORIGINS if o not in client.get("webOrigins", [])]
        if missing_r or missing_o:
            client["redirectUris"] = client.get("redirectUris", []) + missing_r
            client["webOrigins"] = client.get("webOrigins", []) + missing_o
            status, _ = call("PUT", f"/admin/realms/{REALM}/clients/{uuid}", token, client)
            print(f"  ✓ client {cid} : ajout de {', '.join(missing_r + missing_o)}" if status == 204
                  else f"  ✘ client {cid} : HTTP {status}")
        else:
            print(f"  = client {cid}")

    # 3. Rôles du realm, valables pour les deux boutiques
    for role in ROLES:
        status, _ = call("POST", f"/admin/realms/{REALM}/roles", token, {"name": role})
        print(f"  + rôle {role} (realm)" if status == 201 else f"  = rôle {role} (realm)")
    realm_roles = {}
    for role in ROLES:
        status, r = call("GET", f"/admin/realms/{REALM}/roles/{role}", token)
        if status != 200 or not r:
            sys.exit(f"✘ rôle {role} du realm introuvable : HTTP {status}")
        realm_roles[role] = {"id": r["id"], "name": r["name"]}

    # 3 bis. Migration : l'ancien client « haller » portait les rôles. Chaque utilisateur qui les avait
    #        reçoit les mêmes rôles au niveau du realm, puis le client est supprimé. Rien n'est supprimé
    #        si une recopie échoue (relancer le script reprend là où il s'est arrêté).
    haller = client_uuid(token, "haller")
    if haller:
        recopie_ok = True
        for role in ROLES:
            status, users = call("GET", f"/admin/realms/{REALM}/clients/{haller}/roles/{role}/users?max=10000", token)
            if status == 404:
                continue
            if status != 200:
                recopie_ok = False
                print(f"  ✘ lecture des titulaires de haller/{role} : HTTP {status}")
                continue
            for u in users or []:
                status, _ = call("POST", f"/admin/realms/{REALM}/users/{u['id']}/role-mappings/realm", token,
                                 [realm_roles[role]])
                if status == 204:
                    print(f"  ✓ {u.get('username')} : {role} recopié en rôle du realm")
                else:
                    recopie_ok = False
                    print(f"  ✘ {u.get('username')} : recopie de {role} : HTTP {status}")
        if recopie_ok:
            status, _ = call("DELETE", f"/admin/realms/{REALM}/clients/{haller}", token)
            print("  ✓ ancien client haller supprimé" if status == 204 else f"  ✘ suppression du client haller : HTTP {status}")
        else:
            print("  ! client haller conservé : recopie incomplète, relancer le script")

    # 4. Attribut numeroClient : déclaré dans le profil utilisateur (Keycloak 24+ refuse sinon
    #    les attributs non déclarés), puis copié dans les jetons des clients du front
    status, profile = call("GET", f"/admin/realms/{REALM}/users/profile", token)
    if status == 200 and profile is not None:
        if any(a.get("name") == NUMERO_CLIENT_ATTR for a in profile.get("attributes", [])):
            print(f"  = attribut {NUMERO_CLIENT_ATTR}")
        else:
            profile.setdefault("attributes", []).append({
                "name": NUMERO_CLIENT_ATTR, "displayName": "Numéro client", "multivalued": False,
                "permissions": {"view": ["admin", "user"], "edit": ["admin"]}})
            status, _ = call("PUT", f"/admin/realms/{REALM}/users/profile", token, profile)
            print(f"  + attribut {NUMERO_CLIENT_ATTR}" if status == 200 else f"  ✘ attribut {NUMERO_CLIENT_ATTR} : HTTP {status}")
    for cid in FRONT_CLIENTS:
        uuid = client_uuid(token, cid)
        if not uuid:
            continue
        _, mappers = call("GET", f"/admin/realms/{REALM}/clients/{uuid}/protocol-mappers/models", token)
        if any(m.get("config", {}).get("claim.name") == NUMERO_CLIENT_ATTR for m in (mappers or [])):
            print(f"  = mapper {NUMERO_CLIENT_ATTR} sur {cid}")
            continue
        status, _ = call("POST", f"/admin/realms/{REALM}/clients/{uuid}/protocol-mappers/models", token, {
            "name": NUMERO_CLIENT_ATTR, "protocol": "openid-connect",
            "protocolMapper": "oidc-usermodel-attribute-mapper",
            "config": {"user.attribute": NUMERO_CLIENT_ATTR, "claim.name": NUMERO_CLIENT_ATTR,
                       "jsonType.label": "String", "access.token.claim": "true",
                       "id.token.claim": "true", "userinfo.token.claim": "true"}})
        print(f"  + mapper {NUMERO_CLIENT_ATTR} sur {cid}" if status == 201 else f"  ✘ mapper sur {cid} : HTTP {status}")

    # 5. Compte de connexion : rôles assurés ; mot de passe jamais modifié (il se gère dans la console Keycloak)
    _, users = call("GET", f"/admin/realms/{REALM}/users?username={urllib.parse.quote(user)}&exact=true", token)
    if not users:
        if not password:
            print(f"  ! compte {user} absent : créez-le dans la console Keycloak (realm {REALM}),"
                  f" ou relancez avec APP_PASSWORD=… pour le créer avec ce mot de passe")
            return
        status, _ = call("POST", f"/admin/realms/{REALM}/users", token, {
            "username": user, "email": user, "firstName": "Admin", "lastName": "Local",
            "enabled": True, "emailVerified": True,
            "credentials": [{"type": "password", "value": password, "temporary": False}]})
        print(f"  + compte {user} (mot de passe fourni par APP_PASSWORD)" if status == 201 else f"  ✘ compte {user} : HTTP {status}")
        _, users = call("GET", f"/admin/realms/{REALM}/users?username={urllib.parse.quote(user)}&exact=true", token)
    else:
        print(f"  = compte {user} (mot de passe inchangé)")
    user_id = users[0]["id"]
    status, _ = call("POST", f"/admin/realms/{REALM}/users/{user_id}/role-mappings/realm", token,
                     [realm_roles[r] for r in ROLES])
    print("  ✓ rôles CLIENT + ADMIN attribués (realm)" if status == 204 else f"  ✘ rôles du compte : HTTP {status}")

    # 6. Numéro client du compte : renseigné seulement s'il est absent (une valeur saisie à la main est gardée)
    _, account = call("GET", f"/admin/realms/{REALM}/users/{user_id}", token)
    attrs = account.get("attributes") or {}
    if attrs.get(NUMERO_CLIENT_ATTR):
        print(f"  = {NUMERO_CLIENT_ATTR} : {attrs[NUMERO_CLIENT_ATTR][0]}")
    else:
        numero = os.environ.get("APP_NUMERO_CLIENT", "CLI-00001")
        attrs[NUMERO_CLIENT_ATTR] = [numero]
        account["attributes"] = attrs
        status, _ = call("PUT", f"/admin/realms/{REALM}/users/{user_id}", token, account)
        print(f"  + {NUMERO_CLIENT_ATTR} : {numero}" if status == 204 else f"  ✘ {NUMERO_CLIENT_ATTR} : HTTP {status}")


if __name__ == "__main__":
    main()
