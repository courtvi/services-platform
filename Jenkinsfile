// =============================================================================
// Pipeline services-platform : orchestrateur, socle et contrôle nocturne (même organisation que gk-production)
//
// Build normal (à la main ou après un push) :
//   1. Services modifiés      script/select-images.sh compare chaque service au commit de sa version en
//                             service dans k3s (DEPLOY_ALL : tous). Les autres ne sont ni reconstruits ni redémarrés.
//   2. Analyses de sécurité   sur tout le dépôt (socle, scripts, manifestes, tous les Dockerfiles)
//   3. Pipelines des services un job dédié par service modifié, en parallèle, sur le même commit :
//                             services-platform-<image> (ci/jobs/<image>.Jenkinsfile → ci/service.groovy) :
//                             build + tests, analyses du service, image + scan Trivy + SBOM, SonarQube + quality
//                             gate (Java), push sur ghcr.io, déploiement de ce seul service.
//   4. Socle et configuration namespaces, secrets, mTLS, Keycloak, Postgres, collecteur OpenTelemetry et
//                             manifestes de tous les services, chacun avec son tag en service (aucun redémarrage
//                             sauf configuration modifiée) ; tableaux Grafana.
//   5. Test de fumée
// Chaque job dédié peut aussi être lancé seul (correctif d'un service).
//
// Contrôle de sécurité nocturne (vers 3 h, ou à la demande avec SECURITE_NUIT) : build et tests de tous les
// modules, Gitleaks sur tout l'historique git, Semgrep, Trivy (dépendances, configuration), Hadolint, SonarQube
// et Trivy sur les images qui tournent réellement dans k3s. Jamais de push ni de déploiement.
//
// Outils, tous en conteneurs sur l'agent « wsl-ubuntu » (label « wsl », Ubuntu WSL ; contrôleur sous Windows) :
//   maven:3.9-eclipse-temurin-21 (JaCoCo), node:22-alpine, Gitleaks, Semgrep, Trivy, Hadolint, SonarQube.
// « Bloquant » : build en échec avec STRICT (par défaut), sinon UNSTABLE ; dans les deux cas, ni push ni
// déploiement (ils exigent un build entièrement vert).
// L'orchestrateur n'occupe pas d'exécuteur pendant qu'il attend les jobs des services (agent par étape).
//
// Préparation (une seule fois)
//   - Agent « wsl-ubuntu » (label « wsl ») : déjà installé pour gk-production.
//   - Jobs dédiés : python3 ci/create-jobs.py (JENKINS_URL, JENKINS_USER, JENKINS_TOKEN) les crée à partir de
//     la configuration de ce job.
//   - Plugin SonarQube : serveur « SonarQube » déjà déclaré ; le token doit avoir le droit Browse sur les
//     six projets (token utilisateur plutôt que Global Analysis Token), pour lire le quality gate.
//   - Credentials :
//       ghcr              (Username with password) : login GitHub + token « classic » write:packages, read:packages
//       k3s-kubeconfig    (Secret file) : /etc/rancher/k3s/k3s.yaml de l'Ubuntu
//       mtls-p12-password (Secret text) : mot de passe des keystores mTLS, identique d'un build à l'autre
// =============================================================================
pipeline {
    agent none

    options {
        timestamps()
        disableConcurrentBuilds()      // un seul déploiement à la fois sur le cluster
        timeout(time: 120, unit: 'MINUTES')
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
        REGISTRY       = 'ghcr.io/courtvi'
        // Certificats mTLS et compte de connexion conservés sur l'agent, hors du workspace
        MTLS_OUT_DIR   = '~/.services-platform/mtls'   // ~ résolu sur l'agent par deploy-common.sh
        TARGET_HOST    = "${params.TARGET_HOST}"
        // Mêmes adresses que le déploiement depuis IntelliJ (script/.deploy.env) : sinon un build
        // Jenkins repasserait la plateforme en mode localhost et couperait lorrconnect.com
        PUBLIC_URL          = "${params.PUBLIC_URL}"
        KEYCLOAK_PUBLIC_URL = "${params.KEYCLOAK_PUBLIC_URL}"
    }

    stages {
        stage('Prérequis') {
            agent { label 'wsl' }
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
                    // Commit complet transmis aux pipelines des services : ils construisent exactement celui-ci
                    env.COMMIT = sh(returnStdout: true, script: 'git rev-parse HEAD').trim()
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

        stage('Services modifiés') {
            agent { label 'wsl' }
            // Seuls les services dont le code a changé depuis la version en service dans k3s passent par
            // leur pipeline dédié ; les autres gardent leur tag et leurs pods ne redémarrent pas
            // (script/select-images.sh). DEPLOY_ALL : tous.
            when {
                beforeAgent true
                environment name: 'NIGHTLY', value: 'false'
            }
            steps {
                withCredentials([file(credentialsId: 'k3s-kubeconfig', variable: 'KUBECONFIG')]) {
                    script {
                        def choix = sh(returnStdout: true,
                                script: "DEPLOY_ALL=${params.DEPLOY_ALL} bash script/select-images.sh").trim()
                        def valeurs = choix.readLines().collectEntries { l ->
                            def i = l.indexOf('='); [(l.substring(0, i)): l.substring(i + 1)] }
                        env.BUILD_IMAGES = valeurs['BUILD_IMAGES'] ?: ''
                        env.IMAGE_TAGS = valeurs['IMAGE_TAGS'] ?: ''
                        currentBuild.description = env.BUILD_IMAGES ? "Services : ${env.BUILD_IMAGES}" : 'Aucun service modifié'
                    }
                }
            }
        }

        stage('Build, tests et couverture') {
            agent { label 'wsl' }
            when {
                beforeAgent true
                environment name: 'NIGHTLY', value: 'true'
            }
            steps {
                sh 'docker run --rm $MOUNT -v $M2_CACHE:/root/.m2 $MAVEN_IMAGE $MVN clean verify'
            }
            post {
                always {
                    junit allowEmptyResults: true, testResults: '**/target/surefire-reports/*.xml'
                    // Maven tourne en root dans le conteneur : on rend le workspace à l'agent avant le checkout de l'étape suivante
                    sh 'docker run --rm -v "$WORKSPACE:/w" $MAVEN_IMAGE chown -R "$(id -u):$(id -g)" /w || true'
                }
            }
        }

        stage('Analyses de sécurité') {
            // Un seul agent pour les quatre analyses (enchaînées) : rapports dans le même workspace.
            // Déclaratif : une étape « parallel » ne peut pas porter d'agent, d'où « stages ».
            agent { label 'wsl' }
            stages {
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

        stage('Images en service (Trivy)') {
            agent { label 'wsl' }
            // Uniquement la nuit : les images en service ne sont pas reconstruites tant que personne ne
            // déploie, alors que de nouvelles CVE sont publiées chaque jour.
            when {
                beforeAgent true
                environment name: 'NIGHTLY', value: 'true'
            }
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
            agent { label 'wsl' }
            when {
                beforeAgent true
                allOf {
                    environment name: 'NIGHTLY', value: 'true'
                    expression { params.RUN_SONAR }
                }
            }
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
            agent { label 'wsl' }
            when {
                beforeAgent true
                allOf {
                    environment name: 'NIGHTLY', value: 'true'
                    expression { params.RUN_SONAR && params.QUALITY_GATE }
                }
            }
            steps {
                // Interrogation active de SonarQube, comme pour gk-production (pas de webhook) : pour chaque
                // service, lit le ceTaskId écrit par l'analyse, attend la fin du traitement et vérifie le verdict.
                withSonarQubeEnv('SonarQube') {
                    timeout(time: 10, unit: 'MINUTES') {
                        sh 'python3 ci/quality-gate.py'
                    }
                }
            }
        }

        stage('Bases de données') {
            // Avant les services : secrets applicatifs, Postgres et bases des services (script/deploy-bases.sh).
            // Un service qui passe sur une nouvelle base la trouve prête ; sans changement, rien ne redémarre.
            agent { label 'wsl' }
            when {
                allOf {
                    expression { params.DEPLOY }
                    environment name: 'NIGHTLY', value: 'false'
                    expression { env.BUILD_IMAGES?.trim() }
                }
            }
            steps {
                withCredentials([file(credentialsId: 'k3s-kubeconfig', variable: 'KUBECONFIG')]) {
                    sh 'bash script/deploy-bases.sh'
                }
            }
        }

        stage('Pipelines des services') {
            // Un job dédié par service modifié (ci/jobs/<image>.Jenkinsfile, créé par ci/create-jobs.py) :
            // build, tests, analyses, image, SonarQube, push et déploiement de ce seul service, sur le même
            // commit. Lancés en parallèle ; cette étape n'occupe pas d'exécuteur sur l'agent pendant l'attente.
            when {
                allOf {
                    environment name: 'NIGHTLY', value: 'false'
                    expression { env.BUILD_IMAGES?.trim() }
                }
            }
            steps {
                script {
                    def resultats = [:]
                    def lancements = [:]
                    for (String nom in env.BUILD_IMAGES.trim().split(/\s+/)) {
                        def image = nom   // copie locale : chaque branche parallèle garde son service
                        lancements[image] = {
                            def b = build job: "services-platform-${image}", propagate: false, wait: true, parameters: [
                                string(name: 'COMMIT', value: env.COMMIT),
                                booleanParam(name: 'RUN_SONAR', value: params.RUN_SONAR),
                                booleanParam(name: 'QUALITY_GATE', value: params.QUALITY_GATE),
                                booleanParam(name: 'STRICT', value: params.STRICT),
                                booleanParam(name: 'PUSH', value: params.PUSH),
                                booleanParam(name: 'DEPLOY', value: params.DEPLOY),
                                string(name: 'TARGET_HOST', value: params.TARGET_HOST),
                                string(name: 'PUBLIC_URL', value: params.PUBLIC_URL),
                                string(name: 'KEYCLOAK_PUBLIC_URL', value: params.KEYCLOAK_PUBLIC_URL)
                            ]
                            resultats[image] = b.result
                            echo "${image} : ${b.result} — ${b.absoluteUrl}"
                        }
                    }
                    parallel lancements
                    def echecs = []
                    def instables = []
                    def resume = []
                    for (String image in resultats.keySet()) {
                        def r = resultats[image]
                        resume << "${image} ${r}"
                        if (r == 'FAILURE' || r == 'ABORTED') { echecs << image }
                        if (r == 'UNSTABLE') { instables << image }
                    }
                    currentBuild.description = resume.join(', ')
                    if (echecs) { error "Pipeline(s) en échec : ${echecs.join(', ')}" }
                    if (instables) { unstable "Pipeline(s) instable(s) : ${instables.join(', ')}" }
                }
            }
        }

        stage('Socle et configuration') {
            // Namespaces, secrets, mTLS, Keycloak, Postgres, collecteur, manifestes de tous les services avec
            // le tag en service de chacun (IMAGE_TAGS) : rien ne redémarre sauf une configuration modifiée.
            agent { label 'wsl' }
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
                    sh 'bash script/deploy-registry.sh'
                }
            }
        }

        stage('Test de fumée') {
            agent { label 'wsl' }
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
            node('wsl') {
                archiveArtifacts artifacts: 'reports/**, **/target/site/jacoco/jacoco.xml', allowEmptyArchive: true, fingerprint: true
                // rend à l'utilisateur de l'agent les fichiers écrits par les conteneurs (root)
                sh 'docker run --rm -v "$WORKSPACE:/w" $MAVEN_IMAGE chown -R "$(id -u):$(id -g)" /w || true'
            }
        }
        success  { echo "Pipeline réussi ✅ — ${env.BUILD_IMAGES ? 'services redéployés : ' + env.BUILD_IMAGES + ' (' + env.IMAGE_TAG + ')' : 'aucun service modifié'}" }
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
