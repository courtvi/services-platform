// Pipeline dédié au service eureka-server (job Jenkins services-platform-eureka-server).
// Tout le pipeline est dans ci/service.groovy, commun aux sept services ; ce fichier choisit le service.
// Lancé par l'orchestrateur services-platform quand le service a changé, ou à la main.
node('wsl') {
    checkout scm
    load('ci/service.groovy').run('eureka-server')
}
