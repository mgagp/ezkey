# The tag must match @playwright/test resolved in package-lock.json
# (checked by scripts/check-playwright-image.sh). Base is tag@sha256 of the multi-arch index:
# Docker pulls by digest and ignores the tag, so change both together:
# `scripts/sync-playwright-image.sh` does it from the lockfile. The check after `npm ci` fails the build
# when the image's browsers are not the ones this Playwright release expects.
FROM mcr.microsoft.com/playwright:v1.65.2-noble@sha256:d25b33f3d4d72b7cdc149823ebe8ced8df5d9cd2ceb543cfc92e1bfac071d2e5

WORKDIR /work

ENV NPM_CONFIG_UPDATE_NOTIFIER=false \
    NPM_CONFIG_FUND=false

COPY package.json package-lock.json ./
RUN npm ci
RUN node -e "require('fs').accessSync(require('@playwright/test').chromium.executablePath())"

COPY . .

CMD ["bash"]
