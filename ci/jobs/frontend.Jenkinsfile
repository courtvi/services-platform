// Pipeline dédié au service frontend (job Jenkins services-platform-frontend).
// Tout le pipeline est dans ci/service.groovy, commun aux sept services ; ce fichier choisit le service.
// Lancé par l'orchestrateur services-platform quand le service a changé, ou à la main.
node('wsl') {
    checkout scm
    load('ci/service.groovy').run('frontend')
}
