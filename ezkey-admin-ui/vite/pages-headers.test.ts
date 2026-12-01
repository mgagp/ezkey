import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

import { build } from 'vite';
import { afterEach, describe, expect, it } from 'vitest';

import { apiOriginFor, pagesHeadersPlugin, renderPagesHeaders } from './pages-headers';

const dirs: string[] = [];

afterEach(() => {
  for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true });
});

/** Runs a real Vite build of a one-page app with the plugin and returns `dist/_headers`. */
async function buildHeaders(apiBaseUrl: string | undefined, pagesTarget: boolean): Promise<string> {
  const root = mkdtempSync(path.join(tmpdir(), 'pages-headers-'));
  dirs.push(root);
  writeFileSync(path.join(root, 'index.html'), '<!doctype html><title>t</title>');
  await build({
    root,
    configFile: false,
    logLevel: 'silent',
    plugins: [pagesHeadersPlugin({ apiBaseUrl, pagesTarget })],
    build: { outDir: path.join(root, 'dist') },
  });
  return readFileSync(path.join(root, 'dist', '_headers'), 'utf8');
}

describe('apiOriginFor', () => {
  it('keeps only the origin of the API base URL', () => {
    expect(apiOriginFor('https://admin-api.example.test/api/v1/', true)).toBe('https://admin-api.example.test');
  });

  it('refuses http for a Pages build and accepts it otherwise', () => {
    expect(() => apiOriginFor('http://localhost:9080', true)).toThrow(/must use https/);
    expect(apiOriginFor('http://localhost:9080', false)).toBe('http://localhost:9080');
  });

  it('refuses a relative or non-web URL', () => {
    expect(() => apiOriginFor('/api', true)).toThrow(/not an absolute URL/);
    expect(() => apiOriginFor('javascript:alert(1)', false)).toThrow(/must use http or https/);
  });
});

describe('renderPagesHeaders', () => {
  it('allows the API origin next to self in connect-src', () => {
    expect(renderPagesHeaders('https://example.test')).toContain("connect-src 'self' https://example.test;");
  });

  it('keeps connect-src to self without an API origin', () => {
    expect(renderPagesHeaders(null)).toContain("connect-src 'self';");
  });

  it('keeps the other security headers', () => {
    const headers = renderPagesHeaders(null);
    expect(headers.startsWith('/*\n')).toBe(true);
    expect(headers).toContain("frame-ancestors 'none'");
    expect(headers).toContain('X-Frame-Options: DENY');
    expect(headers).toContain('X-Content-Type-Options: nosniff');
  });
});

describe('pagesHeadersPlugin in a Vite build', () => {
  it('writes dist/_headers with the VITE_API_BASE_URL origin for a Pages build', async () => {
    const headers = await buildHeaders('https://example.test', true);
    expect(headers).toContain("connect-src 'self' https://example.test;");
    expect(headers).not.toContain('admin-api.ezkey.online');
  });

  it('fails a Pages build when VITE_API_BASE_URL is empty', async () => {
    await expect(buildHeaders('', true)).rejects.toThrow(/VITE_API_BASE_URL is required/);
    await expect(buildHeaders(undefined, true)).rejects.toThrow(/VITE_API_BASE_URL is required/);
  });

  it('fails a Pages build with an http API', async () => {
    await expect(buildHeaders('http://example.test', true)).rejects.toThrow(/must use https/);
  });

  it('keeps connect-src to self for a non-Pages build without an API URL', async () => {
    expect(await buildHeaders(undefined, false)).toContain("connect-src 'self';");
  });
});
