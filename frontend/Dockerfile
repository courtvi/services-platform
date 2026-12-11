FROM node:22-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm install
COPY . .
RUN npm run build -- --configuration=production

# nginx non privilégié : tourne sous l'UID 101 et écoute sur 8080 (un port < 1024 exige root)
FROM nginxinc/nginx-unprivileged:alpine
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
# Configuration d'exécution : PUBLIC_URL → assets/env.js au démarrage du conteneur.
# Seul ce fichier est modifiable par nginx ; le reste du site reste en lecture seule.
COPY --chmod=755 docker/40-env-js.sh /docker-entrypoint.d/40-env-js.sh
USER root
# apk upgrade : correctifs de sécurité Alpine publiés depuis la construction de l'image de base
RUN apk upgrade --no-cache \
 && touch /usr/share/nginx/html/assets/env.js && chown 101:101 /usr/share/nginx/html/assets/env.js
USER 101
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
