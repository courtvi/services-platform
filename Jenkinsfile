// =============================================================================
// Pipeline services-platform — même organisation que gk-production
//   build + tests + couverture → analyses de sécurité → images + scan → SonarQube (+ quality gate)
//   → push sur ghcr.io → déploiement sur k3s → test de fumée
//
// Exécuté sur l'agent Jenkins « wsl-ubuntu » (label « wsl ») qui tourne dans l'Ubuntu WSL : Docker et
// k3s de l'Ubuntu y sont utilisés directement (le contrôleur Jenkins reste sous Windows ; Docker Desktop
// n'est pas nécessaire). Tous les outils tournent dans des conteneurs :
//   Build, tests, couverture    maven:3.9-eclipse-temurin-21 (JaCoCo), cache Maven partagé entre builds
//   Secrets                     Gitleaks (bloquant)
//   SAST                        Semgrep (règles java, secrets, dockerfile, kubernetes) : non bloquant
//   Dépendances (SCA)           Trivy fs : pom.xml, package-lock.json, jars construits (bloquant)
//   Dockerfiles et manifestes   Hadolint (bloquant sur les erreurs) + Trivy config (non bloquant)
//   Images                      Trivy (bloquant : HIGH/CRITICAL corrigeables) + SBOM CycloneDX par image
//   Images à déployer           seulement celles dont le code a changé depuis la version en service dans k3s
//                               (script/select-images.sh) ; les autres gardent leur tag, sans redémarrage.
//                               DEPLOY_ALL : tout reconstruire et redéployer.
//   Qualité                     SonarQube (un projet par service) + quality gate (bloquant)
// « Bloquant » : build en échec avec STRICT (par défaut), sinon UNSTABLE ; dans les deux cas, ni push ni
// déploiement (ils exigent un build entièrement vert).
//
// Contrôle de sécurité nocturne (vers 3 h, ou à la demande avec SECURITE_NUIT) : mêmes analyses (Gitleaks
// sur tout l'historique git) + Trivy sur les images qui tournent réellement dans k3s. Jamais de push ni de
// déploiement : une CVE publiée dans la journée fait échouer le build de la nuit, même sans changement de code.
//
// Préparation (une seule fois)
//   - Agent « wsl-ubuntu » (label « wsl ») : déjà installé pour gk-production (deploy/jenkins-agent.sh de ce projet).
//   - Plugin SonarQube : serveur « SonarQube » déjà déclaré ; le token doit avoir le droit Browse sur les
//     six projets (token utilisateur plutôt que Global Analysis Token), pour lire le quality gate.
//   - Credentials :
//       ghcr              (Username with password) : login GitHub + token « classic » write:packages, read:packages
//       k3s-kubeconfig    (Secret file) : /etc/rancher/k3s/k3s.yaml de l'Ubuntu
//       mtls-p12-password (Secret text) : mot de passe des keystores mTLS, identique d'un build à l'autre
// =============================================================================
pipeline {
    agent { label 'wsl' }

    options {
        timestamps()
        disableConcurrentBuilds()      // un seul déploiement à la fois sur le cluster
        timeout(time: 90, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '15'))
    }

    // Contrôle nocturne : minute choisie par Jenkins entre 3 h et 4 h (après celui de gk-production).
    // Pris en compte après un premier build lancé avec ce Jenkinsfile.
    triggers {
        cron('H 3 * * *')
    }

    parameters {
        booleanParam(name: 'SECURITE_NUIT', defaultValue: false, description: 'Lancer le contrôle de sécurité nocturne maintenant (analyses + images en service dans k3s, sans push ni déploiement)')
        booleanParam(name: 'RUN_SONAR',     defaultValue: true, description: 'Analyse SonarQube des modules Java')
        booleanParam(name: 'QUALITY_GATE',  defaultValue: true, description: 'Bloquer si le quality gate SonarQube d\'un service échoue')
        booleanParam(name: 'STRICT',        defaultValue: true, description: 'Échec du build si une analyse de sécurité bloquante trouve un problème (sinon : UNSTABLE)')
        booleanParam(name: 'PUSH',          defaultValue: true, description: 'Pousser les images sur ghcr.io (si toutes les vérifications passent)')
        booleanParam(name: 'DEPLOY',        defaultValue: true, description: 'Déployer sur le k3s (si toutes les vérifications passent ; nécessite PUSH ou un tag déjà poussé)')
        booleanParam(name: 'DEPLOY_ALL',    defaultValue: false, description: 'Reconstruire et redéployer toutes les images (par défaut : seulement celles dont le code a changé depuis la version en service)')
        string(name: 'TARGET_HOST', defaultValue: 'localhost', description: 'Adresse qui expose les NodePorts (test de fumée, Keycloak) ; localhost depuis l\'agent WSL')
        string(name: 'PUBLIC_URL', defaultValue: 'https://lorrconnect.com', description: 'Adresse publique du site (tunnel Cloudflare). Vide = plateforme uniquement locale')
        string(name: 'KEYCLOAK_PUBLIC_URL', defaultValue: 'https://keycloak.lorrconnect.com', description: 'Adresse publique de Keycloak (vide = même adresse que PUBLIC_URL)')
    }

    environment {
        // Images des outils : changer une version ici suffit (mêmes versions que gk-production)
        MAVEN_IMAGE    = 'maven:3.9-eclipse-temurin-21'
        GITLEAKS_IMAGE = 'zricethezav/gitleaks:v8.18.4'
        SEMGREP_IMAGE  = 'semgrep/semgrep:latest'
        HADOLINT_IMAGE = 'hadolint/hadolint:v2.12.0'
        TRIVY_IMAGE    = 'aquasec/trivy:0.58.1'
        // Caches Docker partagés entre les builds (dépendances Maven, base de vulnérabilités Trivy)
        M2_CACHE       = 'sp-ci-m2-cache'
        TRIVY_CACHE    = 'sp-ci-trivy-cache'
        DOCKER_SOCK    = '-v /var/run/docker.sock:/var/run/docker.sock'
        MVN            = 'mvn --batch-mode --no-transfer-progress'
        // Coordonnées complètes : le préfixe « sonar: » n'est pas résolu par Maven sans pluginGroups
        SONAR_MVN      = 'org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar'
        MODULES        = 'eureka-server api-gateway produit-service client-service commande-service devis-service'
        // Images de la plateforme (nom de l'image dans le registry)
        IMAGES         = 'eureka-server api-gateway product-service client-service commande-service devis-service frontend'
        REGISTRY       = 'ghcr.io/courtvi'
        // Certificats mTLS et compte de connexion conservés sur l'agent, hors du workspace
        MTLS_OUT_DIR   = "${env.HOME}/.services-platform/mtls"
        TARGET_HOST    = "${params.TARGET_HOST}"
        // Mêmes adresses que le déploiement depuis IntelliJ (script/.deploy.env) : sinon un build
        // Jenkins repasserait la plateforme en mode localhost et couperait lorrconnect.com
        PUBLIC_URL          = "${params.PUBLIC_URL}"
        KEYCLOAK_PUBLIC_URL = "${params.KEYCLOAK_PUBLIC_URL}"
    }

    stages {
        stage('Prérequis') {
            steps {
                sh '''
                    docker version --format 'Docker {{.Server.Version}} ({{.Server.Os}})'
                    kubectl version --client | head -1
                    python3 --version
                    # fichiers créés par les conteneurs (root) lors d'un build précédent interrompu
                    docker run --rm -v "$WORKSPACE:/w" $MAVEN_IMAGE chown -R "$(id -u):$(id -g)" /w
                    rm -rf reports && mkdir -p reports
                '''
                script {
                    // Workspace monté dans chaque conteneur sous /usr/src
                    env.MOUNT = "-v ${env.WORKSPACE}:/usr/src -w /usr/src"
                    // Tag des images = commit court : chaque build déploie exactement ce qui a été testé
                    env.IMAGE_TAG = sh(returnStdout: true, script: 'git rev-parse --short HEAD').trim()
                    def parCron = !currentBuild.getBuildCauses('hudson.triggers.TimerTrigger$TimerTriggerCause').isEmpty()
                    env.NIGHTLY = (parCron || params.SECURITE_NUIT) ? 'true' : 'false'
                    echo "Commit ${env.IMAGE_TAG}"
                    if (env.NIGHTLY == 'true') {
                        currentBuild.description = 'Contrôle de sécurité nocturne'
                        echo 'Contrôle de sécurité nocturne : ni push ni déploiement'
                    }
                }
            }
        }

        stage('Images à déployer') {
            // Seules les images dont le code a changé depuis la version en service dans k3s sont
            // reconstruites, scannées, poussées et redéployées ; les autres gardent leur tag et leurs
            // pods ne redémarrent pas (script/select-images.sh). DEPLOY_ALL : toutes.
            when { environment name: 'NIGHTLY', value: 'false' }
            steps {
                withCredentials([file(credentialsId: 'k3s-kubeconfig', variable: 'KUBECONFIG')]) {
                    script {
                        def choix = sh(returnStdout: true,
                                script: "DEPLOY_ALL=${params.DEPLOY_ALL} bash script/select-images.sh").trim()
                        def valeurs = choix.readLines().collectEntries { l ->
                            def i = l.indexOf('='); [(l.substring(0, i)): l.substring(i + 1)] }
                        env.BUILD_IMAGES = valeurs['BUILD_IMAGES'] ?: ''
                        env.IMAGE_TAGS = valeurs['IMAGE_TAGS'] ?: ''
                        currentBuild.description = env.BUILD_IMAGES ? "Images : ${env.BUILD_IMAGES}" : 'Aucune image à redéployer'
                    }
                }
            }
        }

        stage('Build, tests et couverture') {
            steps {
                sh 'docker run --rm $MOUNT -v $M2_CACHE:/root/.m2 $MAVEN_IMAGE $MVN clean verify'
            }
            post {
                always {
                    junit allowEmptyResults: true, testResults: '**/target/surefire-reports/*.xml'
                }
            }
        }

        stage('Analyses de sécurité') {
            parallel {
                stage('Secrets (Gitleaks)') {
                    steps {
                        securityGate('Gitleaks : secret détecté dans le code') {
                            // La nuit : tout l'historique git (un secret supprimé du code reste dans les anciens commits).
                            // safe.directory : le workspace appartient à l'utilisateur de l'agent, pas à root.
                            sh '''
                                if [ "$NIGHTLY" = true ]; then SCOPE=""; else SCOPE="--no-git"; fi
                                CONFIG=""; [ -f .gitleaks.toml ] && CONFIG="--config /usr/src/.gitleaks.toml"
                                docker run --rm $MOUNT \
                                  -e GIT_CONFIG_COUNT=1 -e GIT_CONFIG_KEY_0=safe.directory -e GIT_CONFIG_VALUE_0='*' \
                                  $GITLEAKS_IMAGE detect $SCOPE --source /usr/src $CONFIG --redact --no-banner \
                                  --report-format sarif --report-path /usr/src/reports/gitleaks.sarif --exit-code 1
                            '''
                        }
                    }
                }
                stage('SAST (Semgrep)') {
                    steps {
                        // Non bloquant : résultats archivés (reports/semgrep.sarif) pour être triés
                        catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                            // l'image Semgrep exige le code dans /src
                            sh 'docker run --rm -v "$WORKSPACE:/src" -w /src $SEMGREP_IMAGE semgrep scan --metrics=off --config p/java --config p/secrets --config p/dockerfile --config p/kubernetes --sarif --output reports/semgrep.sarif --exclude "*/target/*" --exclude "*/src/test/*"'
                        }
                    }
                }
                stage('Dépendances (Trivy)') {
                    steps {
                        // pom.xml (dépendances Maven), package-lock.json du front et jars construits
                        sh 'docker run --rm $MOUNT -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE fs --quiet --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --skip-dirs frontend/node_modules --format sarif --output reports/trivy-deps.sarif .'
                        securityGate('Trivy : dépendance avec une vulnérabilité HIGH/CRITICAL corrigeable') {
                            sh 'docker run --rm $MOUNT -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE fs --quiet --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --skip-dirs frontend/node_modules --exit-code 1 .'
                        }
                    }
                }
                stage('Dockerfiles et manifestes (Hadolint, Trivy config)') {
                    steps {
                        securityGate('Hadolint : erreur dans un Dockerfile') {
                            sh '''
                                DOCKERFILES=$(ls */Dockerfile)
                                docker run --rm $MOUNT $HADOLINT_IMAGE hadolint --no-fail -f sarif $DOCKERFILES > reports/hadolint.sarif
                                docker run --rm $MOUNT $HADOLINT_IMAGE hadolint --failure-threshold error $DOCKERFILES
                            '''
                        }
                        // Dockerfiles et manifestes k8s (securityContext, images, ports…) : non bloquant
                        catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                            sh 'docker run --rm $MOUNT -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE config --quiet --skip-dirs frontend/node_modules --format sarif --output reports/trivy-config.sarif .'
                        }
                    }
                }
            }
        }

        stage('Images et scan Trivy') {
            when {
                allOf {
                    environment name: 'NIGHTLY', value: 'false'
                    expression { env.BUILD_IMAGES?.trim() }
                }
            }
            steps {
                // Construction locale sans push : les images ne partent sur ghcr.io qu'une fois scannées.
                // Uniquement les images modifiées (BUILD_IMAGES, étape « Images à déployer »).
                sh 'MODE=build ONLY_IMAGES="$BUILD_IMAGES" bash script/build-push.sh'
                sh '''
                    for name in $BUILD_IMAGES; do
                      ref="$REGISTRY/$name:$IMAGE_TAG"
                      # SBOM CycloneDX : inventaire complet des composants de l'image, archivé avec le build
                      docker run --rm $MOUNT $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                        --format cyclonedx --output "reports/sbom-$name.cdx.json" "$ref"
                      docker run --rm $MOUNT $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                        --severity HIGH,CRITICAL --ignore-unfixed --format sarif --output "reports/trivy-image-$name.sarif" "$ref"
                    done
                '''
                securityGate('Trivy : vulnérabilité HIGH/CRITICAL corrigeable dans une image') {
                    sh '''
                        status=0
                        for name in $BUILD_IMAGES; do
                          echo "== $name"
                          docker run --rm $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                            --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 "$REGISTRY/$name:$IMAGE_TAG" || status=1
                        done
                        exit $status
                    '''
                }
            }
        }

        stage('Images en service (Trivy)') {
            // Uniquement la nuit : les images en service ne sont pas reconstruites tant que personne ne
            // déploie, alors que de nouvelles CVE sont publiées chaque jour.
            when { environment name: 'NIGHTLY', value: 'true' }
            steps {
                withCredentials([
                    usernamePassword(credentialsId: 'ghcr', usernameVariable: 'GHCR_USER', passwordVariable: 'GHCR_TOKEN'),
                    file(credentialsId: 'k3s-kubeconfig', variable: 'KUBECONFIG')
                ]) {
                    sh '''
                        printf '%s' "$GHCR_TOKEN" | docker login ghcr.io -u "$GHCR_USER" --password-stdin >/dev/null
                        # images réellement utilisées par les pods (conteneurs et initContainers)
                        kubectl get pods -A -o jsonpath='{range .items[*]}{range .spec.containers[*]}{.image}{"\\n"}{end}{range .spec.initContainers[*]}{.image}{"\\n"}{end}{end}' \
                          | grep -v '^$' | sort -u > reports/images-en-service.txt
                        cat reports/images-en-service.txt
                        for img in $(cat reports/images-en-service.txt); do
                          safe=$(echo "$img" | tr '/:@' '___')
                          docker pull -q "$img" >/dev/null || { echo "Image $img introuvable" ; continue; }
                          docker run --rm $MOUNT $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                            --severity HIGH,CRITICAL --ignore-unfixed --format sarif --output "reports/prod-$safe.sarif" "$img"
                          docker run --rm $MOUNT $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                            --severity HIGH,CRITICAL --ignore-unfixed --format table --output "reports/prod-$safe.txt" "$img"
                        done
                    '''
                }
                // Nos images (ghcr.io/courtvi) : bloquant (corrigé en redéployant, l'image de base est re-téléchargée)
                securityGate('Trivy : vulnérabilité HIGH/CRITICAL corrigeable dans une image en service') {
                    sh '''
                        status=0
                        for img in $(grep "^$REGISTRY/" reports/images-en-service.txt); do
                          echo "== $img"
                          docker run --rm $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                            --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 "$img" || status=1
                        done
                        exit $status
                    '''
                }
                // Images tierces (Keycloak, Postgres, collecteur OpenTelemetry…) : CRITICAL seulement, avertissement
                catchError(buildResult: 'UNSTABLE', stageResult: 'UNSTABLE', message: 'Trivy : vulnérabilité CRITICAL dans une image tierce') {
                    sh '''
                        status=0
                        for img in $(grep -v "^$REGISTRY/" reports/images-en-service.txt); do
                          echo "== $img"
                          docker run --rm $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                            --severity CRITICAL --ignore-unfixed --exit-code 1 "$img" || status=1
                        done
                        exit $status
                    '''
                }
            }
        }

        stage('SonarQube') {
            when { expression { params.RUN_SONAR } }
            steps {
                withSonarQubeEnv('SonarQube') {
                    // Un projet Sonar par service ; couverture lue dans target/site/jacoco/jacoco.xml.
                    // --network host : « localhost » dans le conteneur = l'Ubuntu, où tourne SonarQube.
                    // Le token passe par l'environnement (SONAR_TOKEN), jamais sur la ligne de commande.
                    sh '''
                        for m in $MODULES; do
                          docker run --rm --network host $MOUNT -v $M2_CACHE:/root/.m2 \
                            -e SONAR_HOST_URL -e SONAR_TOKEN="$SONAR_AUTH_TOKEN" $MAVEN_IMAGE \
                            $MVN -f "$m/pom.xml" "$SONAR_MVN" -Dsonar.projectKey="$m" -Dsonar.projectName="$m" \
                            -Dsonar.projectVersion="$IMAGE_TAG"
                        done
                    '''
                }
            }
        }

        stage('Quality gate') {
            when { expression { params.RUN_SONAR && params.QUALITY_GATE } }
            steps {
                // Interrogation active de SonarQube, comme pour gk-production (pas de webhook) : pour chaque
                // service, lit le ceTaskId écrit par l'analyse, attend la fin du traitement et vérifie le verdict.
                withSonarQubeEnv('SonarQube') {
                    timeout(time: 10, unit: 'MINUTES') {
                        sh '''
                            python3 - <<'EOF'
import base64, glob, json, os, time, urllib.error, urllib.request
host = os.environ['SONAR_HOST_URL'].rstrip('/')
auth = 'Basic ' + base64.b64encode((os.environ['SONAR_AUTH_TOKEN'] + ':').encode()).decode()

def get(path):
    req = urllib.request.Request(host + path, headers={'Authorization': auth})
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.load(r)

reports = sorted(glob.glob('*/target/sonar/report-task.txt'))
if not reports:
    raise SystemExit('Aucune analyse SonarQube trouvée (*/target/sonar/report-task.txt)')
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
EOF
                        '''
                    }
                }
            }
        }

        stage('Push → ghcr.io') {
            // Uniquement si tout est vert : une image qui n'a pas passé les analyses n'est jamais publiée
            when {
                allOf {
                    expression { params.PUSH }
                    environment name: 'NIGHTLY', value: 'false'
                    expression { env.BUILD_IMAGES?.trim() }
                    expression { currentBuild.currentResult == 'SUCCESS' }
                }
            }
            steps {
                withCredentials([usernamePassword(credentialsId: 'ghcr', usernameVariable: 'GHCR_USER', passwordVariable: 'GHCR_TOKEN')]) {
                    sh 'MODE=push ONLY_IMAGES="$BUILD_IMAGES" bash script/build-push.sh'
                }
            }
        }

        stage('Déploiement k3s') {
            when {
                allOf {
                    expression { params.DEPLOY }
                    environment name: 'NIGHTLY', value: 'false'
                    expression { currentBuild.currentResult == 'SUCCESS' }
                }
            }
            steps {
                withCredentials([
                    usernamePassword(credentialsId: 'ghcr', usernameVariable: 'GHCR_USER', passwordVariable: 'GHCR_TOKEN'),
                    file(credentialsId: 'k3s-kubeconfig', variable: 'KUBECONFIG'),
                    string(credentialsId: 'mtls-p12-password', variable: 'P12_PASSWORD')
                ]) {
                    // IMAGE_TAGS : les images inchangées gardent leur tag en service (pas de redémarrage)
                    sh 'bash script/deploy-registry.sh'
                }
            }
        }

        stage('Test de fumée') {
            when {
                allOf {
                    expression { params.DEPLOY }
                    environment name: 'NIGHTLY', value: 'false'
                    expression { currentBuild.currentResult == 'SUCCESS' }
                }
            }
            steps {
                sh 'bash script/smoke-test.sh'
            }
        }
    }

    post {
        always {
            archiveArtifacts artifacts: 'reports/**, **/target/site/jacoco/jacoco.xml', allowEmptyArchive: true, fingerprint: true
            // rend à l'utilisateur de l'agent les fichiers écrits par les conteneurs (root)
            sh 'docker run --rm -v "$WORKSPACE:/w" $MAVEN_IMAGE chown -R "$(id -u):$(id -g)" /w || true'
            // images locales du build : elles sont sur ghcr.io (ou rejetées), k3s ne les utilise pas
            sh '''
                [ -n "${IMAGE_TAG:-}" ] || exit 0
                for name in $IMAGES; do
                  docker image rm "$REGISTRY/$name:$IMAGE_TAG" "$REGISTRY/$name:latest" >/dev/null 2>&1 || true
                done
            '''
        }
        success  { echo "Pipeline réussi ✅ — ${env.BUILD_IMAGES ? 'images reconstruites : ' + env.BUILD_IMAGES + ' (' + env.IMAGE_TAG + ')' : 'aucune image reconstruite'}" }
        unstable { echo 'Pipeline instable ⚠️ — voir les rapports de sécurité (Artifacts) et SonarQube' }
        failure  { echo 'Pipeline en échec ❌' }
    }
}

// Analyse bloquante : échec du build (STRICT) ou build UNSTABLE ; l'étape apparaît en échec dans les deux cas.
def securityGate(String message, Closure body) {
    catchError(buildResult: params.STRICT ? 'FAILURE' : 'UNSTABLE', stageResult: 'FAILURE', message: message) {
        body()
    }
}
