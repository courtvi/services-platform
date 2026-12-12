#!/usr/bin/env python3
"""Crée (ou met à jour) dans Jenkins les sept jobs dédiés aux services : services-platform-<image>.

Chaque job reprend la configuration du job services-platform (dépôt git, branche, identifiants), avec
son propre Jenkinsfile (ci/jobs/<image>.Jenkinsfile). Les déclencheurs et les paramètres du job
d'origine ne sont pas recopiés : chaque job déclare les siens à son premier lancement (ci/service.groovy),
et c'est l'orchestrateur services-platform qui le lance (pas de contrôle nocturne propre).
Idempotent : relancer le script remet les jobs à jour.

Usage :
  JENKINS_URL=http://localhost:8080 JENKINS_USER=<login> JENKINS_TOKEN=<jeton d'API> python3 ci/create-jobs.py
  (jeton d'API : Jenkins → votre nom → Security → API Token → Add new token)
Variables facultatives : SOURCE_JOB (défaut services-platform), PREFIX (défaut services-platform-).
"""
import base64
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

IMAGES = ["eureka-server", "api-gateway", "product-service", "client-service",
          "commande-service", "devis-service", "frontend"]

URL = os.environ.get("JENKINS_URL", "").rstrip("/")
USER = os.environ.get("JENKINS_USER", "")
TOKEN = os.environ.get("JENKINS_TOKEN", "")
SOURCE = os.environ.get("SOURCE_JOB", "services-platform")
PREFIX = os.environ.get("PREFIX", "services-platform-")
if not (URL and USER and TOKEN):
    sys.exit(__doc__)
AUTH = "Basic " + base64.b64encode(f"{USER}:{TOKEN}".encode()).decode()

# Propriétés du job d'origine à ne pas recopier : déclencheurs (cron nocturne), paramètres, etc.
PROPRIETES_RETIREES = ("PipelineTriggersJobProperty", "ParametersDefinitionProperty",
                       "DisableConcurrentBuildsJobProperty", "BuildDiscarderProperty")


def appel(method, path, body=None):
    req = urllib.request.Request(URL + path, data=body, method=method,
                                 headers={"Authorization": AUTH, "Content-Type": "application/xml; charset=utf-8"})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()


status, base = appel("GET", f"/job/{urllib.parse.quote(SOURCE)}/config.xml")
if status != 200:
    sys.exit(f"Lecture de la configuration du job {SOURCE} impossible (HTTP {status}) : URL, login ou jeton ?")

for image in IMAGES:
    root = ET.fromstring(base)
    script = root.find("./definition/scriptPath")
    if script is None:
        sys.exit(f"Le job {SOURCE} n'est pas un « Pipeline script from SCM » : scriptPath introuvable")
    script.text = f"ci/jobs/{image}.Jenkinsfile"
    desc = root.find("description")
    if desc is None:
        desc = ET.SubElement(root, "description")
    desc.text = (f"Pipeline dédié au service {image} : build, tests, analyses, image, SonarQube, push et "
                 f"déploiement de ce seul service. Lancé par {SOURCE} quand le service change. "
                 f"Créé par ci/create-jobs.py.")
    props = root.find("properties")
    if props is not None:
        for p in list(props):
            if any(p.tag.endswith(n) for n in PROPRIETES_RETIREES):
                props.remove(p)
    # Déclencheurs déclarés directement sur le job (ancien format)
    trig = root.find("triggers")
    if trig is not None:
        for t in list(trig):
            trig.remove(t)
    xml = b"<?xml version='1.1' encoding='UTF-8'?>\n" + ET.tostring(root, encoding="utf-8")

    nom = PREFIX + image
    status, _ = appel("GET", f"/job/{urllib.parse.quote(nom)}/api/json")
    if status == 200:
        status, rep = appel("POST", f"/job/{urllib.parse.quote(nom)}/config.xml", xml)
        action = "mis à jour"
    else:
        status, rep = appel("POST", f"/createItem?name={urllib.parse.quote(nom)}", xml)
        action = "créé"
    if status in (200, 201):
        print(f"✔ {nom} {action}")
    else:
        sys.exit(f"✘ {nom} : HTTP {status} {rep[:300]!r}")

print(f"Jobs prêts. Lancez une fois chacun à la main (ou un build de {SOURCE}) pour qu'ils enregistrent leurs paramètres.")
