import type { Plugin } from 'vite';

/** Cloudflare Pages custom headers file, emitted at the root of `dist/`. */
export const PAGES_HEADERS_FILE = '_headers';

/**
 * Origin the Admin UI may call, from `VITE_API_BASE_URL`. A Pages build only accepts HTTPS
 * (the public host is HTTPS-only); other builds may point at a local HTTP API.
 */
export function apiOriginFor(apiBaseUrl: string, requireHttps: boolean): string {
  let url: URL;
  try {
    url = new URL(apiBaseUrl);
  } catch {
    throw new Error(`VITE_API_BASE_URL is not an absolute URL: ${apiBaseUrl}`);
  }
  if (url.protocol !== 'https:' && (requireHttps || url.protocol !== 'http:')) {
    throw new Error(
      `VITE_API_BASE_URL must use ${requireHttps ? 'https' : 'http or https'}: ${apiBaseUrl}`,
    );
  }
  return url.origin;
}

/** `_headers` body; `connect-src` allows the API origin next to `'self'` when there is one. */
export function renderPagesHeaders(apiOrigin: string | null): string {
  const connectSrc = apiOrigin ? `'self' ${apiOrigin}` : "'self'";
  const csp = [
    "default-src 'self'",
    "script-src 'self'",
    "style-src 'self'",
    "img-src 'self' data: blob:",
    "font-src 'self' data:",
    `connect-src ${connectSrc}`,
    "frame-ancestors 'none'",
    "base-uri 'self'",
    "form-action 'self'",
  ].join('; ');
  return [
    '/*',
    `  Content-Security-Policy: ${csp}`,
    '  X-Content-Type-Options: nosniff',
    '  X-Frame-Options: DENY',
    '  Referrer-Policy: strict-origin-when-cross-origin',
    '  Permissions-Policy: geolocation=(), microphone=(), camera=(), payment=(), usb=()',
    '',
  ].join('\n');
}

export interface PagesHeadersOptions {
  /** `VITE_API_BASE_URL` as Vite resolved it for the build mode. */
  apiBaseUrl: string | undefined;
  /** True for the Cloudflare Pages build (`--mode cloudflare`): the URL is then mandatory. */
  pagesTarget: boolean;
}

/**
 * Emits `dist/_headers` so the CSP `connect-src` always matches the API the bundle calls.
 * A Pages build without an HTTPS `VITE_API_BASE_URL` fails instead of shipping a CSP that blocks
 * (or widens) API calls.
 */
export function pagesHeadersPlugin(options: PagesHeadersOptions): Plugin {
  let body = '';
  return {
    name: 'ezkey-pages-headers',
    apply: 'build',
    buildStart() {
      const apiBaseUrl = options.apiBaseUrl?.trim() ?? '';
      if (!apiBaseUrl) {
        if (options.pagesTarget) {
          this.error(
            'VITE_API_BASE_URL is required for the Cloudflare Pages build (--mode cloudflare): ' +
              'it sets connect-src in dist/_headers.',
          );
        }
        body = renderPagesHeaders(null);
        return;
      }
      try {
        body = renderPagesHeaders(apiOriginFor(apiBaseUrl, options.pagesTarget));
      } catch (e) {
        this.error((e as Error).message);
      }
    },
    generateBundle() {
      this.emitFile({ type: 'asset', fileName: PAGES_HEADERS_FILE, source: body });
    },
  };
}
