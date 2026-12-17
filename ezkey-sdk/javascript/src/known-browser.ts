/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * SDK: known-browser helpers
 * Description: The "known browser" signal for the QR sign-in fluid path (TB-2026-12-17-qr-sign-in-fluid-path).
 * An integrating application passes `knownBrowser: true` when it creates an attempt for a browser that
 * already signed this username in. Ezkey may then let a scan alone sign the person in, when the
 * integration and the person's device have both opted in. The signal is the application's own claim:
 * a wrong `true` is never accepted by the server on its own (the phone-side opt-in is also needed).
 *
 * Uses the Web Crypto API only (Node 18+, browsers, edge runtimes).
 */

/** Name of the cookie. The `__Host-` prefix makes the browser enforce Secure, Path=/ and no Domain. */
export const KNOWN_BROWSER_COOKIE = '__Host-ezkey_known_browser';

/** Known status ends this long after the last approved sign-in from the browser (idle limit). */
export const KNOWN_BROWSER_IDLE_MS = 30 * 24 * 3600 * 1000;
/** Known status ends this long after the first approved sign-in, whatever happens in between. */
export const KNOWN_BROWSER_MAX_AGE_MS = 90 * 24 * 3600 * 1000;

/** One remembered (browser, username) pair. Times are epoch milliseconds. */
export interface KnownBrowserRecord {
  createdAt: number;
  lastUsedAt: number;
}

/**
 * Storage the application implements. Only the SHA-256 (hex) of the cookie value is stored, never the
 * value. One browser may be bound to several usernames: one row per (hash, username).
 */
export interface KnownBrowserStore {
  find(hash: string, username: string): Promise<KnownBrowserRecord | null>;
  /** Inserts the row (a row that already exists is left untouched). */
  insert(hash: string, username: string, now: number): Promise<void>;
  /** Sets `lastUsedAt` of the row. */
  touch(hash: string, username: string, now: number): Promise<void>;
  /** Whether any row (any username) exists for this browser hash. */
  hasHash(hash: string): Promise<boolean>;
  /** Deletes the row of this username for this browser. */
  remove(hash: string, username: string): Promise<void>;
  /** Deletes every row of this browser, whatever the username. */
  removeByHash(hash: string): Promise<void>;
  /** Deletes every row of this username, whatever the browser. */
  removeAllForUsername(username: string): Promise<void>;
}

/** The part of a Node `IncomingMessage` (or an Express request) the helpers read. */
export interface KnownBrowserRequest {
  headers: { cookie?: string | string[] | undefined };
}

/** The part of a Node `ServerResponse` (or an Express response) the helpers write. */
export interface KnownBrowserResponse {
  getHeader(name: string): unknown;
  setHeader(name: string, value: string | string[]): unknown;
}

export interface KnownBrowserOptions {
  /**
   * False when the application runs without HTTPS (local development). The `__Host-` cookie cannot
   * be set then, so no cookie is written and the browser is never known. Default true.
   */
  secure?: boolean;
  /** Clock, for tests (epoch milliseconds). */
  now?: () => number;
}

const VALUE_PATTERN = /^[A-Za-z0-9_-]{43}$/;

/**
 * Whether this browser may be sent as `knownBrowser: true` for `username`. Fail-open for the signal:
 * any error answers false, and the sign-in continues on the explicit path. Presenting the cookie
 * refreshes nothing.
 */
export async function readKnownBrowser(
  req: KnownBrowserRequest,
  username: string,
  store: KnownBrowserStore,
  options: KnownBrowserOptions = {},
): Promise<boolean> {
  try {
    if (options.secure === false) return false;
    const value = readCookieValue(req);
    if (!value || !username) return false;
    const record = await store.find(await sha256Hex(value), username);
    return record != null && isLive(record, (options.now ?? Date.now)());
  } catch {
    return false;
  }
}

/**
 * Call when an attempt this browser created for `username` ended APPROVED and the browser receives its
 * session. Sets the cookie (a fresh value, or the same value and row when the browser is already
 * known: the 90 days are absolute and a later approval never extends them). A pair whose status
 * ran out gets a new row (and so a new 90 days): it earned that through a new explicit approval.
 *
 * Errors from the store are not swallowed: the application decides whether a failed write blocks the
 * sign-in (it should not).
 */
export async function rememberBrowser(
  req: KnownBrowserRequest,
  res: KnownBrowserResponse,
  username: string,
  store: KnownBrowserStore,
  options: KnownBrowserOptions = {},
): Promise<void> {
  if (options.secure === false || !username) return;
  const now = (options.now ?? Date.now)();
  // One cookie value per browser, shared by every username it signs in (one row per pair).
  // A presented value is reused only when the store already knows it: a value chosen by a client
  // (planted in another browser) is never adopted.
  const presented = readCookieValue(req);
  const reuse = presented != null && (await store.hasHash(await sha256Hex(presented)));
  const value = reuse ? presented : randomValue();
  const hash = await sha256Hex(value);
  let createdAt = now;
  const record = await store.find(hash, username);
  if (record && isLive(record, now)) {
    await store.touch(hash, username, now);
    createdAt = record.createdAt;
  } else {
    // New pair, or a status that ran out: a new row, counted from this explicit approval.
    if (record) await store.remove(hash, username);
    await store.insert(hash, username, now);
  }
  const maxAgeSeconds = Math.max(1, Math.floor((createdAt + KNOWN_BROWSER_MAX_AGE_MS - now) / 1000));
  appendSetCookie(res, buildCookie(value, maxAgeSeconds));
}

/** Forgets this browser (every username) and clears its cookie. */
export async function forgetBrowser(
  req: KnownBrowserRequest,
  res: KnownBrowserResponse,
  store: KnownBrowserStore,
): Promise<void> {
  const value = readCookieValue(req);
  if (value) await store.removeByHash(await sha256Hex(value));
  appendSetCookie(res, buildCookie('', 0));
}

/**
 * Forgets every browser of `username`, attackers' included (the revocation bound of R5). Wire it to a
 * visible control, for example "Forget all browsers" on the account page.
 */
export async function forgetAllBrowsers(username: string, store: KnownBrowserStore): Promise<void> {
  if (!username) return;
  await store.removeAllForUsername(username);
}

function isLive(record: KnownBrowserRecord, now: number): boolean {
  return now - record.lastUsedAt < KNOWN_BROWSER_IDLE_MS && now - record.createdAt < KNOWN_BROWSER_MAX_AGE_MS;
}

function readCookieValue(req: KnownBrowserRequest): string | null {
  const header = req.headers.cookie;
  const raw = Array.isArray(header) ? header.join(';') : header;
  if (!raw) return null;
  for (const part of raw.split(';')) {
    const trimmed = part.trim();
    const eq = trimmed.indexOf('=');
    if (eq > 0 && trimmed.slice(0, eq) === KNOWN_BROWSER_COOKIE) {
      const value = trimmed.slice(eq + 1);
      return VALUE_PATTERN.test(value) ? value : null;
    }
  }
  return null;
}

function buildCookie(value: string, maxAgeSeconds: number): string {
  return `${KNOWN_BROWSER_COOKIE}=${value}; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=${maxAgeSeconds}`;
}

function appendSetCookie(res: KnownBrowserResponse, cookie: string): void {
  const existing = res.getHeader('Set-Cookie');
  const list = Array.isArray(existing) ? existing.map(String) : existing != null ? [String(existing)] : [];
  res.setHeader('Set-Cookie', [...list, cookie]);
}

function randomValue(): string {
  const bytes = new Uint8Array(32); // 256 bits
  globalThis.crypto.getRandomValues(bytes);
  return toBase64Url(bytes);
}

async function sha256Hex(value: string): Promise<string> {
  const digest = new Uint8Array(await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(value)));
  return Array.from(digest, (b) => b.toString(16).padStart(2, '0')).join('');
}

function toBase64Url(bytes: Uint8Array): string {
  let binary = '';
  bytes.forEach((b) => {
    binary += String.fromCharCode(b);
  });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
