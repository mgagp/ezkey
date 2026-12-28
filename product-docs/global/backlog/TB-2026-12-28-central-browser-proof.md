# Lab A · Who receives the web session?

## Metadata

- **ID:** `TB-2026-12-28-central-browser-proof`
- **Status:** `draft` · design for review, no implementation or approved wire contract
- **Related idea:** [Browser proof at sign-in and decision frame](ideas/I-2026-12-25-browser-proof-lab.md#decision-frame)
- **Lane:** A · program · P3
- **GitHub issue:** `#2005` · [review and decision](https://github.com/mgagp/ezkey/issues/2005)
- **Created at:** `2026-12-28`
- **Updated at:** `2026-12-28`
- **Captured by:** Codex with Marc

## Decision for review

Let Ezkey verify the browser signature in the Authentication API and combine the
result with mobile approval in Core. Let each application issue its own session.
The application already knows which browser started its login. Ezkey already
knows the enrollment and the attempt. **One fresh attempt per local flow** joins
those two decisions without giving the extension an integration API key or
requiring every integrator to maintain a browser key directory.

Imagine two profiles. Alice approves the code for B on her genuine phone while
sitting at paired profile A. B can have the correct login cookie and a genuine
mobile approval. B lacks the key. A has the key but its extension will only sign a
fresh challenge obtained by starting A's own login. The proposed test succeeds if
neither profile gets a new session from B's attempt.

```mermaid
sequenceDiagram
    participant B as Unpaired B
    participant S as Session issuer
    participant E as Ezkey Core
    participant M as Enrolled device
    participant A as Paired A
    B->>S: Start flow B
    S->>E: Create attempt B
    E-->>S: Code or QR B and challenge B
    S-->>B: Login response for B
    B-->>M: User sees relayed code or QR B
    M->>E: Genuine approval of B
    A->>S: A toolbar click starts a separate flow A
    Note over A,E: A can sign only its own fresh challenge A
    B->>S: Wait on flow B
    S->>E: Check attempt B
    E-->>S: No joint authorization for B
    S-->>B: No session
    Note over A,S: A has no approval for A either
```

### Scope and trust

- **Owner scope.** Minimal extension, Demo Login, Demo Device and Admin UI on
  Docker Clean Start. See [the walk](ideas/browser-proof-lab/extension-runbook.md).
  No separate vision locks. The [trusted setup](ideas/browser-proof-lab/first-pairing.md#first-lab-boundary)
  supplies the first key. Device-authorized pairing, invitations and remote operator
  confirmation are deferred. Loss of the profile can lock out a lab account.
- **Trusted components.** Healthy browser and extension, trusted install and
  operator, authentic TLS endpoints, intact application origin including its
  scripts and service workers, honest backend and issuer. Flow cookies and waiter
  secrets remain confidential. A signature authenticates a key's statement.
  The server cannot independently inspect a tab, detect a cloned profile or
  attest the binary that signed. No physical proximity, hardware protection,
  session theft protection or general phishing-resistance claim follows.
- **Policy.** In the isolated lab require proof for the whole dedicated Demo
  integration and the Admin passwordless surface, independently of whether a
  key exists. Pin the requirement at both the issuer and Ezkey. Missing key,
  unsupported client, stale configuration or missing evidence stops issuance.
  No request flag may weaken policy. Keep ordinary integrations unchanged.
  Do not offer an alternate session route for the protected account. Inventory
  recovery, bootstrap, bearer issuance and other login routes before enabling it.
  Stop the experiment if any can silently issue an equivalent session.
- **First key.** Use a host-local fixture after normal mobile enrollment, including
  for the first Global Admin. Generate one distinct P-256 key per profile,
  account and origin. Compare SHA-256 over the DER SubjectPublicKeyInfo bytes
  (all 64 hex digits) in the toolbar and the verifier's import preview. Confirm
  the target, activate once and close import. Reject duplicates or replacement.
  Only the public key enters Ezkey. No new public pairing endpoint in Lab A.

## Proposed recurring contract

| Who calls whom | Change for a protected target |
|---|---|
| Demo backend → Integration API · `POST /api/v1/auth-attempts` | Existing authenticated create, existing request. Add `browserChallenge` to 201. Use a single configured origin per integration. |
| Extension's tab → Demo Login · `POST /api/login` | Pass that field through on 200 alongside the current login, display data and flow cookie. Store one immutable login → attempt mapping. |
| Extension's tab → Admin API · `POST /api/v1/admin/auth/login` | Same additive field on the pending 200, including a random indistinguishable value for decoys. Admin uses its own configured origin, key and waiter secret. |
| Extension worker → Authentication API · **new** `POST /api/v1/auth-attempts/browser-proof` | JSON with only `browserChallenge` and `browserSignature`. One short request per login. No cookies, waiter secret, device proof token or integration credentials. |
| Enrolled device → Authentication API · `POST /api/v1/auth-attempts/pending` and `/respond` under the same prefix | Existing typed and scanned paths and [signed strings](../../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md) stay unchanged. Keep explicit approval for the baseline. |
| Demo backend → Integration API · `GET /api/v1/auth-attempts/{id}/wait` | Return 200 with `ACCEPTED` and top-level `browserProofVerified: true` only on joint success. An accepted device outcome without authorization yields a generic 403 with no attempt body. Keep ordinary pending, refusal, timeout and cancellation behavior. |
| Tab → Demo `POST /api/login/{loginId}/wait` or Admin `POST /api/v1/admin/auth/passwordless-wait` | No new inputs. Demo checks the positive marker server-side. Admin calls the same Core decision directly. Both enforce their own session conditions. |

The success marker distinguishes a protected result from an older server returning
plain `ACCEPTED`. The protected SDK path must demand the challenge at create **and**
the marker plus matching attempt ID on success. Reject a missing, malformed or
contradictory response. Never trust a marker from the page. No local signature
verification, extra key lookup, proof polling endpoint or reusable browser token.
A legacy application that ignores policy cannot be covered by this claim.

### One login, two independent proofs

```mermaid
sequenceDiagram
    actor U as Alice
    participant T as Isolated tab script
    participant X as Extension worker
    participant S as Demo Login
    participant I as Integration API
    participant C as Core
    participant H as Authentication API
    participant M as Demo Device
    U->>X: Click toolbar and confirm configured account
    X->>T: Start in this top-level HTTPS document
    T->>S: POST /api/login
    S->>I: Create attempt using server credentials
    I->>C: Bind fresh challenge to attempt
    C-->>I: Challenge and display data
    I-->>S: 201 created
    S-->>T: Flow cookie, loginId, challenge, code and QR
    T-->>X: Private result for this document and invocation
    X->>H: POST browser-proof with challenge and signature
    H->>C: Verify and record while pending
    H-->>X: 204 received, no authorization result
    X-->>T: Continue only in original document
    T-->>U: Display code or QR
    par Local wait
        T->>S: Wait with local flow binding
        S->>I: Wait for that attempt
    and Mobile decision
        U->>M: Select and approve this attempt
        M->>H: Existing signed response
        H->>C: Record mobile decision
    end
    I->>C: Evaluate both proofs and current eligibility
    C-->>I: Joint success
    I-->>S: ACCEPTED and browserProofVerified true
    S->>S: Check and consume local flow once
    S-->>T: Session cookie
```

The display order avoids a race during ordinary use. An independent caller can
always display a code or QR earlier. Server enforcement must work in either case.

```mermaid
sequenceDiagram
    participant T as Admin tab and extension
    participant A as Admin API
    participant C as Core
    participant H as Authentication API
    participant M as Enrolled device
    T->>A: POST login
    A->>C: Create protected admin attempt
    A-->>T: Challenge, waiter secret and display data
    T->>H: Worker submits browser proof only
    H->>C: Verify against admin key
    H-->>T: 204
    T->>A: Tab posts passwordless-wait with original waiter secret
    M->>H: Approve the admin attempt
    H->>C: Record decision
    A->>C: Recheck joint decision in issuance transaction
    alt Authorized and first consumer
        A->>A: Mark issued and issue session
        A-->>T: Admin session
    else Missing evidence or stale flow
        A-->>T: No cookie or bearer token
    end
```

## What is signed and what is stored

1. At protected create, Core generates 32 random bytes with a secure generator.
   Return canonical unpadded base64url (43 ASCII characters) only in the
   authenticated create result and the issuing app's login response over HTTPS.
   Never derive it from the two-digit selector. Keep it out of QR, URLs, caches
   and mobile payloads. Use a unique digest index and a unique attempt foreign
   key. A collision fails the insert and requires a fresh value.
2. Bind that digest immutably to the attempt, tenant, integration, subject and
   enrollment incarnation, configured application origin, policy version, public
   key generation and server deadline. Include admin identity and actual admin
   tenant even when MFA uses a system integration. Never repoint a challenge.
   The issuer binds the same attempt ID to exactly one new local flow and
   account incarnation before exposing the challenge. Never accept a supplied
   attempt ID to create or resume another login.
3. The extension selects its key using the configured account and **observed**
   top-level origin. Restrict the fixture to canonical ASCII HTTPS origins,
   lowercase DNS name, no trailing dot, default port omitted, exact non-default
   port included, no slash or path. Compare parsed origins for equality. Reject
   frames, redirects, document changes and ambiguous input. The Authentication
   API reconstructs the origin from storage. Neither HTTP Origin on the worker's
   request nor a string supplied by a page can identify the login tab.
4. Sign the UTF-8 bytes of the following three lines, with two LF bytes, no BOM
   and no final newline. Replace the last line with the exact encoded value.
   Use the observed application origin on line two, even when the API is on
   another host.

```text
EZKEY-BROWSER-LOGIN-V1
https://login.pme.example
<browserChallenge>
```

Use [Web Crypto ECDSA](https://www.w3.org/TR/webcrypto/#ecdsa) P-256 with
SHA-256 over those bytes. Send the 64 bytes of fixed-width big-endian
`r || s` as canonical unpadded base64url (86 characters). Verify in Java with
[`SHA256withECDSAinP1363Format`](https://docs.oracle.com/en/java/javase/25/docs/specs/security/standard-names.html).
Pin the algorithm and validate the public key at import. Do not take a public
key, origin, algorithm or identity from the proof body.

```http
POST /api/v1/auth-attempts/browser-proof HTTP/1.1
Content-Type: application/json

{"browserChallenge":"<43 characters>","browserSignature":"<86 characters>"}
```

The cryptographic link to the other fields relies on the immutable mapping.
The extension never signs a challenge from the DOM, a QR, a URL, clipboard,
an unsolicited message or a previous tab. A generic signing interface would
defeat the whole experiment, even with an accurate origin check.

**Format check, 2026-12-28.** Node 24.22.1 Web Crypto generated a non-extractable
P-256 private key and signed the text above with a fresh random challenge. Java
25.0.5.1 imported the SPKI public key, accepted the canonical message and rejected
the same signature after changing the host, port, final newline, line endings
or challenge individually. Repeat with the actual extension before relying on
browser interoperability. This check exercises only encoding and verification.

## Decision rules and failure behavior

| Event | Required effect |
|---|---|
| Proof arrives for a live pending attempt | Verify with the exact active key. Under a short transaction recheck the immutable binding, eligibility and deadline and record a receipt for that attempt once. Serialize against approval, cancellation and key changes. Retrying the same submission cannot extend time or create another grant. |
| Invalid signature, missing key, decoy, unknown or stale challenge | No receipt, no mutation of an existing receipt. Return the same empty 204 as for a committed proof. The worker learns only that processing finished. Preserve decoy shape and measure timing for distinguishability. Use equivalent bounded work on misses. |
| Malformed or oversized body, rate limit, outage | Bound JSON size and reject duplicate fields or invalid encoding (400, oversized 413). Limit per source before lookup (429), bound verification work and monitor aggregate failures. On unavailable storage return 503. No positive result on error. Retry a lost reply once with the same bytes within the original deadline. Otherwise cancel or expire. |
| Device accepts first | Preserve the signed mobile outcome. Freeze the lack of proof for this attempt. No late proof may upgrade a terminal decision. Start a new login. This trades a possible early-approval retry for a simple ordering rule. |
| Proof first, then device accepts | Recheck both records on the authenticated result path. Require matching scope, unexpired attempt, live policy and key generation and eligible parents. A browser receipt alone never creates a session. |
| Rejection, cancellation, timeout or replaced account | No new authorization. Invalidate outstanding evidence on cancellation or loss of eligibility. Enforce deadlines on use independently of cleanup. Purge transient proof records after expiry. Cancel wins if committed before consumption. An issued session has its own lifecycle. |

**Integration boundary.** Apply the joint check before constructing the wait DTO,
including its nested attempt and any device token. Keep the raw mobile outcome
for audit. Do not expose a second success path through cancel, alternate reads,
polling or SDK shortcuts. A protected caller consumes only the authenticated
joint wait result. Translate a failed check to a generic local sign-in failure.
Bind each wait, retry and cancel to the original local secret. In Demo Login
check the original login, cookie hash, live account generation and minimum of
the local and server deadlines inside the write lock before remembering a
browser or minting a cookie. Consume the flow once even with simultaneous waits.

Core can report the same valid result more than once to the owning backend.
The issuer enforces single consumption. Core's decision and Demo's SQLite commit
are separate transactions. A central revocation **after** the decision can race
local issuance. Fetch a fresh result for the pending flow, forbid cached reuse,
bound delivery time and recheck local validity at commit. If revocation must
win up to the local commit, stop and revisit the architecture with the owner.
Lab A cannot promise that stronger property.

**Admin boundary.** Keep waiter-secret and challenge checks. Inside
`issueSession`, recheck joint authorization under the same transaction as
`markSessionIssued`, before rotating credentials or issuing cookie or bearer.
Do not issue on a failed check or lost race. Preserve generic failures and
the decoy timing envelope. An Admin success response lost in transit cannot
authorize a second issue. Start over and inspect the first session.

**Operations.** Use short transactions around mutations. Never hold a database
connection for a browser gesture or long wait. Log only an internal correlation
ID, coarse outcome and duration. Sanitize caller-controlled values. No raw
challenges, fingerprints, signatures, codes, QR content, credentials or cookies
in logs, traces or evidence. Test both success and refusal with log capture.
Keep scope checks aligned with [lifecycle governance](../../../docs/LIFECYCLE_GOVERNANCE.md).

## Existing seams to verify before coding

Baseline `0edaf9a40`. Line numbers locate current behavior, not implemented proof support.

| Location | Why it matters |
|---|---|
| [Integration controller](../../../ezkey-integration-api/src/main/java/org/ezkey/integration/api/controller/IntegrationApiAuthAttemptController.java) lines 228, 444, 544 | Owns create, wait and cancel. Audit all serialized shapes. |
| [Core wait](../../../ezkey-core/src/main/java/org/ezkey/authattempt/service/AuthAttemptWaitService.java) lines 115, 246 and [wait DTO](../../../ezkey-core/src/main/java/org/ezkey/authattempt/dto/AuthAttemptWaitResponseDto.java) line 55 | An accepted outcome can persist past expiry. Check authorization separately before mapping either status or nested data. |
| [TypeScript SDK](../../../ezkey-sdk/javascript/src/integration-api.ts) line 158, [Demo flow](../../../ezkey-demo-login/src/server/login-flow.ts) lines 117, 158, 197 and [HTTP handler](../../../ezkey-demo-login/src/server/http.ts) line 182 | Extend parsing, enforce the positive marker, preserve the flow cookie and one local consumer. Keep Demo's bounded wait slices. |
| [Admin service](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthService.java) lines 358, 469, 524, 936 and [Admin login](../../../ezkey-admin-ui/src/pages/login.tsx) line 146 | Preserve the secret, decoy shape, one-time issuance and existing 408 retry behavior within the deadline. |
| [Core budgets](../../../ezkey-core/CONFIGURATION.md), [Caddy](../../../docker/caddy/Caddyfile) and [Auth API](../../../ezkey-auth-api/CONFIGURATION.md) | Recheck the 80 s wait slice, 90 s request budget and 95 s proxy timeout on the chosen route. Give the separate proof POST a short client timeout (candidate 5 s). Verify external HTTPS routing and limits from the actual host. |

### Interface and evidence gate

- **Keep** the typed selector, QR, explicit device decision and cancellation.
  **Adapt** both login screens to ask for the toolbar action and show the
  existing display data only after submission. **Hide** ordinary start and
  automatic approval for this baseline. A direct request must still fail closed.
  [Known-browser recognition](../../../docs/QR_SIGN_IN.md#limits-and-evidence)
  and matching IP never satisfy the proof requirement.
- Demo Device simulates the existing device exchange in a separate profile.
  Physical mobile, camera usability and Firefox support need separate evidence.
  Java and Dart SDKs and PAM have no protected browser flow in this experiment.
  Keep them off protected integrations and prove no downgrade for older clients.
- Future contract work covers OpenAPI generation, TypeScript SDK and UI
  regeneration, Bruno `auth-attempts-auth`, `auth-attempts-integration-api`,
  `authentication-login-admin`, `auth-attempts-scanned` and a review of
  `auth-attempts-admin` for alternate reads. Exercise both correct and incorrect
  origin bytes, signature encodings, races, decoys and log redaction.
- Run the [local walk and refusal matrix](ideas/browser-proof-lab/extension-runbook.md#evidence-to-collect)
  on a fresh isolated stack. Record browser and host versions, operator steps,
  added latency, actual session counts and both profiles' identity checks.
  Require zero unauthorized sessions and at most one authorized session per
  flow. Count a normal successful login only if exactly one session is observed.
- **Rollback.** Stop the isolated stack, revoke test sessions and discard test
  keys and fixtures. Never silently flip protected accounts to ordinary login.
  Keep the public alpha untouched.

## Decision after review

Compare against WebAuthn used solely for the browser assertion. Both designs
need trusted registration, challenge binding and control of the local flow.
WebAuthn supplies browser-enforced RP scope and origin data. Here the extension,
its updates and two small login adapters carry much of that responsibility.
See [WebAuthn verification](https://www.w3.org/TR/webauthn-3/#sctn-verifying-assertion)
and [NIST verifier name binding](https://pages.nist.gov/800-63-4/sp800-63b.html#phish).

Before G1, obtain an independent critical review from another model family and
the maintainer's decision on ordering, revocation timing, origin configuration,
alternate issuance and installation effort. Stop if a page can choose the signed
challenge, a weaker path issues a session, or keeping the extension trustworthy
costs more than the narrow benefit justifies. No gate or stack walk has run.
