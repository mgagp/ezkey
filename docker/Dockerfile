# ============================================
# Multi-stage Dockerfile for EZ Key Services
# ============================================
# External bases use tag@sha256 of the multi-arch index (not a single-platform
# manifest) so Dependabot can keep bumping the tag and the digest together.
# JAR_SOURCE picks where the four service images take their JARs (and config/) from: `build` (default,
# the Maven stage below) or `release-jars` (the JARs the Release workflow built, attested and published,
# placed by scripts/release/image-context.sh; #1853). Same runtime stages either way.
ARG JAR_SOURCE=build
# Stage 1: Build all modules with Maven
FROM maven:3.10.2-eclipse-temurin-25@sha256:25a72c8162e96dc6ed3a4e73abc5487bdf23860a57a0b5917f63ba6b8ff8eea2 AS build
WORKDIR /build
# HTTPS_PROXY-aware Maven wrapper (build stage only): docker/README.md § Building behind an HTTPS proxy
COPY docker/mvn-proxy.sh /usr/local/bin/mvn-proxy
# Downloading RUN steps call `build-ca`, bind-mounted with the optional BuildKit secret build_ca (extra
# CA certificates for a TLS-intercepting egress, #1569). Both exist only during that RUN, never in a
# layer: docker/README.md § Building behind a TLS-intercepting egress.

# Copy all POMs first (for dependency caching)
# Note: We copy ezkey-tests/pom.xml so Maven can resolve it, but we don't build it
COPY pom.xml ./pom.xml
COPY checkstyle-config/pom.xml ./checkstyle-config/pom.xml
COPY ezkey-core/pom.xml ./ezkey-core/pom.xml
COPY ezkey-core-security/pom.xml ./ezkey-core-security/pom.xml
COPY ezkey-migration/pom.xml ./ezkey-migration/pom.xml
COPY ezkey-admin-api/pom.xml ./ezkey-admin-api/pom.xml
COPY ezkey-auth-api/pom.xml ./ezkey-auth-api/pom.xml
COPY ezkey-integration-api/pom.xml ./ezkey-integration-api/pom.xml
COPY ezkey-crypto-api/pom.xml ./ezkey-crypto-api/pom.xml
COPY ezkey-sdk/java/pom.xml ./ezkey-sdk/java/pom.xml
COPY ezkey-demo-device/pom.xml ./ezkey-demo-device/pom.xml
# Demo-device OpenAPI generator reads ../specs/auth-api/openapi-spec.json (no git symlink — #833).
COPY specs/auth-api/openapi-spec.json ./specs/auth-api/openapi-spec.json
COPY ezkey-tests/pom.xml ./ezkey-tests/pom.xml
# Delivery connectors are reactor modules (#1278): Maven needs their POMs to read the reactor,
# even though this image does not build them (each connector has its own Dockerfile).
COPY ezkey-connectors/pom.xml ./ezkey-connectors/pom.xml
COPY ezkey-connectors/ezkey-connector-mock/pom.xml ./ezkey-connectors/ezkey-connector-mock/pom.xml
COPY ezkey-connectors/ezkey-connector-smtp/pom.xml ./ezkey-connectors/ezkey-connector-smtp/pom.xml

# Download all dependencies with shared Maven cache (shared across all parallel builds)
# BuildKit cache mount: id=maven-cache is a *cache ID* inside BuildKit, not the Docker named volume.
# Using BuildKit cache mount - cache persists between builds and is shared across parallel builds
# This step downloads dependencies and caches them for subsequent builds
# Using -pl to explicitly list modules (excludes ezkey-tests: functional suite run against the Docker stack, not part of the image)
RUN --mount=type=cache,target=/root/.m2,id=maven-cache,sharing=shared \
    --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    echo "📦 Downloading Maven dependencies (using BuildKit cache)..." && \
    build-ca mvn-proxy dependency:go-offline -Pno-checkstyle -B \
        -pl checkstyle-config,ezkey-core,ezkey-core-security,ezkey-migration,ezkey-admin-api,ezkey-auth-api,ezkey-integration-api,ezkey-crypto-api,ezkey-sdk/java,ezkey-demo-device \
        -am || true && \
    echo "✅ Dependencies cached in BuildKit cache"

# Copy all source code
COPY checkstyle-config/src ./checkstyle-config/src
COPY ezkey-core/src ./ezkey-core/src
COPY ezkey-core-security/src ./ezkey-core-security/src
COPY ezkey-migration/src ./ezkey-migration/src
COPY ezkey-admin-api/src ./ezkey-admin-api/src
COPY ezkey-admin-api/config ./ezkey-admin-api/config
COPY ezkey-auth-api/src ./ezkey-auth-api/src
COPY ezkey-auth-api/config ./ezkey-auth-api/config
COPY ezkey-integration-api/src ./ezkey-integration-api/src
COPY ezkey-integration-api/config ./ezkey-integration-api/config
COPY ezkey-crypto-api/src ./ezkey-crypto-api/src
COPY ezkey-crypto-api/config ./ezkey-crypto-api/config
COPY ezkey-sdk/java/src ./ezkey-sdk/java/src
COPY ezkey-demo-device/src ./ezkey-demo-device/src
# Committed root license inventory — packaged into META-INF/licenses/ for shipped JARs
# (maven-resources-plugin copy-resources; not regenerated during the image build).
COPY THIRD-PARTY.txt ./THIRD-PARTY.txt

# Build all modules in one go (this creates all JARs)
# Using BuildKit cache mount - cache persists between builds and is shared across parallel builds
# Dependencies from previous step are reused from cache, significantly speeding up builds
# Using -pl to explicitly list modules to build (excludes ezkey-tests: functional suite run against the Docker stack, not part of the image)
# -am (also-make) ensures dependencies are built, -amd (also-make-dependents) not needed here
RUN --mount=type=cache,target=/root/.m2,id=maven-cache,sharing=shared \
    --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    echo "🔨 Building all modules (using cached dependencies)..." && \
    build-ca mvn-proxy clean package -DskipTests -Pno-checkstyle -B \
        -pl checkstyle-config,ezkey-core,ezkey-core-security,ezkey-migration,ezkey-admin-api,ezkey-auth-api,ezkey-integration-api,ezkey-crypto-api,ezkey-sdk/java,ezkey-demo-device \
        -am && \
    echo "✅ Build completed successfully"

# ============================================
# Stage: reactor validation (scripts/build-docker.sh)
# Extends the compile tree from build, adds ezkey-tests sources for full reactor install/tests.
# Uses the same BuildKit cache mount id=maven-cache as the build stage (BuildKit cache, not a Docker volume).
# ============================================
FROM build AS build-validation
COPY ezkey-tests/src ./ezkey-tests/src
COPY ezkey-connectors/ezkey-connector-mock/src ./ezkey-connectors/ezkey-connector-mock/src
COPY ezkey-connectors/ezkey-connector-smtp/src ./ezkey-connectors/ezkey-connector-smtp/src
RUN --mount=type=cache,target=/root/.m2,id=maven-cache,sharing=shared \
    --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    echo "🔍 Validating reactor (Spotless check, Checkstyle, install, unit tests)..." && \
    build-ca mvn-proxy install -pl checkstyle-config -DskipTests -B && \
    build-ca mvn-proxy spotless:check -B && \
    build-ca mvn-proxy checkstyle:check -B && \
    build-ca mvn-proxy clean -B && \
    build-ca mvn-proxy install -DskipTests -B && \
    build-ca mvn-proxy test -pl '!ezkey-tests' -B && \
    echo "✅ Reactor validation completed successfully"

# ============================================
# Stage: release JARs (Release workflow only, #1853)
# The build context is the directory made by scripts/release/image-context.sh: jars/ (the attested
# release JARs) and <module>/config. Never built by a development build (no stage depends on it).
# ============================================
FROM scratch AS release-jars
COPY jars/ezkey-migration-*.jar /build/ezkey-migration/target/
COPY jars/ezkey-admin-api-*.jar /build/ezkey-admin-api/target/
COPY ezkey-admin-api/config /build/ezkey-admin-api/config
COPY jars/ezkey-auth-api-*.jar /build/ezkey-auth-api/target/
COPY ezkey-auth-api/config /build/ezkey-auth-api/config
COPY jars/ezkey-integration-api-*.jar /build/ezkey-integration-api/target/
COPY ezkey-integration-api/config /build/ezkey-integration-api/config

# The four service images read /build/<module>/... from this stage (docker has no --from=$VAR).
FROM ${JAR_SOURCE} AS jars

# ============================================
# Stage 2: Runtime image for migration service
# ============================================
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS migration
RUN addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring
ARG OCI_IMAGE_REVISION=unknown
LABEL org.opencontainers.image.revision=${OCI_IMAGE_REVISION}
USER spring:spring
WORKDIR /app
COPY --from=jars /build/ezkey-migration/target/*.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]

# ============================================
# Stage 3: Runtime image for admin-api service
# ============================================
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS admin-api
# Create non-root user and pre-create all required directories with correct ownership at build time
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca apk add --no-cache curl && \
    addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring && \
    mkdir -p /app /etc/ezkey/secrets /etc/ezkey/keysets /var/lib/ezkey/bootstrap && \
    chmod 700 /etc/ezkey/secrets && \
    chmod 755 /etc/ezkey/keysets /var/lib/ezkey/bootstrap && \
    chown -R spring:spring /app /etc/ezkey /var/lib/ezkey
ARG OCI_IMAGE_REVISION=unknown
LABEL org.opencontainers.image.revision=${OCI_IMAGE_REVISION}
# Short SHA on public instance-info (#1477): ezkey.build.revision; "unknown" is exposed as null.
ENV EZKEY_BUILD_REVISION=${OCI_IMAGE_REVISION}
WORKDIR /app
COPY --chown=spring:spring --from=jars /build/ezkey-admin-api/target/*.jar app.jar
COPY --chown=spring:spring --from=jars /build/ezkey-admin-api/config ./config
USER spring:spring
EXPOSE 9080
EXPOSE 9081
HEALTHCHECK --interval=30s --timeout=3s --start-period=40s --retries=3 \
  CMD curl -f http://127.0.0.1:9081/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]

# ============================================
# Stage 4: Runtime image for auth-api service
# ============================================
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS auth-api
# Create non-root user and pre-create all required directories with correct ownership at build time
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca apk add --no-cache curl && \
    addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring && \
    mkdir -p /app /etc/ezkey/secrets /etc/ezkey/keysets && \
    chmod 700 /etc/ezkey/secrets && \
    chmod 755 /etc/ezkey/keysets && \
    chown -R spring:spring /app /etc/ezkey
ARG OCI_IMAGE_REVISION=unknown
LABEL org.opencontainers.image.revision=${OCI_IMAGE_REVISION}
# Short SHA on public instance-info (#1477): ezkey.build.revision; "unknown" is exposed as null.
ENV EZKEY_BUILD_REVISION=${OCI_IMAGE_REVISION}
WORKDIR /app
COPY --chown=spring:spring --from=jars /build/ezkey-auth-api/target/*.jar app.jar
COPY --chown=spring:spring --from=jars /build/ezkey-auth-api/config ./config
USER spring:spring
EXPOSE 8080
EXPOSE 8085
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=5 \
    CMD curl -f http://127.0.0.1:8085/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]

# ============================================
# Stage 5: Runtime image for integration-api service
# ============================================
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS integration-api
# Create non-root user and pre-create all required directories with correct ownership at build time
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca apk add --no-cache curl && \
    addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring && \
    mkdir -p /app /etc/ezkey/secrets /etc/ezkey/keysets && \
    chmod 700 /etc/ezkey/secrets && \
    chmod 755 /etc/ezkey/keysets && \
    chown -R spring:spring /app /etc/ezkey
ARG OCI_IMAGE_REVISION=unknown
LABEL org.opencontainers.image.revision=${OCI_IMAGE_REVISION}
WORKDIR /app
COPY --chown=spring:spring --from=jars /build/ezkey-integration-api/target/*.jar app.jar
COPY --chown=spring:spring --from=jars /build/ezkey-integration-api/config ./config
USER spring:spring
EXPOSE 7080
EXPOSE 7081
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=5 \
    CMD curl -f http://127.0.0.1:7081/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]

# ============================================
# Stage 6: Runtime image for crypto-api service
# ============================================
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS crypto-api
# Create non-root user and pre-create all required directories with correct ownership at build time
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca apk add --no-cache curl && \
    addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring && \
    mkdir -p /app /etc/ezkey/secrets /etc/ezkey/keysets && \
    chmod 700 /etc/ezkey/secrets && \
    chmod 755 /etc/ezkey/keysets && \
    chown -R spring:spring /app /etc/ezkey
ARG OCI_IMAGE_REVISION=unknown
LABEL org.opencontainers.image.revision=${OCI_IMAGE_REVISION}
WORKDIR /app
COPY --chown=spring:spring --from=build /build/ezkey-crypto-api/target/*.jar app.jar
COPY --chown=spring:spring --from=build /build/ezkey-crypto-api/config ./config
USER spring:spring
EXPOSE 9090 9091
# Liveness only — encryption readiness is a separate actuator group (ADR-0016 Q1).
HEALTHCHECK --interval=30s --timeout=3s --start-period=40s --retries=3 \
  CMD curl -f http://localhost:9091/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]

# ============================================
# Stage 6: Runtime image for demo-device service
# ============================================
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS demo-device
# Create non-root user and pre-create data directory with correct ownership at build time
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca apk add --no-cache curl && \
    addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring && \
    mkdir -p /app /app/data/enrollments && \
    chown -R spring:spring /app
ARG OCI_IMAGE_REVISION=unknown
LABEL org.opencontainers.image.revision=${OCI_IMAGE_REVISION}
WORKDIR /app
COPY --chown=spring:spring --from=build /build/ezkey-demo-device/target/*.jar app.jar
USER spring:spring
EXPOSE 8083 8084
HEALTHCHECK --interval=30s --timeout=3s --start-period=40s --retries=3 \
  CMD curl -f http://localhost:8084/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]

