# Delivery contract v1 over SMTP (#1206 step 5).
# Build context: the repository root (docker compose sets it), since the connector inherits the
# root POM: versions, plugins and the committed THIRD-PARTY.txt shipped under META-INF/licenses/ (#1278).
# Only the parent POMs, the shared Checkstyle rules and this module are copied; Maven builds the
# module alone with -f. Checkstyle does not run here (-Pno-checkstyle; build.sh and CI run it), but
# the plugin is managed with org.ezkey:checkstyle-config as a dependency and go-offline resolves
# managed plugins, so the parent POM and checkstyle-config are installed into this stage first.
# External bases use tag@sha256 of the multi-arch index so Dependabot can bump tag and digest.
FROM maven:3.10.0-eclipse-temurin-25@sha256:84bd96155bf37d1be2858433aee89320f487c2d21faf06406640e7dc2b82d686 AS build
WORKDIR /build
COPY docker/mvn-proxy.sh /usr/local/bin/mvn-proxy
COPY .mvn .mvn
COPY pom.xml THIRD-PARTY.txt ./
COPY checkstyle-config/pom.xml checkstyle-config/pom.xml
COPY checkstyle-config/src checkstyle-config/src
COPY ezkey-connectors/pom.xml ezkey-connectors/pom.xml
COPY ezkey-connectors/ezkey-connector-smtp/pom.xml ezkey-connectors/ezkey-connector-smtp/pom.xml
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca mvn-proxy -q -B -N install && \
    build-ca mvn-proxy -q -B -f checkstyle-config/pom.xml install && \
    build-ca mvn-proxy -q -B -Pno-checkstyle -f ezkey-connectors/ezkey-connector-smtp/pom.xml dependency:go-offline
COPY ezkey-connectors/ezkey-connector-smtp/src ezkey-connectors/ezkey-connector-smtp/src
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca mvn-proxy -q -B -Pno-checkstyle -DskipTests -f ezkey-connectors/ezkey-connector-smtp/pom.xml package

FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
RUN addgroup -S connector && adduser -S connector -G connector
USER connector
WORKDIR /app
COPY --from=build /build/ezkey-connectors/ezkey-connector-smtp/target/ezkey-connector-smtp-*.jar app.jar
EXPOSE 8091
ENTRYPOINT ["java", "-jar", "app.jar"]
