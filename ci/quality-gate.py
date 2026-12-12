#!/usr/bin/env python3
"""Vérifie le quality gate SonarQube des analyses qui viennent d'être envoyées (sans webhook).

Usage : quality-gate.py [report-task.txt ...]   (défaut : */target/sonar/report-task.txt)
Variables : SONAR_HOST_URL, SONAR_AUTH_TOKEN (fournies par withSonarQubeEnv dans Jenkins).
Pour chaque analyse : lit le ceTaskId écrit par le scanner, attend la fin du traitement côté serveur,
puis lit le verdict. Code de retour non nul si une analyse échoue ou si un quality gate n'est pas vert.
"""
import base64
import glob
import json
import os
import sys
import time
import urllib.error
import urllib.request

host = os.environ['SONAR_HOST_URL'].rstrip('/')
auth = 'Basic ' + base64.b64encode((os.environ['SONAR_AUTH_TOKEN'] + ':').encode()).decode()


def get(path):
    req = urllib.request.Request(host + path, headers={'Authorization': auth})
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.load(r)


reports = sys.argv[1:] or sorted(glob.glob('*/target/sonar/report-task.txt'))
reports = [r for r in reports if os.path.exists(r)]
if not reports:
    raise SystemExit('Aucune analyse SonarQube trouvée (report-task.txt)')
failed = []
for path in reports:
    props = dict(l.strip().split('=', 1) for l in open(path) if '=' in l)
    project = props.get('projectKey', path.split('/')[0])
    while True:
        task = get('/api/ce/task?id=' + props['ceTaskId'])['task']
        if task['status'] in ('SUCCESS', 'FAILED', 'CANCELED'):
            break
        time.sleep(3)
    if task['status'] != 'SUCCESS':
        print(project, ': analyse en échec (', task['status'], ')')
        failed.append(project)
        continue
    try:
        qg = get('/api/qualitygates/project_status?analysisId=' + task['analysisId'])['projectStatus']
    except urllib.error.HTTPError as e:
        raise SystemExit(f'Lecture du quality gate refusée (HTTP {e.code}) : le token doit avoir le droit '
                         'Browse sur les projets (token utilisateur plutôt que Global Analysis Token).')
    print(project, ':', qg['status'], '—', props.get('dashboardUrl', ''))
    for c in qg.get('conditions', []):
        if c['status'] != 'OK':
            print('  ✗', c['metricKey'], '=', c.get('actualValue'), c['comparator'], c.get('errorThreshold'))
    if qg['status'] not in ('OK', 'NONE'):
        failed.append(project)
raise SystemExit('Quality gate en échec : ' + ', '.join(failed) if failed else 0)
