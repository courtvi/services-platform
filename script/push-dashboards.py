#!/usr/bin/env python3
"""Pousse des tableaux de bord dans le Grafana de la stack d'observabilité commune.

Usage : push-dashboards.py <dossier Grafana> <tableau.json>...
  GRAFANA_URL : adresse de Grafana (défaut http://127.0.0.1:3000)

Le dossier Grafana (uid = titre) est créé s'il n'existe pas ; chaque tableau est remplacé
(overwrite) : la source de vérité reste le générateur du projet, pas l'interface de Grafana.
Code de retour 0 même si Grafana est injoignable : la télémétrie ne doit jamais bloquer un
déploiement (un avertissement est affiché).
"""
import json
import os
import sys
import urllib.error
import urllib.request

URL = os.environ.get("GRAFANA_URL", "http://127.0.0.1:3000").rstrip("/")


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(URL + path, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=10) as resp:
        return resp.status, json.loads(resp.read() or b"{}")


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    folder, files = sys.argv[1], sys.argv[2:]
    try:
        call("GET", "/api/health")
    except (urllib.error.URLError, OSError) as e:
        print(f"! Grafana injoignable ({URL}) : tableaux non mis à jour ({e}). "
              f"Démarrer la stack d'observabilité commune puis redéployer.")
        return
    try:
        try:
            call("GET", f"/api/folders/{folder}")
        except urllib.error.HTTPError as e:
            if e.code != 404:
                raise
            call("POST", "/api/folders", {"uid": folder, "title": folder})
        for path in files:
            with open(path, encoding="utf-8") as f:
                dash = json.load(f)
            dash.pop("id", None)
            call("POST", "/api/dashboards/db",
                 {"dashboard": dash, "folderUid": folder, "overwrite": True,
                  "message": "déploiement"})
            print(f"tableau « {dash.get('title')} » → dossier {folder}")
    except urllib.error.HTTPError as e:
        print(f"! Grafana a refusé la mise à jour des tableaux : HTTP {e.code} {e.read()[:300]!r}")


if __name__ == "__main__":
    main()
