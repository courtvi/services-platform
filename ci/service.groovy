// =============================================================================
// Pipeline dédié à UN service de services-platform (chargé par ci/jobs/<image>.Jenkinsfile).
//   build + tests du module → analyses de sécurité du module → image + scan Trivy + SBOM
//   → SonarQube + quality gate (services Java) → push sur ghcr.io → déploiement de ce seul service
//
// Lancé par l'orchestrateur (job services-platform) quand le code du service a changé, ou à la main.
// Mêmes outils et mêmes règles que l'orchestrateur : tout tourne dans des conteneurs sur l'agent « wsl » ;
// « bloquant » = échec (STRICT) ou UNSTABLE, et dans les deux cas ni push ni déploiement.
// Le socle (secrets, mTLS, Keycloak, Postgres, observabilité) est déployé par services-platform.
// =============================================================================

/** Services de la plateforme : image du registry → module (dossier), type, manifestes k8s, projet Sonar. */
def catalogue() {
    return [
        'eureka-server'   : [module: 'eureka-server',    type: 'java', k8s: 'k8s/eureka-server'],
        'api-gateway'     : [module: 'api-gateway',      type: 'java', k8s: 'k8s/api-gateway'],
        'product-service' : [module: 'produit-service',  type: 'java', k8s: 'k8s/product-service'],
        'client-service'  : [module: 'client-service',   type: 'java', k8s: 'k8s/client-service'],
        'commande-service': [module: 'commande-service', type: 'java', k8s: 'k8s/commande-service'],
        'devis-service'   : [module: 'devis-service',    type: 'java', k8s: 'k8s/devis-service'],
        'frontend'        : [module: 'frontend',         type: 'node', k8s: 'k8s/front-end'],
    ]
}

// Paramètre de build avec sa valeur par défaut : au tout premier lancement, Jenkins ne connaît pas encore
// les paramètres déclarés par properties() et params.X vaut null.
def param(String nom, def defaut) {
    def v = params[nom]
    return (v == null || (v instanceof String && v.trim() == '' && !(defaut instanceof String))) ? defaut : v
}

// Analyse bloquante : échec du build (STRICT) ou build UNSTABLE ; l'étape apparaît en échec dans les deux cas.
def securityGate(String message, Closure body) {
    catchError(buildResult: param('STRICT', true) ? 'FAILURE' : 'UNSTABLE', stageResult: 'FAILURE', message: message) {
        body()
    }
}

def vert() { return currentBuild.currentResult == 'SUCCESS' }

def run(String image) {
    def svc = catalogue()[image]
    if (!svc) { error "Service inconnu : ${image}" }

    properties([
        disableConcurrentBuilds(),
        buildDiscarder(logRotator(numToKeepStr: '30')),
        parameters([
            string(name: 'COMMIT', defaultValue: '', description: 'Commit à construire (vide : dernier commit de la branche). Fourni par services-platform.'),
            booleanParam(name: 'RUN_SONAR', defaultValue: true, description: 'Analyse SonarQube (services Java)'),
            booleanParam(name: 'QUALITY_GATE', defaultValue: true, description: 'Bloquer si le quality gate SonarQube échoue'),
            booleanParam(name: 'STRICT', defaultValue: true, description: 'Échec du build si une analyse bloquante trouve un problème (sinon : UNSTABLE)'),
            booleanParam(name: 'PUSH', defaultValue: true, description: 'Pousser l\'image sur ghcr.io (si toutes les vérifications passent)'),
            booleanParam(name: 'DEPLOY', defaultValue: true, description: 'Déployer ce service sur le k3s (si toutes les vérifications passent)'),
            string(name: 'TARGET_HOST', defaultValue: 'localhost', description: 'Adresse qui expose les NodePorts'),
            string(name: 'PUBLIC_URL', defaultValue: 'https://lorrconnect.com', description: 'Adresse publique du site (vide = plateforme uniquement locale)'),
            string(name: 'KEYCLOAK_PUBLIC_URL', defaultValue: 'https://keycloak.lorrconnect.com', description: 'Adresse publique de Keycloak'),
        ])
    ])

    def outils = [
        "MAVEN_IMAGE=maven:3.9-eclipse-temurin-21",
        "NODE_IMAGE=node:22-alpine",
        "GITLEAKS_IMAGE=zricethezav/gitleaks:v8.18.4",
        "SEMGREP_IMAGE=semgrep/semgrep:latest",
        "HADOLINT_IMAGE=hadolint/hadolint:v2.12.0",
        "TRIVY_IMAGE=aquasec/trivy:0.58.1",
        "M2_CACHE=sp-ci-m2-cache",
        "NPM_CACHE=sp-ci-npm-cache",
        "TRIVY_CACHE=sp-ci-trivy-cache",
        "DOCKER_SOCK=-v /var/run/docker.sock:/var/run/docker.sock",
        "MVN=mvn --batch-mode --no-transfer-progress",
        "SONAR_MVN=org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar",
        "REGISTRY=ghcr.io/courtvi",
        "MTLS_OUT_DIR=${env.HOME}/.services-platform/mtls",
        "IMAGE=${image}",
        "MODULE=${svc.module}",
        "K8S_DIR=${svc.k8s}",
        "MOUNT=-v ${env.WORKSPACE}:/usr/src -w /usr/src",
        "TARGET_HOST=${param('TARGET_HOST', 'localhost')}",
        "PUBLIC_URL=${param('PUBLIC_URL', 'https://lorrconnect.com')}",
        "KEYCLOAK_PUBLIC_URL=${param('KEYCLOAK_PUBLIC_URL', 'https://keycloak.lorrconnect.com')}",
    ]

    timestamps {
        withEnv(outils) {
            try {
                stage('Prérequis') {
                    sh '''
                        # fichiers créés par les conteneurs (root) lors d'un build précédent interrompu
                        docker run --rm -v "$WORKSPACE:/w" $MAVEN_IMAGE chown -R "$(id -u):$(id -g)" /w
                        rm -rf reports && mkdir -p reports
                    '''
                    def commit = param('COMMIT', '')
                    if (commit) {
                        // Même commit que l'orchestrateur, même si la branche a avancé entre-temps
                        sh "git checkout --quiet --detach '${commit}'"
                    }
                    env.IMAGE_TAG = sh(returnStdout: true, script: 'git rev-parse --short HEAD').trim()
                    currentBuild.description = "${image} ${env.IMAGE_TAG}"
                    echo "Service ${image} (module ${svc.module}), commit ${env.IMAGE_TAG}"
                }

                stage('Build, tests et couverture') {
                    if (svc.type == 'java') {
                        try {
                            sh 'docker run --rm $MOUNT -v $M2_CACHE:/root/.m2 $MAVEN_IMAGE $MVN -f "$MODULE/pom.xml" clean verify'
                        } finally {
                            junit allowEmptyResults: true, testResults: "${svc.module}/target/surefire-reports/*.xml"
                        }
                    } else {
                        // Front : dépendances verrouillées (npm ci) et tests unitaires (Vitest) ; le build de
                        // production est fait par le Dockerfile, à l'étape image
                        sh '''
                            docker run --rm -v "$WORKSPACE/$MODULE:/app" -w /app -v $NPM_CACHE:/root/.npm $NODE_IMAGE \
                              sh -c "npm ci --no-audit --no-fund && npx ng test --watch=false"
                        '''
                    }
                }

                stage('Analyses de sécurité') {
                    parallel(
                        'Secrets (Gitleaks)': {
                            securityGate('Gitleaks : secret détecté dans le service') {
                                sh '''
                                    CONFIG=""; [ -f .gitleaks.toml ] && CONFIG="--config /usr/src/.gitleaks.toml"
                                    docker run --rm $MOUNT $GITLEAKS_IMAGE detect --no-git --source "/usr/src/$MODULE" $CONFIG \
                                      --redact --no-banner --report-format sarif --report-path /usr/src/reports/gitleaks.sarif --exit-code 1
                                '''
                            }
                        },
                        'SAST (Semgrep)': {
                            // Non bloquant : résultats archivés pour être triés
                            catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                                def regles = svc.type == 'java' ? '--config p/java' : '--config p/typescript'
                                sh """docker run --rm -v "\$WORKSPACE:/src" -w /src \$SEMGREP_IMAGE semgrep scan --metrics=off ${regles} \
                                        --config p/secrets --config p/dockerfile --config p/kubernetes --sarif --output reports/semgrep.sarif \
                                        --exclude '*/target/*' --exclude '*/src/test/*' --exclude '*/node_modules/*' "\$MODULE" "\$K8S_DIR" """
                            }
                        },
                        'Dépendances (Trivy)': {
                            sh 'docker run --rm $MOUNT -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE fs --quiet --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --skip-dirs "$MODULE/node_modules" --format sarif --output reports/trivy-deps.sarif "$MODULE"'
                            securityGate('Trivy : dépendance avec une vulnérabilité HIGH/CRITICAL corrigeable') {
                                sh 'docker run --rm $MOUNT -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE fs --quiet --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --skip-dirs "$MODULE/node_modules" --exit-code 1 "$MODULE"'
                            }
                        },
                        'Dockerfile et manifestes (Hadolint, Trivy config)': {
                            securityGate('Hadolint : erreur dans le Dockerfile') {
                                sh '''
                                    docker run --rm $MOUNT $HADOLINT_IMAGE hadolint --no-fail -f sarif "$MODULE/Dockerfile" > reports/hadolint.sarif
                                    docker run --rm $MOUNT $HADOLINT_IMAGE hadolint --failure-threshold error "$MODULE/Dockerfile"
                                '''
                            }
                            catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                                sh 'docker run --rm $MOUNT -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE config --quiet --skip-dirs "$MODULE/node_modules" --format sarif --output reports/trivy-config.sarif "$MODULE"'
                            }
                        }
                    )
                }

                stage('Image et scan Trivy') {
                    // Construction locale sans push : l'image ne part sur ghcr.io qu'une fois scannée
                    sh 'MODE=build ONLY_IMAGES="$IMAGE" bash script/build-push.sh'
                    sh '''
                        ref="$REGISTRY/$IMAGE:$IMAGE_TAG"
                        docker run --rm $MOUNT $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                          --format cyclonedx --output "reports/sbom-$IMAGE.cdx.json" "$ref"
                        docker run --rm $MOUNT $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet \
                          --severity HIGH,CRITICAL --ignore-unfixed --format sarif --output "reports/trivy-image.sarif" "$ref"
                    '''
                    securityGate('Trivy : vulnérabilité HIGH/CRITICAL corrigeable dans l\'image') {
                        sh 'docker run --rm $DOCKER_SOCK -v $TRIVY_CACHE:/root/.cache/ $TRIVY_IMAGE image --quiet --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 "$REGISTRY/$IMAGE:$IMAGE_TAG"'
                    }
                }

                if (svc.type == 'java' && param('RUN_SONAR', true)) {
                    stage('SonarQube') {
                        withSonarQubeEnv('SonarQube') {
                            sh '''
                                docker run --rm --network host $MOUNT -v $M2_CACHE:/root/.m2 \
                                  -e SONAR_HOST_URL -e SONAR_TOKEN="$SONAR_AUTH_TOKEN" $MAVEN_IMAGE \
                                  $MVN -f "$MODULE/pom.xml" "$SONAR_MVN" -Dsonar.projectKey="$MODULE" -Dsonar.projectName="$MODULE" \
                                  -Dsonar.projectVersion="$IMAGE_TAG"
                            '''
                        }
                    }
                    if (param('QUALITY_GATE', true)) {
                        stage('Quality gate') {
                            withSonarQubeEnv('SonarQube') {
                                timeout(time: 10, unit: 'MINUTES') {
                                    // Interrogation active de SonarQube (pas de webhook), comme dans l'orchestrateur
                                    sh 'python3 ci/quality-gate.py "$MODULE/target/sonar/report-task.txt"'
                                }
                            }
                        }
                    }
                }

                stage('Push → ghcr.io') {
                    if (param('PUSH', true) && vert()) {
                        withCredentials([usernamePassword(credentialsId: 'ghcr', usernameVariable: 'GHCR_USER', passwordVariable: 'GHCR_TOKEN')]) {
                            sh 'MODE=push ONLY_IMAGES="$IMAGE" bash script/build-push.sh'
                        }
                    } else {
                        echo vert() ? 'Push désactivé (PUSH)' : 'Build pas entièrement vert : aucun push'
                    }
                }

                stage('Déploiement du service') {
                    if (param('DEPLOY', true) && param('PUSH', true) && vert()) {
                        withCredentials([file(credentialsId: 'k3s-kubeconfig', variable: 'KUBECONFIG')]) {
                            sh 'bash script/deploy-service.sh "$IMAGE"'
                        }
                    } else {
                        echo vert() ? 'Déploiement désactivé (DEPLOY ou PUSH)' : 'Build pas entièrement vert : aucun déploiement'
                    }
                }
            } finally {
                archiveArtifacts artifacts: "reports/**, ${svc.module}/target/site/jacoco/jacoco.xml", allowEmptyArchive: true, fingerprint: true
                // rend à l'utilisateur de l'agent les fichiers écrits par les conteneurs (root)
                sh 'docker run --rm -v "$WORKSPACE:/w" $MAVEN_IMAGE chown -R "$(id -u):$(id -g)" /w || true'
                // image locale du build : elle est sur ghcr.io (ou rejetée), k3s ne l'utilise pas
                sh '[ -z "${IMAGE_TAG:-}" ] || docker image rm "$REGISTRY/$IMAGE:$IMAGE_TAG" "$REGISTRY/$IMAGE:latest" >/dev/null 2>&1 || true'
            }
        }
    }
}

return this
