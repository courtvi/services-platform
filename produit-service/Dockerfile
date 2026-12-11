FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Agent OpenTelemetry de Grafana, téléchargé au build (le .jar n'est pas versionné) : le build échoue
# si son empreinte SHA-256 ne correspond pas. Il n'est actif que si JAVA_TOOL_OPTIONS contient
# -javaagent (manifestes k8s). Puis l'utilisateur non-root, avec un UID numérique fixe
# (Kubernetes peut ainsi vérifier runAsNonRoot).
ARG OTEL_AGENT_VERSION=2.31.1
ARG OTEL_AGENT_SHA256=f17c19ab7f1ffe70a19e97ed502db261ca94ebc5ace5fffcec7f8a890213a4cc
# apk upgrade : correctifs de sécurité Alpine publiés depuis la construction de l'image de base
RUN apk upgrade --no-cache \
 && mkdir -p /otel \
 && wget -q -O /otel/grafana-opentelemetry-java.jar \
      "https://github.com/grafana/grafana-opentelemetry-java/releases/download/v${OTEL_AGENT_VERSION}/grafana-opentelemetry-java.jar" \
 && echo "${OTEL_AGENT_SHA256}  /otel/grafana-opentelemetry-java.jar" > /tmp/otel.sha256 \
 && sha256sum -c /tmp/otel.sha256 \
 && rm /tmp/otel.sha256 \
 && chmod 755 /otel && chmod 644 /otel/grafana-opentelemetry-java.jar \
 && addgroup -S -g 10001 app && adduser -S -u 10001 -G app -H -s /sbin/nologin app

# le pom produit un jar "exec" (classifier) : c'est lui qui est exécutable
COPY target/produit-service-*-exec.jar app.jar

USER 10001:10001
EXPOSE 8071 8443 8081

# Sonde pour Docker (Kubernetes utilise ses propres sondes). Port de management du profil déployé
# dans k3s ; HEALTH_URL peut être redéfini au lancement du conteneur.
ENV HEALTH_URL=http://127.0.0.1:8081/manage/health/liveness
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
  CMD wget -q -O /dev/null "$HEALTH_URL" || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
