"use strict";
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
Object.defineProperty(exports, "__esModule", { value: true });
exports.KNOWN_BROWSER_MAX_AGE_MS = exports.KNOWN_BROWSER_IDLE_MS = exports.KNOWN_BROWSER_COOKIE = void 0;
exports.readKnownBrowser = readKnownBrowser;
exports.rememberBrowser = rememberBrowser;
exports.forgetBrowser = forgetBrowser;
exports.forgetAllBrowsers = forgetAllBrowsers;
/** Name of the cookie. The `__Host-` prefix makes the browser enforce Secure, Path=/ and no Domain. */
exports.KNOWN_BROWSER_COOKIE = '__Host-ezkey_known_browser';
/** Known status ends this long after the last approved sign-in from the browser (idle limit). */
exports.KNOWN_BROWSER_IDLE_MS = 30 * 24 * 3600 * 1000;
/** Known status ends this long after the first approved sign-in, whatever happens in between. */
exports.KNOWN_BROWSER_MAX_AGE_MS = 90 * 24 * 3600 * 1000;
const VALUE_PATTERN = /^[A-Za-z0-9_-]{43}$/;
/**
 * Whether this browser may be sent as `knownBrowser: true` for `username`. Fail-open for the signal:
 * any error answers false, and the sign-in continues on the explicit path. Presenting the cookie
 * refreshes nothing.
 */
async function readKnownBrowser(req, username, store, options = {}) {
    var _a;
    try {
        if (options.secure === false)
            return false;
        const value = readCookieValue(req);
        if (!value || !username)
            return false;
        const record = await store.find(await sha256Hex(value), username);
        return record != null && isLive(record, ((_a = options.now) !== null && _a !== void 0 ? _a : Date.now)());
    }
    catch (_b) {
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
async function rememberBrowser(req, res, username, store, options = {}) {
    var _a;
    if (options.secure === false || !username)
        return;
    const now = ((_a = options.now) !== null && _a !== void 0 ? _a : Date.now)();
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
    }
    else {
        // New pair, or a status that ran out: a new row, counted from this explicit approval.
        if (record)
            await store.remove(hash, username);
        await store.insert(hash, username, now);
    }
    const maxAgeSeconds = Math.max(1, Math.floor((createdAt + exports.KNOWN_BROWSER_MAX_AGE_MS - now) / 1000));
    appendSetCookie(res, buildCookie(value, maxAgeSeconds));
}
/** Forgets this browser (every username) and clears its cookie. */
async function forgetBrowser(req, res, store) {
    const value = readCookieValue(req);
    if (value)
        await store.removeByHash(await sha256Hex(value));
    appendSetCookie(res, buildCookie('', 0));
}
/**
 * Forgets every browser of `username`, attackers' included (the revocation bound of R5). Wire it to a
 * visible control, for example "Forget all browsers" on the account page.
 */
async function forgetAllBrowsers(username, store) {
    if (!username)
        return;
    await store.removeAllForUsername(username);
}
function isLive(record, now) {
    return now - record.lastUsedAt < exports.KNOWN_BROWSER_IDLE_MS && now - record.createdAt < exports.KNOWN_BROWSER_MAX_AGE_MS;
}
function readCookieValue(req) {
    const header = req.headers.cookie;
    const raw = Array.isArray(header) ? header.join(';') : header;
    if (!raw)
        return null;
    for (const part of raw.split(';')) {
        const trimmed = part.trim();
        const eq = trimmed.indexOf('=');
        if (eq > 0 && trimmed.slice(0, eq) === exports.KNOWN_BROWSER_COOKIE) {
            const value = trimmed.slice(eq + 1);
            return VALUE_PATTERN.test(value) ? value : null;
        }
    }
    return null;
}
function buildCookie(value, maxAgeSeconds) {
    return `${exports.KNOWN_BROWSER_COOKIE}=${value}; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=${maxAgeSeconds}`;
}
function appendSetCookie(res, cookie) {
    const existing = res.getHeader('Set-Cookie');
    const list = Array.isArray(existing) ? existing.map(String) : existing != null ? [String(existing)] : [];
    res.setHeader('Set-Cookie', [...list, cookie]);
}
function randomValue() {
    const bytes = new Uint8Array(32); // 256 bits
    globalThis.crypto.getRandomValues(bytes);
    return toBase64Url(bytes);
}
async function sha256Hex(value) {
    const digest = new Uint8Array(await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(value)));
    return Array.from(digest, (b) => b.toString(16).padStart(2, '0')).join('');
}
function toBase64Url(bytes) {
    let binary = '';
    bytes.forEach((b) => {
        binary += String.fromCharCode(b);
    });
    return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
//# sourceMappingURL=known-browser.js.map