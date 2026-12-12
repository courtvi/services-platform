// Pipeline dédié au service product-service (job Jenkins services-platform-product-service).
// Tout le pipeline est dans ci/service.groovy, commun aux sept services ; ce fichier choisit le service.
// Lancé par l'orchestrateur services-platform quand le service a changé, ou à la main.
node('wsl') {
    checkout scm
    load('ci/service.groovy').run('product-service')
}
