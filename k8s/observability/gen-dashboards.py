#!/usr/bin/env python3
# =============================================================================
# Génère k8s/observability/dashboards/*.json : les tableaux de bord Grafana du projet, poussés à
# chaque déploiement dans le Grafana de la stack d'observabilité commune (dossier « services-platform »,
# script/push-dashboards.py).
#   - Golden signals : trafic, erreurs, latence, saturation par service
#   - SLI / SLO      : disponibilité et latence, budget d'erreur, burn rate
#   - Bases de données : Postgres (disponibilité, connexions, activité, cache, verrous, taille)
#
# Usage : python3 k8s/observability/gen-dashboards.py   (puis redéployer)
# Chaque déploiement remplace les tableaux : les modifications faites dans Grafana ne sont pas
# conservées, on change ce script.
# =============================================================================
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
OUT_DIR = os.path.join(HERE, "dashboards")

DS = {"type": "prometheus", "uid": "${datasource}"}

# Métriques de l'agent OpenTelemetry (http.server.request.duration, en secondes)
REQ = "http_server_request_duration_seconds_count"
BUCKET = "http_server_request_duration_seconds_bucket"
# Les sondes Kubernetes (/manage/...) ne sont pas du trafic utilisateur : exclues partout
NOPROBE = 'http_route!~"/manage.*"'
SEL = '{job=~"$job", ' + NOPROBE + '}'
SEL_5XX = '{job=~"$job", ' + NOPROBE + ', http_response_status_code=~"5.."}'
SEL_4XX = '{job=~"$job", ' + NOPROBE + ', http_response_status_code=~"4.."}'


def var_datasource():
    return {"name": "datasource", "label": "Source", "type": "datasource", "query": "prometheus",
            "current": {}, "hide": 0}


# Services du projet (OTEL_SERVICE_NAME des manifestes k8s) : le Grafana est partagé avec d'autres projets
# (gk-production), la liste « Service » et « All » se limitent à ceux-ci. À compléter si un service est ajouté.
JOB_REGEX = "/^(api-gateway|client-service|commande-service|devis-service|eureka-server|product-service)$/"


def var_job(multi, default):
    current = {"text": default, "value": default}
    if multi:
        current = {"text": ["All"], "value": ["$__all"]}
    return {"name": "job", "label": "Service", "type": "query", "datasource": DS,
            "query": {"query": f"label_values({REQ}, job)", "refId": "job"},
            "definition": f"label_values({REQ}, job)", "refresh": 2, "sort": 1,
            "regex": JOB_REGEX,
            "multi": multi, "includeAll": multi, "current": current, "hide": 0}


def var_custom(name, label, options, default):
    return {"name": name, "label": label, "type": "custom", "query": ",".join(options),
            "current": {"text": default, "value": default},
            "options": [{"text": o, "value": o, "selected": o == default} for o in options], "hide": 0}


def thresholds(steps):
    return {"mode": "absolute",
            "steps": [{"color": c, "value": v} for c, v in steps]}


GREEN_ONLY = thresholds([("green", None)])


def target(expr, legend="", ref="A", instant=False):
    t = {"datasource": DS, "expr": expr, "legendFormat": legend, "refId": ref, "range": not instant}
    if instant:
        t["instant"] = True
    return t


class Layout:
    def __init__(self):
        self.y = 0
        self.x = 0
        self.row_h = 0
        self.pid = 0

    def place(self, w, h):
        if self.x + w > 24:
            self.y += self.row_h
            self.x, self.row_h = 0, 0
        pos = {"x": self.x, "y": self.y, "w": w, "h": h}
        self.x += w
        self.row_h = max(self.row_h, h)
        return pos

    def newline(self):
        if self.x:
            self.y += self.row_h
            self.x, self.row_h = 0, 0

    def next_id(self):
        self.pid += 1
        return self.pid


def row(L, title):
    L.newline()
    p = {"type": "row", "title": title, "id": L.next_id(), "collapsed": False, "panels": [],
         "gridPos": {"x": 0, "y": L.y, "w": 24, "h": 1}}
    L.y += 1
    return p


def stat(L, title, expr, unit, th=GREEN_ONLY, decimals=None, desc="", w=6, h=4):
    d = {"unit": unit, "thresholds": th, "color": {"mode": "thresholds"}}
    if decimals is not None:
        d["decimals"] = decimals
    return {"type": "stat", "title": title, "description": desc, "id": L.next_id(), "datasource": DS,
            "gridPos": L.place(w, h), "targets": [target(expr, instant=True)],
            "fieldConfig": {"defaults": d, "overrides": []},
            "options": {"reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False},
                        "colorMode": "background", "graphMode": "none", "textMode": "value",
                        "justifyMode": "center", "orientation": "auto"}}


def ts(L, title, targets, unit, desc="", w=12, h=8, th=None, min_=None, max_=None):
    d = {"unit": unit, "color": {"mode": "palette-classic"},
         "custom": {"lineWidth": 2, "fillOpacity": 10, "showPoints": "never", "spanNulls": True,
                    "thresholdsStyle": {"mode": "dashed" if th else "off"}}}
    if th:
        d["thresholds"] = th
    if min_ is not None:
        d["min"] = min_
    if max_ is not None:
        d["max"] = max_
    tg = [target(e, lg, chr(ord("A") + i)) for i, (e, lg) in enumerate(targets)]
    return {"type": "timeseries", "title": title, "description": desc, "id": L.next_id(), "datasource": DS,
            "gridPos": L.place(w, h), "targets": tg,
            "fieldConfig": {"defaults": d, "overrides": []},
            "options": {"legend": {"displayMode": "table", "placement": "bottom",
                                   "calcs": ["lastNotNull", "max"]},
                        "tooltip": {"mode": "multi", "sort": "desc"}}}


def dashboard(uid, title, desc, panels, variables, time_from="now-6h"):
    return {"uid": uid, "title": title, "description": desc, "tags": ["services-platform"],
            "timezone": "browser", "schemaVersion": 39, "version": 1, "editable": True,
            "refresh": "30s", "time": {"from": time_from, "to": "now"},
            "templating": {"list": variables}, "annotations": {"list": []}, "panels": panels}


# -----------------------------------------------------------------------------
# Golden signals
# -----------------------------------------------------------------------------
def rate_req(sel, by="job", w="5m"):
    return f"sum by ({by}) (rate({REQ}{sel}[{w}]))"


def quantile(q, by="job"):
    return f"histogram_quantile({q}, sum by ({by}, le) (rate({BUCKET}{SEL}[5m])))"


HEAP_USED = '{__name__=~"jvm_memory_used_bytes|jvm_memory_used", jvm_memory_type="heap", job=~"$job"}'
HEAP_LIMIT = '{__name__=~"jvm_memory_limit_bytes|jvm_memory_limit", jvm_memory_type="heap", job=~"$job"}'
CPU = '{__name__=~"jvm_cpu_recent_utilization_ratio|jvm_cpu_recent_utilization", job=~"$job"}'
THREADS = '{__name__=~"jvm_thread_count|process_runtime_jvm_threads_count", job=~"$job"}'


def golden():
    L = Layout()
    P = []
    P.append(row(L, "Vue d'ensemble (services sélectionnés)"))
    P.append(stat(L, "Trafic", f"sum(rate({REQ}{SEL}[5m]))", "reqps", decimals=2,
                  desc="Requêtes par seconde (hors sondes Kubernetes), moyenne sur 5 min"))
    P.append(stat(L, "Erreurs 5xx", f"(sum(rate({REQ}{SEL_5XX}[5m])) or vector(0)) / sum(rate({REQ}{SEL}[5m]))",
                  "percentunit", thresholds([("green", None), ("orange", 0.01), ("red", 0.05)]), 2,
                  desc="Part des requêtes en erreur serveur (5xx) sur 5 min"))
    P.append(stat(L, "Latence p95", f"histogram_quantile(0.95, sum by (le) (rate({BUCKET}{SEL}[5m])))", "s",
                  thresholds([("green", None), ("orange", 0.5), ("red", 1)]), 3,
                  desc="95 % des requêtes répondent en moins de cette durée (5 min)"))
    P.append(stat(L, "Saturation mémoire (max)",
                  f"max(sum by (job, instance) ({HEAP_USED}) / sum by (job, instance) ({HEAP_LIMIT}))",
                  "percentunit", thresholds([("green", None), ("orange", 0.75), ("red", 0.9)]), 1,
                  desc="Instance la plus chargée : heap utilisé / heap maximum"))

    P.append(row(L, "Trafic et erreurs"))
    P.append(ts(L, "Trafic par service", [(rate_req(SEL), "{{job}}")], "reqps",
                "Requêtes par seconde, hors sondes Kubernetes"))
    P.append(ts(L, "Taux d'erreur 5xx par service",
                [(f"(sum by (job) (rate({REQ}{SEL_5XX}[5m])) or (sum by (job) (rate({REQ}{SEL}[5m])) * 0))"
                  f" / sum by (job) (rate({REQ}{SEL}[5m]))", "{{job}}")],
                "percentunit", "Erreurs serveur : ce qui consomme le budget d'erreur", min_=0,
                th=thresholds([("green", None), ("red", 0.01)])))
    P.append(ts(L, "Erreurs 4xx par service", [(rate_req(SEL_4XX), "{{job}}")], "reqps",
                "Erreurs client (401, 403, 404…) : souvent normales, à surveiller en cas de pic"))
    P.append(ts(L, "Trafic par code HTTP", [(rate_req(SEL, "http_response_status_code"), "{{http_response_status_code}}")],
                "reqps", "Répartition des réponses par code HTTP"))

    P.append(row(L, "Latence"))
    P.append(ts(L, "Latence p95 par service", [(quantile(0.95), "{{job}}")], "s",
                "95 % des requêtes répondent en moins de cette durée",
                th=thresholds([("green", None), ("red", 0.5)]), min_=0))
    P.append(ts(L, "Latence p50 / p95 / p99 (services sélectionnés)",
                [(f"histogram_quantile({q}, sum by (le) (rate({BUCKET}{SEL}[5m])))", lg)
                 for q, lg in [(0.5, "p50"), (0.95, "p95"), (0.99, "p99")]], "s", min_=0))
    P.append(ts(L, "Latence p95 par route", [(quantile(0.95, "job, http_route"), "{{job}} {{http_route}}")], "s",
                "Les routes les plus lentes", w=24, min_=0))

    P.append(row(L, "Saturation"))
    P.append(ts(L, "CPU par instance", [(f"max by (job, instance) ({CPU})", "{{instance}}")], "percentunit",
                "Utilisation CPU récente de la JVM", w=8, min_=0,
                th=thresholds([("green", None), ("red", 0.8)])))
    P.append(ts(L, "Heap par instance", [(f"sum by (job, instance) ({HEAP_USED}) / sum by (job, instance) ({HEAP_LIMIT})",
                                          "{{instance}}")], "percentunit", "Heap utilisé / heap maximum",
                w=8, min_=0, max_=1, th=thresholds([("green", None), ("red", 0.9)])))
    P.append(ts(L, "Threads par instance", [(f"max by (job, instance) ({THREADS})", "{{instance}}")], "short",
                w=8, min_=0))
    P.append(ts(L, "Connexions Postgres utilisées",
                [("sum by (database) (pg_stat_activity_count) / max by (database) (pg_settings_max_connections)",
                  "{{database}}")], "percentunit", "Connexions ouvertes / max_connections, par base",
                min_=0, max_=1, th=thresholds([("green", None), ("red", 0.8)])))
    P.append(ts(L, "Disponibilité des bases (exporteurs)", [("pg_up", "{{database}}")], "short",
                "1 = l'exporteur joint la base", min_=0, max_=1))

    return dashboard("sp-golden-signals", "Golden signals", "Trafic, erreurs, latence et saturation par service",
                     P, [var_datasource(), var_job(True, "All")])


# -----------------------------------------------------------------------------
# SLI / SLO
# -----------------------------------------------------------------------------
def err_ratio(w):
    return f"((sum(increase({REQ}{SEL_5XX}[{w}])) or vector(0)) / sum(increase({REQ}{SEL}[{w}])))"


def slow_ratio(w):
    # requêtes plus lentes que le seuil = 1 - (requêtes sous le seuil / total)
    return (f"(1 - (sum(increase({BUCKET}{{job=~\"$job\", {NOPROBE}, le=\"$seuil\"}}[{w}]))"
            f" / sum(increase({REQ}{SEL}[{w}]))))")


BUDGET_DISPO = "(1 - $slo_dispo / 100)"
BUDGET_LAT = "(1 - $slo_latence / 100)"
BURN_TH = thresholds([("green", None), ("orange", 6), ("red", 14.4)])
BUDGET_TH = thresholds([("red", None), ("orange", 0.25), ("green", 0.5)])
SLI_TH = thresholds([("red", None), ("orange", 0.99), ("green", 0.995)])


def slo_section(L, P, name, ratio, budget, slo_var, sli_desc):
    P.append(row(L, name))
    P.append(stat(L, f"SLI {name.lower()} ($fenetre)", f"1 - {ratio('$fenetre')}", "percentunit", SLI_TH, 3,
                  sli_desc, w=5))
    P.append(stat(L, "Objectif (SLO)", f"vector(${slo_var} / 100)", "percentunit", GREEN_ONLY, 2, w=4))
    P.append(stat(L, "Budget d'erreur restant", f"1 - {ratio('$fenetre')} / {budget}", "percentunit", BUDGET_TH, 1,
                  "Part du budget d'erreur encore disponible sur la fenêtre. Négatif : SLO non tenu.", w=5))
    P.append(stat(L, "Burn rate 1 h", f"{ratio('1h')} / {budget}", "suffix: ×", BURN_TH, 1,
                  "Vitesse de consommation du budget sur la dernière heure. 1 = budget épuisé pile en fin de "
                  "fenêtre ; ≥ 14,4 = alerte rapide (2 % du budget de 30 jours brûlé en 1 h)", w=5))
    P.append(stat(L, "Burn rate 6 h", f"{ratio('6h')} / {budget}", "suffix: ×", BURN_TH, 1,
                  "Sur 6 h ; ≥ 6 = alerte (5 % du budget de 30 jours brûlé en 6 h)", w=5))
    P.append(ts(L, f"SLI {name.lower()} glissant (1 h) et objectif",
                [(f"1 - {ratio('1h')}", "SLI (1 h)"), (f"vector(${slo_var} / 100)", "objectif")],
                "percentunit", max_=1))
    P.append(ts(L, "Burn rate (1 h et 6 h)",
                [(f"{ratio('1h')} / {budget}", "1 h"), (f"{ratio('6h')} / {budget}", "6 h")], "suffix: ×",
                "Seuils : 6 (6 h) et 14,4 (1 h), méthode multi-fenêtres du SRE workbook de Google",
                th=thresholds([("green", None), ("orange", 6), ("red", 14.4)]), min_=0))


def sli_slo():
    L = Layout()
    P = []
    slo_section(L, P, "Disponibilité", err_ratio, BUDGET_DISPO, "slo_dispo",
                "Part des requêtes sans erreur serveur (5xx), sondes exclues")
    slo_section(L, P, "Latence", slow_ratio, BUDGET_LAT, "slo_latence",
                "Part des requêtes servies en moins de $seuil s, sondes exclues")
    variables = [var_datasource(), var_job(False, "api-gateway"),
                 var_custom("slo_dispo", "SLO disponibilité (%)", ["99", "99.5", "99.9"], "99.5"),
                 var_custom("slo_latence", "SLO latence (%)", ["95", "99", "99.5"], "99"),
                 var_custom("seuil", "Seuil de latence (s)", ["0.1", "0.25", "0.5", "1"], "0.5"),
                 var_custom("fenetre", "Fenêtre du SLO", ["7d", "30d"], "30d")]
    return dashboard("sp-sli-slo", "SLI / SLO",
                     "Objectifs de service : disponibilité et latence, budget d'erreur et burn rate. "
                     "Par défaut sur api-gateway, le point d'entrée des utilisateurs.",
                     P, variables, time_from="now-24h")


# -----------------------------------------------------------------------------
# Bases de données (Postgres, via les exporteurs postgres-exporter des pods Postgres)
# -----------------------------------------------------------------------------
# Libellé « database » : la base surveillée (commande, keycloak), posé par le collecteur
# (otel-collector.yml) ; « datname » : la base Postgres interne vue par l'exporteur.
DB = 'job="postgres", database=~"$database"'
APP_DB = DB + ', datname!~"template.*"'      # sans les bases modèles de Postgres


def pg_counter(name, extra=""):
    # Compteurs de l'exporteur : le suffixe _total peut être ajouté à la conversion OpenTelemetry → Prometheus
    return '{__name__=~"' + name + '(_total)?", ' + APP_DB + extra + '}'


def pg_rate(name, by="database", extra=""):
    return f"sum by ({by}) (rate({pg_counter(name, extra)}[5m]))"


CACHE_HIT = (f"{pg_rate('pg_stat_database_blks_hit', '{by}')} / ({pg_rate('pg_stat_database_blks_hit', '{by}')}"
             f" + {pg_rate('pg_stat_database_blks_read', '{by}')})")
MAX_TX = '{__name__=~"pg_stat_activity_max_tx_duration(_seconds)?", ' + DB + '}'


def var_database():
    return {"name": "database", "label": "Base", "type": "query", "datasource": DS,
            "query": {"query": 'label_values(pg_up{job="postgres"}, database)', "refId": "database"},
            "definition": 'label_values(pg_up{job="postgres"}, database)', "refresh": 2, "sort": 1,
            "multi": True, "includeAll": True, "current": {"text": ["All"], "value": ["$__all"]}, "hide": 0}


def databases():
    L = Layout()
    P = []
    P.append(row(L, "Vue d'ensemble (bases sélectionnées)"))
    P.append(stat(L, "Bases joignables", f"sum(pg_up{{{DB}}}) / count(pg_up{{{DB}}})", "percentunit",
                  thresholds([("red", None), ("green", 1)]), 0, w=4,
                  desc="Part des bases que leur exporteur joint (100 % = toutes disponibles)"))
    P.append(stat(L, "Connexions utilisées (max)",
                  f"max(sum by (database) (pg_stat_activity_count{{{DB}}}) / max by (database) (pg_settings_max_connections{{{DB}}}))",
                  "percentunit", thresholds([("green", None), ("orange", 0.7), ("red", 0.9)]), 1, w=4,
                  desc="Base la plus chargée : connexions ouvertes / max_connections"))
    P.append(stat(L, "Cache hit", CACHE_HIT.replace("{by}", "job"), "percentunit",
                  thresholds([("red", None), ("orange", 0.9), ("green", 0.99)]), 2, w=4,
                  desc="Lectures servies depuis la mémoire (shared_buffers) plutôt que le disque. Visé : > 99 %"))
    P.append(stat(L, "Transactions", f"sum(rate({pg_counter('pg_stat_database_xact_commit')}[5m]))"
                  f" + sum(rate({pg_counter('pg_stat_database_xact_rollback')}[5m]))", "ops", decimals=2, w=4,
                  desc="Transactions par seconde (validées + annulées), moyenne sur 5 min"))
    P.append(stat(L, "Deadlocks (1 h)", f"sum(increase({pg_counter('pg_stat_database_deadlocks')}[1h])) or vector(0)",
                  "short", thresholds([("green", None), ("red", 1)]), 0, w=4,
                  desc="Interblocages détectés par Postgres sur la dernière heure"))
    P.append(stat(L, "Taille totale", f"sum(pg_database_size_bytes{{{APP_DB}}})", "bytes", decimals=1, w=4,
                  desc="Espace disque occupé par les bases sélectionnées"))

    P.append(row(L, "Connexions"))
    P.append(ts(L, "Connexions par état", [(f"sum by (database, state) (pg_stat_activity_count{{{DB}}})",
                                             "{{database}} · {{state}}")], "short",
                "active : requête en cours ; idle : connexion ouverte au repos (pool) ; "
                "idle in transaction : transaction ouverte sans activité (à surveiller)", min_=0))
    P.append(ts(L, "Connexions utilisées / max_connections",
                [(f"sum by (database) (pg_stat_activity_count{{{DB}}}) / max by (database) (pg_settings_max_connections{{{DB}}})",
                  "{{database}}")], "percentunit", "Au-delà de 80 %, risque de refus de connexion",
                min_=0, max_=1, th=thresholds([("green", None), ("red", 0.8)])))

    P.append(row(L, "Activité"))
    P.append(ts(L, "Transactions par seconde",
                [(pg_rate("pg_stat_database_xact_commit"), "{{database}} validées"),
                 (pg_rate("pg_stat_database_xact_rollback"), "{{database}} annulées")], "ops",
                "Des annulations en hausse signalent souvent des erreurs applicatives", min_=0))
    P.append(ts(L, "Cache hit par base", [(CACHE_HIT.replace("{by}", "database"), "{{database}}")], "percentunit",
                "Sous 99 % : la base lit beaucoup sur disque (mémoire insuffisante ou requêtes sans index)",
                min_=0, max_=1, th=thresholds([("red", None), ("green", 0.99)])))
    P.append(ts(L, "Lignes lues et écrites",
                [(pg_rate("pg_stat_database_tup_fetched"), "{{database}} lues"),
                 (pg_rate("pg_stat_database_tup_inserted"), "{{database}} insérées"),
                 (pg_rate("pg_stat_database_tup_updated"), "{{database}} modifiées"),
                 (pg_rate("pg_stat_database_tup_deleted"), "{{database}} supprimées")], "rowsps",
                "Lignes par seconde", min_=0))
    P.append(ts(L, "Fichiers temporaires", [(pg_rate("pg_stat_database_temp_bytes"), "{{database}}")], "Bps",
                "Requêtes dont le tri ou le hachage déborde de work_mem sur le disque : à optimiser si fréquent",
                min_=0))

    P.append(row(L, "Verrous et anomalies"))
    P.append(ts(L, "Verrous par mode", [(f"sum by (database, mode) (pg_locks_count{{{APP_DB}}})",
                                          "{{database}} · {{mode}}")], "short",
                "Les verrous exclusifs qui s'accumulent révèlent des transactions qui se bloquent", min_=0))
    P.append(ts(L, "Transaction la plus longue", [(f"max by (database) ({MAX_TX})", "{{database}}")], "s",
                "Durée de la plus vieille transaction ouverte : une transaction longue bloque le nettoyage (VACUUM)",
                min_=0, th=thresholds([("green", None), ("red", 300)])))
    P.append(ts(L, "Deadlocks et conflits",
                [(f"sum by (database) (increase({pg_counter('pg_stat_database_deadlocks')}[5m]))", "{{database}} deadlocks"),
                 (f"sum by (database) (increase({pg_counter('pg_stat_database_conflicts')}[5m]))", "{{database}} conflits")],
                "short", "Nombre sur 5 min ; devrait rester à 0", min_=0))
    P.append(ts(L, "Disponibilité des bases", [(f"pg_up{{{DB}}}", "{{database}}")], "short",
                "1 = l'exporteur joint la base ; 0 = base arrêtée ou injoignable", min_=0, max_=1))

    P.append(row(L, "Stockage"))
    P.append(ts(L, "Taille des bases", [(f"sum by (database, datname) (pg_database_size_bytes{{{APP_DB}}})",
                                          "{{database}} · {{datname}}")], "bytes",
                "Évolution de l'espace disque occupé, par base Postgres", w=24, min_=0))

    return dashboard("sp-databases", "Bases de données (Postgres)",
                     "Disponibilité, connexions, activité, cache, verrous et taille des bases Postgres "
                     "(commande, keycloak), lues par les exporteurs postgres-exporter",
                     P, [var_datasource(), var_database()])


# -----------------------------------------------------------------------------
def main():
    dashboards = {"golden-signals.json": golden(), "sli-slo.json": sli_slo(), "databases.json": databases()}
    os.makedirs(OUT_DIR, exist_ok=True)
    for name, d in dashboards.items():
        out = os.path.join(OUT_DIR, name)
        with open(out, "w", encoding="utf-8", newline="\n") as f:
            f.write(json.dumps(d, indent=2, ensure_ascii=False) + "\n")
        print(f"écrit : {out}")


if __name__ == "__main__":
    main()
