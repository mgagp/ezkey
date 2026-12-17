/**
 * Shared redaction + secret detection for quality-gate container log scans.
 * One pattern set drives both sanitize() and detectSecrets().
 *
 * Cloud agent tooling; Git Bash best-effort, untested on macOS.
 */

/**
 * Values already masked by product or prior redaction — never score as a hit.
 * Allows optional trailing punctuation/DTO glue after the mask token.
 */
export const MASKED_VALUE_RE =
  /^(?:\*{2,}REDACTED\*{2,}|\*{3,}|\[REDACTED\]|\[PROTECTED\]|<redacted>|xxx+|…+)[)\]},;."']*$/i;

/**
 * Non-secret placeholders after key= / key: (e.g. challenge: true boolean flag).
 * Trailing JSON/DTO glue (`}`, `)`, `]`, `,`) is allowed — bare `\S+` kv capture
 * may include it (`proofToken=null}`).
 */
export const NON_SECRET_VALUE_RE = /^(?:true|false|null|undefined|none|n\/a|-)[})\],]*$/i;

/** Label-value form only — "proof token: ID=1", not ID=5abc. */
export const ID_LABEL_VALUE_RE = /^ID=\d+$/i;

/**
 * Long opaque tokens: mix of letters and digits, no dots, not CamelCase identifiers.
 * Excludes Java class/package names (DataIntegrityViolationException, org.springframework…).
 * Canonical UUIDs are masked before this rule runs (see applyRedactions).
 */
// Lookaheads length-bounded (≤255) so a 100k-char non-token line stays linear.
// Min 20 keeps *PublicKey / *Hex field names from matching as opaque tokens.
// No max length — `{20,}` stays linear with bounded look aheads (Patrick: 320+ hex RED).
export const OPAQUE_TOKEN_RE =
  /\b(?=[A-Za-z0-9_-]{0,255}[A-Za-z])(?=[A-Za-z0-9_-]{0,255}\d)[A-Za-z0-9_-]{20,}\b/g;

/** Canonical UUID (8-4-4-4-12 hex). Masked before opaque-token so they are not RED. */
export const CANONICAL_UUID_SOURCE =
  String.raw`\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b`;

/**
 * Real uname CPU/OS triples only (Postgres "on x86_64-pc-linux-musl", …).
 * Loose `x86_64-<opaque>` must stay RED.
 *
 * @param {string} s
 * @returns {boolean}
 */
export function isArchTripleToken(s) {
  return /^(?:x86_64|aarch64|armv7l|i686)-(?:pc|unknown|apple|alpine)-linux-(?:gnu|musl)$/.test(
    String(s || ''),
  );
}

/** Exactly 64 hex chars — digest value after *Sha256*Hex=. */
export const SHA256_HEX64_RE = /^[0-9a-f]{64}$/i;

/**
 * Test-generated admin username shape only (≤32 chars).
 * e.g. `admin-a1b2c3d4e5f67890`, `tenant-admin-1791682905`, `churn-ta-<hex>`,
 * Playwright colleague `e2e-1313-<epochMillis>-b` (24 chars).
 * The optional `-b` tail is that colleague disambiguator only — not an arbitrary token.
 */
export const TEST_ADMIN_USERNAME_RE =
  /^[a-z][a-z0-9-]*-(?:[0-9a-f]{8,20}|\d{10,13})(?:-b)?$/;

/**
 * Ezkey monthly partition name only: `ezkey_auth_attempt_YYYY_MM` or
 * `ezkey_audit_log_YYYY_MM` (month 01-12). Logged by PartitionSchedulerService.
 * A longer token (`_admin`, `_auth`, `_integration`, or extra entropy) stays opaque.
 *
 * @param {string} match opaque candidate
 * @returns {boolean}
 */
export function isEzkeyMonthlyPartitionName(match) {
  return /^ezkey_(?:auth_attempt|audit_log)_\d{4}_(?:0[1-9]|1[0-2])$/.test(
    String(match || ''),
  );
}

/**
 * Test-generated display-name suffix only (≤32 chars): churn resourceSuffix as
 * exactly 16 hex ({@code %016x}) or epoch millis uniqueSuffix. Matched only
 * after display-name label prefixes.
 */
export const TEST_DISPLAY_NAME_SUFFIX_RE = /^(?:[0-9a-f]{16}|\d{10,13})$/;

/**
 * Opaque lookalike that is a jar stem, word-boundary `git:` hex SHA, arch triple,
 * 64-hex digest after `*Sha256*Hex=`, or `keyset-backup-*.json.encrypted` — not a secret.
 *
 * @param {string} match opaque candidate
 * @param {string} before chars before match
 * @param {string} after chars after match
 * @returns {boolean}
 */
export function isJarGitArchOpaqueContext(match, before, after) {
  const b = String(before || '');
  const a = String(after || '');
  // /tmp/foo.jar · ~[spring-data-commons-4.1.1.jar!/:4.1.1]
  if (/^\.jar\b/.test(a) || /^\.\d+(?:\.\d+)+\.jar\b/.test(a)) return true;
  // word-boundary git: <hexsha> only (not "legit: <hex>")
  if (/\bgit:\s*$/i.test(b) && /^[0-9a-f]+$/i.test(match)) return true;
  if (isArchTripleToken(match)) return true;
  // PENDING_*_DIAG digests: only exact 64-hex values after *Sha256*Hex=
  // Bound \w{0,40} — unbounded \w* is quadratic on long non-matching lines.
  if (/\b\w{0,40}Sha256\w{0,40}Hex=\s*$/i.test(b) && SHA256_HEX64_RE.test(match)) {
    return true;
  }
  // Field name itself (value handled above / scored if non-hex).
  // No leading \b before Sha256 — it sits mid-identifier (payloadSha256Utf8Hex).
  if (/Sha256\w{0,40}Hex$/i.test(match) && /^=/.test(a)) return true;
  // Only keyset-backup-<ts>.json.encrypted — not arbitrary .<ext>
  if (isKeysetBackupFilename(match, a)) return true;
  return false;
}

/**
 * True for `keyset-backup-<timestamp>.json.encrypted` stems only.
 *
 * @param {string} match opaque stem
 * @param {string} after chars after match
 * @returns {boolean}
 */
export function isKeysetBackupFilename(match, after) {
  return (
    /^keyset-backup-[0-9TZ:-]+$/i.test(String(match || '')) &&
    /^\.json\.encrypted\b/i.test(String(after || ''))
  );
}

/**
 * Admin / provisioning username label glue. Exact prefixes (case-insensitive):
 * `for admin: `, `by admin: `, `tenant admin: `, `successful for: `,
 * `Tenant admin created: `, `Pending administrator activated: `,
 * `Tenant created: `, `Creating tenant: `,
 * `Admin: `, space form `Admin ` (e.g. "Admin <name> attempted…"), and
 * space form `pending admin ` (activation-code reissue, no colon).
 *
 * @param {string} before
 * @returns {boolean}
 */
export function isAdminUsernameOpaqueContext(before) {
  const b = String(before || '');
  if (
    /(?:for admin|by admin|tenant admin|successful for|Tenant admin created|Pending administrator activated|Tenant created|Creating tenant|Admin):\s*$/i.test(
      b,
    )
  ) {
    return true;
  }
  // "Admin <name> attempted to create API key…" (no colon)
  if (/\bAdmin\s+$/.test(b)) return true;
  // "Activation code re-issued for pending admin <username>" (no colon)
  return /\bpending admin\s+$/i.test(b);
}

/**
 * Test-username suffix inside a quoted enrollment name on an
 * EnrollmentRevocationService revocation line only (#1894).
 *
 * Shape: `Enrollment <id> ('<name> (<username>)') ...revoked...`, logger
 * `EnrollmentRevocationService` before the value. The 64-char opaque window
 * often misses that logger, so this reads the whole line. A non-username
 * token in the same suffix, the same value outside the suffix, and any other
 * logger stay on the RED path. Reason: the weekly gate's hit was the
 * display-name uniqueness suffix, not a credential.
 *
 * @param {string} line full log line
 * @param {number} offset index of the opaque candidate
 * @param {string} match opaque candidate
 * @returns {boolean}
 */
export function isEnrollmentRevocationUsernameSuffix(line, offset, match) {
  if (!isTestAdminUsernameShape(match)) return false;
  const s = String(line || '');
  const start = Number(offset) || 0;
  const loggerAt = s.search(/\bEnrollmentRevocationService\b/);
  if (loggerAt < 0 || loggerAt >= start) return false;
  // Parenthesized suffix glued as " (username)" inside the quoted name.
  if (s.slice(start - 2, start) !== ' (') return false;
  const end = start + String(match).length;
  if (s.slice(end, end + 3) !== ")')") return false;
  if (!/Enrollment \d+ \('[^']*$/.test(s.slice(0, start))) return false;
  return /^\)'\)[^\n]{0,120}\brevoked\b/.test(s.slice(end));
}

/**
 * Display-name suffix glue for test-generated tenant/integration names.
 * Exact prefixes: `Churn Tenant `, `Churn Int A `, `Churn Int B `,
 * `Tenant A `, `Tenant B `, `Tenant C `, `Integration A1 `, `Integration A2 `,
 * `Integration B `, `Integration C `.
 *
 * @param {string} before
 * @returns {boolean}
 */
export function isTestDisplayNameOpaqueContext(before) {
  return /(?:Churn Tenant|Churn Int [AB]|Tenant [A-C]|Integration (?:A\d|[BC]))\s+$/i.test(
    String(before || ''),
  );
}

/**
 * Public-key field names (not credentials). Matches {@code publicKey},
 * {@code base64PublicKey}, {@code devicePublicKey}, {@code DevicePublicKeyHash},
 * truncated {@code DevicePublicKey…} / {@code DevicePublicKey...}, etc.
 *
 * @param {string} key
 * @returns {boolean}
 */
export function isPublicKeyFieldName(key) {
  const k = String(key || '').replace(/(?:…|\.\.\.)$/u, '');
  return /public[_-]?key(?:hash)?$/i.test(k);
}

/**
 * True when the field name ends with {@code Hash} (after truncation ellipsis strip).
 *
 * @param {string} key
 * @returns {boolean}
 */
export function isPublicKeyHashFieldName(key) {
  const k = String(key || '').replace(/(?:…|\.\.\.)$/u, '');
  return /hash$/i.test(k) && isPublicKeyFieldName(k);
}

/**
 * Digest after a {@code *Hash} public-key field: 16–64 hex chars only.
 *
 * @param {string} value
 * @returns {boolean}
 */
export function isPublicKeyHashHexValue(value) {
  const v = String(value || '')
    .trim()
    .replace(/^["']+|["']+$/g, '')
    .replace(/[)\]},;."']+$/g, '');
  return /^[0-9a-f]{16,64}$/i.test(v);
}

/**
 * Opaque-token context immediately after a public-key field assignment
 * (including {@code DevicePublicKeyHash:} digests and truncated key names).
 * Stem bounded to 40 word chars (ReDoS guard).
 *
 * @param {string} before chars before the opaque candidate
 * @returns {boolean}
 */
export function isPublicKeyOpaqueContext(before) {
  return /\b[\w-]{0,80}public[_-]?key(?:hash)?(?:…|\.\.\.)?\s*[=:]\s*"?$/iu.test(
    String(before || ''),
  );
}

/** PEM private-key header anywhere in a line (RSA/EC/DSA/OPENSSH/ENCRYPTED/PGP). */
export const PEM_PRIVATE_KEY_RE =
  /-----BEGIN (?:RSA |EC |DSA |OPENSSH |ENCRYPTED )?PRIVATE KEY-----|-----BEGIN PGP PRIVATE KEY BLOCK-----/gi;

/**
 * Private-key material mislabeled under a {@code …PublicKey} field (force RED).
 * EC SEC1 / RSA PKCS#1 / PKCS#8 DER Base64 prefixes and PEM private headers.
 * Prefixes verified against real generated keys (cryptography / OpenSSL shapes).
 *
 * @param {string} value
 * @returns {boolean}
 */
export function looksLikePrivateKeyMaterial(value) {
  const v = String(value || '')
    .trim()
    .replace(/^["']+|["']+$/g, '');
  // PEM private key header anywhere in the value (spaces; bare kv must not stop it).
  if (PEM_PRIVATE_KEY_RE.test(v)) {
    PEM_PRIVATE_KEY_RE.lastIndex = 0;
    return true;
  }
  PEM_PRIVATE_KEY_RE.lastIndex = 0;
  // EC SEC1 DER Base64 (e.g. MHcCAQEE…).
  if (/^MHcCAQEE/i.test(v)) return true;
  // Short PKCS#8 EC forms.
  if (/^MIGHAgEA/i.test(v)) return true;
  if (/^MC4CAQAw/i.test(v)) return true;
  // RSA PKCS#1 (MIIEowIBAAK…) / PKCS#8 (MIIEvQIBADAN…, IBAD) — MII…IBA…
  if (/^MII[A-Za-z0-9+/]{0,12}IBA/i.test(v)) return true;
  // PKCS#8-style Base64 often embeds AgEA near the start (e.g. MIIE…AgEA).
  if (/^MII[A-Za-z0-9+/]{0,48}AgEA/i.test(v)) return true;
  return false;
}

/**
 * Bare kv value: fail-closed. Prefer non-delimiter runs; if the value starts with
 * a delimiter ({@code , ; & ) ] }}), still capture delimiter + following non-space
 * so {@code password=)secret99} / {@code token=}abc} cannot slip past.
 */
export const KV_BARE_VALUE = String.raw`(?:[^\s,;&)\]}]+|[,;&)\]}]\S+)`;
/**
 * Only test-generated name shapes may be AMBER in admin-username glue (≤32 chars).
 *
 * @param {string} value
 * @returns {boolean}
 */
export function isTestAdminUsernameShape(value) {
  const v = String(value || '');
  if (v.length > 32) return false;
  return TEST_ADMIN_USERNAME_RE.test(v);
}

/**
 * Test display-name suffix shape (≤32 chars): hex resourceSuffix or epoch millis.
 *
 * @param {string} value
 * @returns {boolean}
 */
export function isTestDisplayNameSuffixShape(value) {
  const v = String(value || '');
  if (v.length > 32) return false;
  return TEST_DISPLAY_NAME_SUFFIX_RE.test(v);
}

/**
 * Config counters after {@code *ApiKey} keys (e.g. {@code applyApiKey=5} rate-limit
 * init) — not credential material. Only 1–3 digit counters; longer digit runs
 * ({@code 482913}, {@code 4829}) stay RED.
 *
 * @param {string} key
 * @param {string} value
 * @returns {boolean}
 */
export function isNonSecretApiKeyConfigValue(key, value) {
  if (!/api[-_]?key$/i.test(String(key || ''))) return false;
  const v = String(value || '')
    .trim()
    .replace(/[)\]},;."']+$/g, '');
  return /^\d{1,3}$/.test(v);
}
/**
 * Credential key stem (proofToken, api_key, challenge code, passphrase, …).
 * Prefix bounded to 80 word chars (ReDoS guard; 40 missed long config keys /
 * {@code aaaaa…Token}). Outer regex still uses {@code \\b} around the group.
 */
export const SECRET_KEY_STEM =
  String.raw`\w{0,80}(?:token|secret|password|passwd|pwd|passphrase|private[_-]?key|challenge\W*code|api[-_]?key|aws[_-]?secret[_-]?access[_-]?key|secret[_-]?access[_-]?key|access[_-]?code|authorization|bearer|otp|pin)`;

/**
 * Credential keywords of {@link SECRET_KEY_STEM} without the \\w{0,80} prefix: used where
 * the key name is longer than that bound (#757 item 1).
 */
export const CREDENTIAL_KEYWORD = String.raw`(?:token|secret|password|passwd|pwd|passphrase|private[_-]?key|api[-_]?key|secret[_-]?access[_-]?key|access[_-]?code)`;

/** Low-PII identity keys — AMBER, not credential RED. */
export const USERNAME_KEY_RE = /^(?:username|user)$/i;

/** Gate phase names valid in allowlist phase fields (plus `*`). */
export const KNOWN_ALLOWLIST_PHASES = new Set([
  '*',
  'preflight',
  'unit-tests',
  'clean-start',
  'post-clean-health',
  'functional-tests',
  'elective-tests',
  'playwright',
  'churn-init',
  'churn',
  'health',
]);

/**
 * @param {string} value
 * @returns {boolean}
 */
export function isMaskedOrNonSecretValue(value) {
  if (value == null) return true;
  let v = String(value).trim();
  v = v.replace(/^["']+|["']+$/g, '');
  // Mask check BEFORE stripping trailing punctuation — "***REDACTED***)," must stay masked.
  if (MASKED_VALUE_RE.test(v)) return true;
  v = v.replace(/[)\]},;."']+$/g, '');
  if (!v) return true;
  if (MASKED_VALUE_RE.test(v)) return true;
  // DTO toString may append an outer ']' after product [PROTECTED] / [REDACTED]
  // (e.g. enrollmentProofToken=[PROTECTED]]). Bare kv may also stop at ']' so the
  // captured value is "[PROTECTED" without the closing bracket — still masked.
  if (/^\[(?:PROTECTED|REDACTED)\]?\]*$/i.test(v)) return true;
  if (NON_SECRET_VALUE_RE.test(v)) return true;
  if (ID_LABEL_VALUE_RE.test(v)) return true;
  return false;
}

/** HTTP status after bare `code=` / `code:` — not a secret (e.g. code=200). */
export function isHttpStatusCodeKeyValue(key, value) {
  if (!/^code$/i.test(String(key || ''))) return false;
  const v = String(value || '')
    .trim()
    .replace(/[),;.]+$/g, '');
  return /^[1-5]\d{2}$/.test(v);
}

/**
 * Bare `challenge:` prose after #751 (e.g. "with challenge: returning auth attempt info").
 * Still scores numeric / opaque challenge codes (challenge: 42, challenge=ABCD1234).
 *
 * @param {string} key
 * @param {string} value
 * @returns {boolean}
 */
export function isChallengeProseValue(key, value) {
  if (!/^challenge$/i.test(String(key || ''))) return false;
  const v = String(value || '')
    .trim()
    .replace(/[),;.]+$/g, '');
  // Pure alphabetic tokens are English glue, not challenge codes.
  return /^[A-Za-z]+$/.test(v);
}

/**
 * Known log message → product logger.
 * Paths are best-effort hints only — do not invent line numbers or fabricate paths
 * that are not in the product tree.
 */
export const PRODUCT_LOG_SOURCES = [
  {
    match: /Enrollment Proof Token:/i,
    logger: 'o.e.admin.service.AdminBootstrapService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminBootstrapService.java',
    kindHint: 'kv-secret',
  },
  {
    match: /Enrollment Challenge Code:|Challenge Code:/i,
    logger: 'o.e.admin.service.AdminBootstrapService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminBootstrapService.java',
    kindHint: 'kv-secret',
  },
  {
    match: /RECOVERY CODES|^\s*\d+\.\s+\d{4}(?:-\d{4}){3,}/i,
    logger: 'o.e.admin.service.AdminBootstrapService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminBootstrapService.java',
    kindHint: 'recovery-code',
  },
  {
    match: /Global Admin Created:/i,
    logger: 'o.e.admin.service.AdminBootstrapService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminBootstrapService.java',
    kindHint: 'email',
  },
  {
    match: /Updated global admin:|Global admin (already exists|initialized)/i,
    logger: 'o.e.a.service.InitialGlobalAdminService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/InitialGlobalAdminService.java',
    kindHint: 'email',
  },
  {
    match: /Passwordless with challenge: returning auth attempt info \(challenge:/i,
    logger: 'o.ezkey.admin.service.AdminAuthService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthService.java',
    kindHint: 'kv-secret',
  },
  {
    match: /Passwordless auth attempt created \(ID:.*, challenge:/i,
    logger: 'o.ezkey.admin.service.AdminAuthService',
    path: 'ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthService.java',
    kindHint: 'kv-secret',
    note: 'Logs boolean challengeRequested — skip when value is boolean',
  },
];

/**
 * Shared kv redaction for "key=val", key: val, and quoted values.
 *
 * @param {string} text
 * @param {(kind: string, severity: 'RED'|'AMBER', sample: string) => void} note
 * @returns {string}
 */
function redactKvForms(text, note) {
  // public*Key fields are AMBER (Ed25519KeyPair.toString FP); private*Key stays RED via STEM.
  // \w{0,80} bound + \b — unbounded \w* is quadratic on long adversarial lines.
  const keys = `${SECRET_KEY_STEM}|\\w{0,80}public[_-]?key|challenge|code|username|user`;
  const apply = (out, re, wrap) =>
    out.replace(re, (full, key, val) => {
      // Masked / placeholders never RED — whatever the key name (incl. *ApiKey).
      if (isMaskedOrNonSecretValue(val)) return full;
      if (isNonSecretApiKeyConfigValue(key, val)) return full;
      if (isHttpStatusCodeKeyValue(key, val)) return full;
      if (isChallengeProseValue(key, val)) return full;
      if (/^bearer$/i.test(val) || /^basic$/i.test(val)) return full;
      if (USERNAME_KEY_RE.test(key)) {
        note('kv-username', 'AMBER', val);
      } else if (isPublicKeyFieldName(key) && !looksLikePrivateKeyMaterial(val)) {
        if (isPublicKeyHashFieldName(key) && !isPublicKeyHashHexValue(val)) {
          note('kv-secret', 'RED', val);
        } else {
          note('kv-public-key', 'AMBER', val);
        }
      } else {
        note('kv-secret', 'RED', val);
      }
      return wrap(key);
    });
  let out = text;
  out = apply(out, new RegExp(`\\b(${keys})\\b\\s*[=:]\\s*"([^"]*)"`, 'gi'), (k) => `${k}="***REDACTED***"`);
  out = apply(out, new RegExp(`\\b(${keys})\\b\\s*[=:]\\s*'([^']*)'`, 'gi'), (k) => `${k}='***REDACTED***'`);
  out = apply(
    out,
    new RegExp(`\\b(${keys})\\b\\s*[=:]\\s*(${KV_BARE_VALUE})`, 'gi'),
    (k) => `${k}=***REDACTED***`,
  );
  // Key names longer than the \w{0,80} stem bound (`<82×a>Password=hunter2`) have no
  // word boundary before the keyword: match the keyword itself followed by `=`, only where
  // more than 80 word chars precede it (shorter keys were judged above with their full name
  // and its exclusions). Fixed-length lookbehind, no prefix quantifier: linear (#757 item 1).
  out = apply(
    out,
    new RegExp(`(?<=\\w{81})(${CREDENTIAL_KEYWORD})\\s*=\\s*(${KV_BARE_VALUE})`, 'gi'),
    (k) => `${k}=***REDACTED***`,
  );
  return out;
}

/**
 * Apply the single redaction pattern set. Bearer / Basic run before kv.
 *
 * @param {string} rawLine
 * @returns {{ text: string, changes: Array<{ kind: string, severity: 'RED'|'AMBER', sample: string }> }}
 */
export function applyRedactions(rawLine) {
  let out = String(rawLine ?? '');
  /** @type {Array<{ kind: string, severity: 'RED'|'AMBER', sample: string }>} */
  const changes = [];

  const note = (kind, severity, sample) => {
    if (isMaskedOrNonSecretValue(sample)) return;
    changes.push({ kind, severity, sample: String(sample).slice(0, 24) });
  };

  // 0) PEM private-key header anywhere (spaces; bare kv stops at whitespace).
  out = out.replace(PEM_PRIVATE_KEY_RE, (m) => {
    note('pem-private-key', 'RED', m);
    return '***REDACTED-PEM***';
  });
  PEM_PRIVATE_KEY_RE.lastIndex = 0;

  // 1) Bearer first (before kv authorization=… eats the keyword).
  // Case-sensitive "Bearer" + 8+ token chars — not prose "got bearer token".
  out = out.replace(/\bBearer\s+([A-Za-z0-9._~+/=-]{8,})/g, (full, tok) => {
    note('bearer', 'RED', tok);
    return 'Bearer ***REDACTED***';
  });

  // 1a) authorization[=:] bearer (case-insensitive; optional quotes; spaces around :)
  out = out.replace(/\bauthorization\s*[:=]\s*"?bearer\s+(\S{8,})/gi, (full, tok) => {
    if (isMaskedOrNonSecretValue(tok)) return full;
    note('bearer', 'RED', tok);
    return full.replace(tok, '***REDACTED***');
  });

  // 1b) authorization: Basic <base64> — header name case-insensitive (HTTP/2 lowercases
  // headers); required "Basic" scheme prefix kept so prose "basic configuration" stays clean.
  out = out.replace(/\bauthorization:\s*Basic\s+([A-Za-z0-9+/=]+)/gi, (full, b64) => {
    note('basic', 'RED', b64);
    return full.replace(b64, '***REDACTED***');
  });

  // 2) Email → AMBER low-PII (length-bounded local/domain — unbounded +@[…] is ReDoS)
  out = out.replace(
    /[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,255}\.[A-Za-z]{2,24}/g,
    (m) => {
      note('email', 'AMBER', m);
      return '<EMAIL>';
    },
  );

  // 3) IPv4 / IPv6 → AMBER
  out = out.replace(
    /\b(?:(?:25[0-5]|2[0-4]\d|[01]?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|[01]?\d?\d)\b/g,
    (m) => {
      note('ip', 'AMBER', m);
      return '<IPV4>';
    },
  );
  out = out.replace(/\b(?:[0-9a-fA-F]{0,4}:){2,7}[0-9a-fA-F]{0,4}\b/g, (m) => {
    // HH:MM:SS timestamps are not IPv6 — require :: or a hex letter.
    if (!(m.includes('::') || /[a-fA-F]/.test(m))) return m;
    note('ip', 'AMBER', m);
    return '<IPV6>';
  });

  // 4) JWT
  out = out.replace(/\beyJ[\w-]+\.[\w-]+\.[\w-]+\b/g, (m) => {
    note('jwt', 'RED', m);
    return '<JWT>';
  });

  // 4b) Path token /t/<32 hex>
  out = out.replace(/\/t\/([a-fA-F0-9]{32})\b/g, (full, tok) => {
    note('path-token', 'RED', tok);
    return '/t/***REDACTED***';
  });

  // 4c) Servlet session cookies (default JSESSIONID + Ezkey localhost names, #799)
  out = out.replace(
    /\b((?:JSESSIONID|EZKEY_[A-Z0-9_]*SESSION))\s*=\s*([^\s;]+)/gi,
    (full, name, val) => {
      if (isMaskedOrNonSecretValue(val)) return full;
      note('cookie', 'RED', val);
      return `${name}=***REDACTED***`;
    },
  );

  // 5) JSON "key":"value" (compound keys + username / publicKey AMBER)
  out = out.replace(
    new RegExp(
      `"(${SECRET_KEY_STEM}|\\w{0,80}public[_-]?key|challenge|code|key|username|user)"\\s*:\\s*"([^"]*)"`,
      'gi',
    ),
    (full, key, val) => {
      if (isMaskedOrNonSecretValue(val)) return full;
      if (isNonSecretApiKeyConfigValue(key, val)) return full;
      if (isHttpStatusCodeKeyValue(key, val)) return full;
      if (USERNAME_KEY_RE.test(key)) {
        note('json-username', 'AMBER', val);
      } else if (isPublicKeyFieldName(key) && !looksLikePrivateKeyMaterial(val)) {
        if (isPublicKeyHashFieldName(key) && !isPublicKeyHashHexValue(val)) {
          note('json-secret', 'RED', val);
        } else {
          note('json-public-key', 'AMBER', val);
        }
      } else {
        note('json-secret', 'RED', val);
      }
      return `"${key}":"***REDACTED***"`;
    },
  );

  // 6) CLI --…-token / --…-password "value with spaces" / =value
  out = out.replace(
    /(--[\w-]{0,80}(?:token|secret|password|passphrase|api[-_]?key|private[_-]?key|otp|pin)[\w-]{0,40})(?:\s+"([^"]+)"|\s+'([^']+)'|=(\S+)|(?:\s+)(\S+))/gi,
    (full, flag, dq, sq, eq, bare) => {
      const val = dq || sq || eq || bare || '';
      if (isMaskedOrNonSecretValue(val)) return full;
      note('cli-secret', 'RED', val);
      if (dq != null) return `${flag} "***REDACTED***"`;
      if (sq != null) return `${flag} '***REDACTED***'`;
      if (eq != null) return `${flag}=***REDACTED***`;
      return `${flag} ***REDACTED***`;
    },
  );

  // 7) Header-style X-Api-Key: value
  out = out.replace(
    /\b(X-Api-Key|api[_-]?key)\b\s*[:=]\s*(\S+)/gi,
    (full, key, val) => {
      if (isMaskedOrNonSecretValue(val)) return full;
      note('header-secret', 'RED', val);
      return `${key}=***REDACTED***`;
    },
  );

  // 8) kv / labeled forms (quoted + bare) — shared helper
  out = redactKvForms(out, note);

  // Phrase forms: "Enrollment Proof Token: …", "Enrollment Challenge Code: N"
  out = out.replace(
    /\b(Enrollment\s+Proof\s+Token|Enrollment\s+Challenge\s+Code|Challenge\s+Code)\b\s*:\s*(\S+)/gi,
    (full, key, val) => {
      if (isMaskedOrNonSecretValue(val)) return full;
      note('kv-secret', 'RED', val);
      return `${key}=***REDACTED***`;
    },
  );

  // 8b) Demo-device / #753: "Including challenge response: 482913"
  out = out.replace(/\bchallenge\s+response:\s*(\d+)/gi, (full, digits) => {
    note('challenge-response', 'RED', digits);
    return 'challenge response=***REDACTED***';
  });

  // 9) Bootstrap recovery codes (digit groups) — stay RED
  out = out.replace(/\b(\d{4}(?:-\d{4}){7})\b/g, (m) => {
    note('recovery-code', 'RED', m);
    return '***REDACTED***';
  });

  // 9a) AWS access key ID (#757 item 3): named rule, before the generic opaque-token rule.
  out = out.replace(/\b(?:AKIA|ASIA)[0-9A-Z]{16}\b/g, (m) => {
    note('aws-access-key-id', 'RED', m);
    return '<AWS_ACCESS_KEY_ID>';
  });

  // 9b) Canonical UUIDs → <UUID> before opaque-token (authAttemptId etc. are not secrets)
  out = out.replace(new RegExp(CANONICAL_UUID_SOURCE, 'gi'), '<UUID>');

  // 9c) Churn %016x / epoch-millis display-name suffixes (16 hex is below opaque min 20).
  out = out.replace(
    /((?:Churn Tenant|Churn Int [AB]|Tenant [A-C]|Integration (?:A\d|[BC]))\s+)((?:[0-9a-f]{16}|\d{10,13}))\b/gi,
    (full, prefix, suffix) => {
      if (!isTestDisplayNameSuffixShape(suffix)) return full;
      note('opaque-username', 'AMBER', suffix);
      return `${prefix}<USER>`;
    },
  );

  // 10) Opaque long tokens (letters+digits, not CamelCase / dotted packages).
  // Skip jar/git/arch/64-hex Sha256Hex=/keyset-backup and monthly partition names;
  // test admin usernames → AMBER; test display-name suffixes → AMBER;
  // revocation-line (username) suffix → AMBER (#1894);
  // publicKey= / DevicePublicKeyHash= → AMBER.
  out = out.replace(OPAQUE_TOKEN_RE, (m, offset, whole) => {
    if (isMaskedOrNonSecretValue(m)) return m;
    if (m === '<UUID>') return m;
    if (isEzkeyMonthlyPartitionName(m)) return m;
    const before = String(whole).slice(Math.max(0, offset - 64), offset);
    const after = String(whole).slice(offset + m.length, offset + m.length + 24);
    if (isJarGitArchOpaqueContext(m, before, after)) return m;
    if (isAdminUsernameOpaqueContext(before) && isTestAdminUsernameShape(m)) {
      note('opaque-username', 'AMBER', m);
      return '<USER>';
    }
    if (isTestDisplayNameOpaqueContext(before) && isTestDisplayNameSuffixShape(m)) {
      note('opaque-username', 'AMBER', m);
      return '<USER>';
    }
    if (isEnrollmentRevocationUsernameSuffix(whole, offset, m)) {
      note('opaque-username', 'AMBER', m);
      return '<USER>';
    }
    if (isPublicKeyOpaqueContext(before)) {
      if (looksLikePrivateKeyMaterial(m)) {
        note('opaque-token', 'RED', m);
        return '<TOKEN>';
      }
      // *Hash fields require 16–64 hex; base64 / non-hex stays RED.
      if (/\b[\w-]{0,40}public[_-]?keyhash(?:…|\.\.\.)?\s*[=:]\s*"?$/iu.test(before)) {
        if (!isPublicKeyHashHexValue(m)) {
          note('opaque-token', 'RED', m);
          return '<TOKEN>';
        }
      }
      note('opaque-public-key', 'AMBER', m);
      return '<PUBKEY>';
    }
    note('opaque-token', 'RED', m);
    return '<TOKEN>';
  });

  return { text: out, changes };
}

/**
 * Sanitize a line for reports / signatures (same patterns as detectSecrets).
 *
 * @param {string} rawLine
 * @returns {string}
 */
export function sanitize(rawLine) {
  return applyRedactions(rawLine).text;
}

/**
 * Detect secret/PII: RED when redaction changes the line (except masked/boolean).
 *
 * @param {string} rawLine
 * @returns {{ kinds: string[], severity: 'RED'|'AMBER'|null, valuePresent: boolean, matchedValues: string[] }}
 */
export function detectSecrets(rawLine) {
  const { text, changes } = applyRedactions(rawLine);
  if (text === String(rawLine ?? '') || !changes.length) {
    return { kinds: [], severity: null, valuePresent: false, matchedValues: [] };
  }
  const kinds = [...new Set(changes.map((c) => c.kind))];
  const hasRed = changes.some((c) => c.severity === 'RED');
  return {
    kinds,
    severity: hasRed ? 'RED' : 'AMBER',
    valuePresent: hasRed,
    matchedValues: changes.map((c) => c.sample),
  };
}

/**
 * @param {string} rawLine
 * @returns {{ path: string, lines: string, logger: string, note?: string }|null}
 */
export function resolveProductSource(rawLine) {
  for (const entry of PRODUCT_LOG_SOURCES) {
    if (entry.match.test(rawLine)) {
      return {
        path: entry.path,
        lines: '',
        logger: entry.logger,
        note: entry.note,
      };
    }
  }
  const m = rawLine.match(/\s([a-z](?:\.[a-zA-Z0-9]+){2,})\s+:\s/);
  return m ? { path: 'unknown', lines: '', logger: m[1] } : null;
}

/**
 * @param {string} rawLine
 * @returns {string|null}
 */
export function extractLogger(rawLine) {
  const matches = [
    ...String(rawLine).matchAll(/\]\s+([a-zA-Z][a-zA-Z0-9_.$]*)\s{2,}:\s/g),
  ];
  if (!matches.length) return null;
  return matches[matches.length - 1][1];
}

/**
 * Signature for allowlist matching / dedup (timestamps, threads, uuids collapsed).
 *
 * @param {string} line
 * @returns {string}
 */
export function signature(line) {
  let s = sanitize(line.trim());
  s = s.replace(/\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:\.\d+)?Z?/g, '<TS>');
  s = s.replace(/\b\d{2}:\d{2}:\d{2}(?:\.\d+)?\b/g, '<TIME>');
  // Collapse Spring thread names so one statement → one finding (not one per exec-N).
  // Include left-truncated forms (e.g. [io-9080-exec-10] from [nio-9080-exec-10]).
  s = s.replace(
    /\[\s*(?:main|scheduling-\d+|Thread-\d+|task-\d+|[^\]]*exec-\d+)\s*\]/gi,
    '[THREAD]',
  );
  // UUIDs already become <UUID> in sanitize; keep a pass for already-sanitized inputs.
  s = s.replace(new RegExp(CANONICAL_UUID_SOURCE, 'gi'), '<UUID>');
  s = s.replace(/\b\d{5,}\b/g, '<N>');
  s = s.replace(/\s+/g, ' ');
  return s.slice(0, 240);
}

/**
 * Validate allowlist regex: must be full ^…$ and must not use ^.* pseudo-anchors.
 *
 * @param {string} pattern
 * @returns {void}
 * @throws {Error}
 */
export function assertAllowlistRegexAnchored(pattern) {
  if (!pattern.startsWith('^') || !pattern.endsWith('$')) {
    throw new Error(
      `Allowlist regex must be fully anchored with ^…$ (got: ${pattern})`,
    );
  }
  if (/^\^\.\*/.test(pattern)) {
    throw new Error(
      `Allowlist regex rejects ^.* pseudo-anchors; anchor to a real prefix (got: ${pattern})`,
    );
  }
}

/**
 * Reject unknown allowlist phase names (silent inert entries are a footgun).
 *
 * @param {string} phase
 * @returns {void}
 * @throws {Error}
 */
export function assertKnownAllowlistPhase(phase) {
  if (!KNOWN_ALLOWLIST_PHASES.has(phase)) {
    throw new Error(
      `Allowlist unknown phase "${phase}" (blocking). Known: ${[...KNOWN_ALLOWLIST_PHASES].join(', ')}`,
    );
  }
}

/** docker logs --timestamps prefix: 2026-10-09T20:38:19.219626050Z<space> */
const DOCKER_TS_PREFIX_RE =
  /^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z)\s+(.*)$/s;

/** Spring Boot ISO timestamp at line start (after optional docker prefix). */
const SPRING_TS_RE =
  /^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z)\b/;

/**
 * Strip `docker logs --timestamps` prefix; return body + parsed emission time.
 *
 * @param {string} rawLine
 * @returns {{ body: string, emittedAt: Date|null }}
 */
export function splitDockerLogLine(rawLine) {
  const line = String(rawLine ?? '');
  const m = DOCKER_TS_PREFIX_RE.exec(line);
  if (m) {
    const emittedAt = parseIsoDate(m[1]);
    return { body: m[2], emittedAt };
  }
  const spring = SPRING_TS_RE.exec(line.trim());
  if (spring) {
    return { body: line, emittedAt: parseIsoDate(spring[1]) };
  }
  return { body: line, emittedAt: null };
}

/**
 * Emission timestamp for allowlist windows: docker prefix, else Spring ISO in body.
 *
 * @param {string} rawLine
 * @returns {Date|null}
 */
export function parseLogTimestamp(rawLine) {
  return splitDockerLogLine(rawLine).emittedAt;
}

/**
 * @param {string} iso
 * @returns {Date|null}
 */
export function parseIsoDate(iso) {
  if (!iso) return null;
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? null : d;
}

/**
 * Load phase-windows.tsv: phase\\tstart_iso\\tend_iso
 *
 * @param {string} text
 * @returns {Map<string, { start: Date, end: Date }>}
 */
export function parsePhaseWindows(text) {
  /** @type {Map<string, { start: Date, end: Date }>} */
  const map = new Map();
  for (const line of String(text ?? '').split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const [phase, startIso, endIso] = trimmed.split('\t').map((s) => s.trim());
    if (!phase || !startIso || !endIso) continue;
    const start = parseIsoDate(startIso);
    const end = parseIsoDate(endIso);
    if (!start || !end) continue;
    map.set(phase, { start, end });
  }
  return map;
}

/**
 * True when emittedAt falls inside the union of named phase windows.
 * Phase `*` always matches. Without a windows map, scoped phases fail closed.
 *
 * @param {Date|null|undefined} emittedAt
 * @param {string[]} phaseNames
 * @param {Map<string, { start: Date, end: Date }>|null|undefined} windows
 * @returns {boolean}
 */
export function isEmittedInPhaseWindows(emittedAt, phaseNames, windows) {
  const phases = phaseNames || [];
  if (!phases.length) return false;
  if (phases.includes('*')) return true;
  if (!windows || windows.size === 0) {
    return false;
  }
  if (!emittedAt || Number.isNaN(emittedAt.getTime())) return false;
  const t = emittedAt.getTime();
  for (const name of phases) {
    const w = windows.get(name);
    if (!w) continue;
    if (t >= w.start.getTime() && t <= w.end.getTime()) return true;
  }
  return false;
}

/**
 * @param {string} entryService
 * @param {string} serviceName
 * @returns {boolean}
 */
export function serviceNameMatches(entryService, serviceName) {
  if (entryService === '*') return true;
  const svcPat = entryService.endsWith('*')
    ? entryService.slice(0, -1)
    : entryService;
  return String(serviceName || '').includes(svcPat);
}

/**
 * #750 bootstrap enrollment channel — allowlist by emission-time phase window.
 * Entries must declare kind=secret-channel. Recovery codes never match.
 *
 * @param {{ kinds?: string[], logger?: string|null, service?: string, preview?: string, emittedAt?: Date|null }} hit
 * @param {Array<{ hygieneBad?: boolean, re?: RegExp|null, kind?: string|null, service: string, phases: string[] }>} allowlist
 * @param {Map<string, { start: Date, end: Date }>|null|undefined} windows
 * @returns {boolean}
 */
export function isSecretChannelAllowlisted(hit, allowlist, windows) {
  if ((hit.kinds || []).includes('recovery-code')) return false;
  const logger = hit.logger || '';
  if (!/AdminBootstrapService/i.test(logger)) return false;
  const emittedAt =
    hit.emittedAt instanceof Date
      ? hit.emittedAt
      : parseIsoDate(hit.emittedAt == null ? '' : String(hit.emittedAt));
  // Subject starts with logger so allowlist regex can ^anchor without ^.*
  const subject = `${logger} ${signature(hit.preview || '')}`;
  for (const entry of allowlist || []) {
    if (entry.hygieneBad || !entry.re || entry.kind !== 'secret-channel') continue;
    if (!serviceNameMatches(entry.service, hit.service || '')) continue;
    if (!isEmittedInPhaseWindows(emittedAt, entry.phases, windows)) {
      continue;
    }
    if (entry.re.test(subject)) return true;
  }
  return false;
}
