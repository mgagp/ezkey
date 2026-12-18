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
    headers: {
        cookie?: string | string[] | undefined;
    };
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
/** Capture the revocation generation before any await, including the call to Ezkey. */
export declare function beginBrowserLogin(req: KnownBrowserRequest, username: string, store: KnownBrowserStore, options?: KnownBrowserOptions): Promise<BrowserLogin>;
/** Hash outside the transaction. Invoke the returned function ONCE in a synchronous transaction
 * with session creation, serialized against revocation. Throwing aborts the login and rolls back
 * all writes. Send the returned Set-Cookie header only after commit. The caller must separately
 * verify the initiating browser's flow nonce, including when there is no remembered cookie.
 */
export declare function prepareBrowserLogin(req: KnownBrowserRequest, started: BrowserLogin, options?: KnownBrowserOptions): Promise<(store: KnownBrowserStore) => string | null>;
export declare class BrowserLoginInvalidated extends Error {
}
/** Read-only convenience for diagnostics. Use beginBrowserLogin to start a login. */
export declare function readKnownBrowser(req: KnownBrowserRequest, username: string, store: KnownBrowserStore, options?: KnownBrowserOptions): Promise<boolean>;
/**
 * Forgets every browser of `username`, attackers' included (the revocation bound of R5). Wire it to a
 * visible control, for example "Forget all browsers" on the account page.
 */
export declare function forgetAllBrowsers(username: string, store: KnownBrowserStore): void;
//# sourceMappingURL=known-browser.d.ts.map