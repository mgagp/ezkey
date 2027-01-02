# No `# syntax=` line on purpose: it would pull a frontend image by floating tag.
# External bases use tag@sha256 of the multi-arch index (not a single-platform
# manifest) so Dependabot can keep bumping the tag and the digest together.
# Stage 1: Build the React/Vite SPA
FROM node:24-alpine@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f AS builder

WORKDIR /app

# Non-interactive Docker builds: skip npm self-update and funding notices (noise only).
ENV NPM_CONFIG_UPDATE_NOTIFIER=false \
    NPM_CONFIG_FUND=false

# Copy dependency manifests first to leverage layer cache
COPY package*.json ./

# Install dependencies using BuildKit npm cache mount for fast subsequent builds
# Optional BuildKit secret build_ca: extra CAs for a TLS-intercepting egress, for this RUN only (#1569;
# docker/README.md § Building behind a TLS-intercepting egress). Inline: this context cannot reach
# docker/build-ca.sh.
RUN --mount=type=cache,target=/root/.npm \
    --mount=type=secret,id=build_ca \
    if [ -s /run/secrets/build_ca ]; then export NODE_EXTRA_CA_CERTS=/run/secrets/build_ca; fi && \
    npm ci

# OpenAPI spec is required for Orval codegen (canonical: specs/admin-api; committed copy here).
COPY openapi-spec.json ./
# Copy remaining source. src/generated/ is gitignored; Orval creates it at build time.
COPY . .

# BUILD_MODE: test (default) = demo mode on for QA/demos; production = optimized, no demo.
ARG BUILD_MODE=test
# Short git SHA for Public alpha chrome (pass from host: git rev-parse --short=7 HEAD).
ARG VITE_GIT_SHA=unknown
ENV VITE_GIT_SHA=$VITE_GIT_SHA
# "true" pairs with an Admin API that keeps the session in an HttpOnly cookie, over HTTPS only
# (docs/admin-ui-security.md). Empty (default) = Bearer session.
ARG VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE=
ENV VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE=$VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE
# Generate API client (Orval) then build. Must run before build — app imports from src/generated/admin-api.
RUN npm run generate:api && \
    if [ "$BUILD_MODE" = "production" ]; then npm run build; else npm run build:test; fi

# Stage 2: Serve the built SPA with Caddy (non-root, Apache 2.0 licensed)
FROM caddy:2-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0 AS runtime

# Copy built assets and Caddyfile
# Use numeric UID 1000 — avoids "no matching entries in passwd" on some Alpine Caddy variants
COPY --from=builder --chown=1000:1000 /app/dist /usr/share/caddy
COPY --chown=1000:1000 docker/Caddyfile /etc/caddy/Caddyfile

# Run as non-privileged user (numeric UID — no dependency on a named user in /etc/passwd)
USER 1000:1000

EXPOSE 8080
