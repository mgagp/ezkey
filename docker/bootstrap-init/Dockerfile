# Bootstrap Init Container
# Performs automatic enrollment bind+verify and seeds demo-device for Docker demos
# Base is tag@sha256 of the multi-arch index so Dependabot can bump tag and digest.

FROM alpine:3.25@sha256:69447917796609cfd4bc55d0e4989e311549510ca3c5ee4eb768e25dce5f78bc

# Install curl and jq, create non-root user matching demo-device spring user (UID 100/GID 101)
# Pre-create shared volume directories with correct ownership at build time
RUN --mount=type=secret,id=build_ca --mount=type=bind,source=docker/build-ca.sh,target=/usr/local/bin/build-ca \
    build-ca apk add --no-cache curl jq && \
    addgroup -S -g 101 spring && adduser -S -u 100 -G spring spring && \
    mkdir -p /app /bootstrap /app/data/enrollments && \
    chmod 755 /app /bootstrap /app/data /app/data/enrollments && \
    chown -R spring:spring /app /bootstrap

WORKDIR /app

# Copy bootstrap init script
COPY --chown=spring:spring docker/bootstrap-init/bootstrap-init.sh /app/bootstrap-init.sh
RUN chmod +x /app/bootstrap-init.sh

USER spring:spring

ENTRYPOINT ["/app/bootstrap-init.sh"]

