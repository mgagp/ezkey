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
 * Synchronous, transaction-bound operations only. Mutations must confirm success with true
 * or throw. A void return would also accept async implementations in TypeScript.
 */
export interface KnownBrowserStore {
  /** Persistent, unique to this account lifetime. Rotate on every account-wide revocation. */
  generation(username: string): string;
  find(hash: string, username: string): KnownBrowserRecord | null;
  insert(hash: string, username: string, now: number): boolean;
  touch(hash: string, username: string, now: number): boolean;
  hasHash(hash: string): boolean;
  remove(hash: string, username: string): boolean;
  /** Must also rotate the account generation, even if no rows remain. */
  removeAllForUsername(username: string): boolean;
}

/** Keep with the pending attempt on the server. Never reconstruct it at completion. */
export interface BrowserLogin {
  readonly username: string;
  readonly generation: string;
  readonly hash: string | null;
  readonly createdAt: number | null;
  readonly knownBrowser: boolean;
  readonly remember: boolean;
}

/** The part of a Node `IncomingMessage` (or an Express request) the helpers read. */
export interface KnownBrowserRequest {
  headers: { cookie?: string | string[] | undefined };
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

/** Capture the revocation generation before any await, including the call to Ezkey. */
export async function beginBrowserLogin(
  req: KnownBrowserRequest,
  username: string,
  store: KnownBrowserStore,
  options: KnownBrowserOptions = {},
): Promise<BrowserLogin> {
  const generation = store.generation(username);
  if (typeof generation !== 'string' || !generation || !username) throw new Error('Missing account generation');
  const explicit = { username, generation, hash: null, createdAt: null, knownBrowser: false, remember: false };
  if (options.secure === false) return explicit;
  const value = readCookieValue(req);
  const hash = value && await sha256Hex(value);
  try {
    const record = hash ? store.find(hash, username) : null;
    const knownBrowser = record != null && isLive(record, (options.now ?? Date.now)());
    return { ...explicit, hash, createdAt: record?.createdAt ?? null, knownBrowser, remember: true };
  } catch {
    // An inconclusive read permits explicit sign-in only, without granting fresh trust.
    return { ...explicit, hash };
  }
}

/** Hash outside the transaction. Invoke the returned function ONCE in a synchronous transaction
 * with session creation, serialized against revocation. Throwing aborts the login and rolls back
 * all writes. Send the returned Set-Cookie header only after commit. The caller must separately
 * verify the initiating browser's flow nonce, including when there is no remembered cookie.
 */
export async function prepareBrowserLogin(
  req: KnownBrowserRequest,
  started: BrowserLogin,
  options: KnownBrowserOptions = {},
): Promise<(store: KnownBrowserStore) => string | null> {
  const presented = options.secure === false ? null : readCookieValue(req);
  const hash = presented && await sha256Hex(presented);
  const fresh = started.remember && !started.knownBrowser ? randomValue() : null;
  const freshHash = fresh && await sha256Hex(fresh);
  let used = false;
  return (store) => {
    const { username } = started;
    if (used || hash !== started.hash || started.generation !== store.generation(username)) {
      throw new BrowserLoginInvalidated();
    }
    used = true;
    if (!started.remember) return null;
    if (options.secure === false) throw new BrowserLoginInvalidated();
    const now = (options.now ?? Date.now)();
    const record = hash ? store.find(hash, username) : null;
    const live = record != null && isLive(record, now);
    if (started.knownBrowser && (!live || record.createdAt !== started.createdAt)) {
      // ACCEPTED does not say whether the person approved explicitly. Never renew lost trust.
      throw new BrowserLoginInvalidated();
    }
    if (live && hash && presented) {
      requireWrite(store.touch(hash, username, now));
      // This browser may also remember a more recently added account. Never shorten its cookie.
      // Each account's absolute deadline remains enforced by its own row.
      return null;
    }
    if (!fresh || !freshHash) throw new BrowserLoginInvalidated();
    // Explicit path. Never adopt a client-chosen cookie or overwrite another account's row.
    const reuse = hash && presented && store.hasHash(hash) === true;
    if (record && hash) requireWrite(store.remove(hash, username));
    requireWrite(store.insert(reuse ? hash : freshHash, username, now));
    return buildCookie(reuse ? presented : fresh, KNOWN_BROWSER_MAX_AGE_MS / 1000);
  };
}

export class BrowserLoginInvalidated extends Error {}

/** Read-only convenience for diagnostics. Use beginBrowserLogin to start a login. */
export async function readKnownBrowser(
  req: KnownBrowserRequest, username: string, store: KnownBrowserStore, options: KnownBrowserOptions = {},
): Promise<boolean> {
  try {
    return (await beginBrowserLogin(req, username, store, options)).knownBrowser;
  } catch {
    return false;
  }
}

/**
 * Forgets every browser of `username`, attackers' included (the revocation bound of R5). Wire it to a
 * visible control, for example "Forget all browsers" on the account page.
 */
export function forgetAllBrowsers(username: string, store: KnownBrowserStore): void {
  if (!username) return;
  requireWrite(store.removeAllForUsername(username));
}

function requireWrite(confirmed: boolean): void {
  if (confirmed !== true) throw new BrowserLoginInvalidated();
}

function isLive(record: KnownBrowserRecord, now: number): boolean {
  return record.createdAt <= record.lastUsedAt && record.lastUsedAt <= now &&
    now - record.lastUsedAt < KNOWN_BROWSER_IDLE_MS && now - record.createdAt < KNOWN_BROWSER_MAX_AGE_MS;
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
