# The tag must match @playwright/test resolved in package-lock.json
# (checked by scripts/check-playwright-image.sh). Base is tag@sha256 of the multi-arch index:
# Docker pulls by digest and ignores the tag, so change both together:
# `scripts/sync-playwright-image.sh` does it from the lockfile. The check after `npm ci` fails the build
# when the image's browsers are not the ones this Playwright release expects.
FROM mcr.microsoft.com/playwright:v1.66.0-noble@sha256:34fd38488e4367bb217f88795119f8f07eb2822ee8684d7f24d3430945319bbe

WORKDIR /work

ENV NPM_CONFIG_UPDATE_NOTIFIER=false \
    NPM_CONFIG_FUND=false

COPY package.json package-lock.json ./
RUN npm ci
RUN node -e "require('fs').accessSync(require('@playwright/test').chromium.executablePath())"

COPY . .

CMD ["bash"]
