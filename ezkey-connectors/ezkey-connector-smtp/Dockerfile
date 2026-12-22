# Delivery contract v1 over SMTP (#1206 step 5).
# Build context: the repository root (docker compose sets it), since the connector inherits the
# root POM: versions, plugins and the committed THIRD-PARTY.txt shipped under META-INF/licenses/ (#1278).
# Only the parent POMs, the shared Checkstyle rules and this module are copied; Maven builds the
# module alone with -f. Checkstyle does not run here (-Pno-checkstyle; build.sh and CI run it), but
# the plugin is managed with org.ezkey:checkstyle-config as a dependency and go-offline resolves
# managed plugins, so the parent POM and checkstyle-config are installed into this stage first.
# Those installs go to a stage-local repository. The BuildKit cache id=maven-cache is a
# read-only tail (maven.repo.local.tail). An empty tail is a normal local build (#1829).
# External bases use tag@sha256 of the multi-arch index so Dependabot can bump tag and digest.
FROM maven:3.10.2-eclipse-temurin-25@sha256:25a72c8162e96dc6ed3a4e73abc5487bdf23860a57a0b5917f63ba6b8ff8eea2 AS build
WORKDIR /build
COPY docker/mvn-proxy.sh /usr/local/bin/mvn-proxy
COPY .mvn .mvn
COPY pom.xml THIRD-PARTY.txt ./
COPY checkstyle-config/pom.xml checkstyle-config/pom.xml
COPY checkstyle-config/src checkstyle-config/src
COPY ezkey-connectors/pom.xml ezkey-connectors/pom.xml
COPY ezkey-connectors/ezkey-connector-smtp/pom.xml ezkey-connectors/ezkey-connector-smtp/pom.xml
# CACHEBUST is set by the offline CI proof so this RUN is executed, not taken from the layer cache.
ARG CACHEBUST=local
RUN --mount=type=cache,target=/seed-m2,id=maven-cache,sharing=shared,readonly \
    --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    echo "cachebust ${CACHEBUST}" && \
    if [ -d /seed-m2/repository ]; then tail=/seed-m2/repository; else mkdir -p /tmp/empty-m2; tail=/tmp/empty-m2; fi && \
    build-ca mvn-proxy -B -N -DskipTests install \
      -Dmaven.repo.local=/tmp/stage-m2 -Dmaven.repo.local.tail="${tail}" && \
    build-ca mvn-proxy -B -f checkstyle-config/pom.xml -DskipTests install \
      -Dmaven.repo.local=/tmp/stage-m2 -Dmaven.repo.local.tail="${tail}" && \
    build-ca mvn-proxy -B -Pno-checkstyle -f ezkey-connectors/ezkey-connector-smtp/pom.xml dependency:go-offline \
      -Dmaven.repo.local=/tmp/stage-m2 -Dmaven.repo.local.tail="${tail}"
COPY ezkey-connectors/ezkey-connector-smtp/src ezkey-connectors/ezkey-connector-smtp/src
RUN --mount=type=cache,target=/seed-m2,id=maven-cache,sharing=shared,readonly \
    --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    echo "cachebust ${CACHEBUST}" && \
    if [ -d /seed-m2/repository ]; then tail=/seed-m2/repository; else mkdir -p /tmp/empty-m2; tail=/tmp/empty-m2; fi && \
    build-ca mvn-proxy -B -Pno-checkstyle -DskipTests -f ezkey-connectors/ezkey-connector-smtp/pom.xml package \
      -Dmaven.repo.local=/tmp/stage-m2 -Dmaven.repo.local.tail="${tail}"

FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
RUN addgroup -S connector && adduser -S connector -G connector
USER connector
WORKDIR /app
COPY --from=build /build/ezkey-connectors/ezkey-connector-smtp/target/ezkey-connector-smtp-*.jar app.jar
EXPOSE 8091
ENTRYPOINT ["java", "-jar", "app.jar"]
