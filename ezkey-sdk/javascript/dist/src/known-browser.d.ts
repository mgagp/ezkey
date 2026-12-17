/** Name of the cookie. The `__Host-` prefix makes the browser enforce Secure, Path=/ and no Domain. */
export declare const KNOWN_BROWSER_COOKIE = "__Host-ezkey_known_browser";
/** Known status ends this long after the last approved sign-in from the browser (idle limit). */
export declare const KNOWN_BROWSER_IDLE_MS: number;
/** Known status ends this long after the first approved sign-in, whatever happens in between. */
export declare const KNOWN_BROWSER_MAX_AGE_MS: number;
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
    headers: {
        cookie?: string | string[] | undefined;
    };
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
/**
 * Whether this browser may be sent as `knownBrowser: true` for `username`. Fail-open for the signal:
 * any error answers false, and the sign-in continues on the explicit path. Presenting the cookie
 * refreshes nothing.
 */
export declare function readKnownBrowser(req: KnownBrowserRequest, username: string, store: KnownBrowserStore, options?: KnownBrowserOptions): Promise<boolean>;
/**
 * Call when an attempt this browser created for `username` ended APPROVED and the browser receives its
 * session. Sets the cookie (a fresh value, or the same value and row when the browser is already
 * known: the 90 days are absolute and a later approval never extends them). A pair whose status
 * ran out gets a new row (and so a new 90 days): it earned that through a new explicit approval.
 *
 * Errors from the store are not swallowed: the application decides whether a failed write blocks the
 * sign-in (it should not).
 */
export declare function rememberBrowser(req: KnownBrowserRequest, res: KnownBrowserResponse, username: string, store: KnownBrowserStore, options?: KnownBrowserOptions): Promise<void>;
/** Forgets this browser (every username) and clears its cookie. */
export declare function forgetBrowser(req: KnownBrowserRequest, res: KnownBrowserResponse, store: KnownBrowserStore): Promise<void>;
/**
 * Forgets every browser of `username`, attackers' included (the revocation bound of R5). Wire it to a
 * visible control, for example "Forget all browsers" on the account page.
 */
export declare function forgetAllBrowsers(username: string, store: KnownBrowserStore): Promise<void>;
//# sourceMappingURL=known-browser.d.ts.map