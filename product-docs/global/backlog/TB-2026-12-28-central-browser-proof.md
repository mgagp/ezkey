# Lab A · Who receives the web session?

## Metadata

- **ID:** `TB-2026-12-28-central-browser-proof`
- **Status:** `draft` · [review decisions complete](#remaining-review), G1 open, no implementation or approved wire contract
- **Related idea:** [Browser proof at sign-in and decision frame](ideas/I-2026-12-25-browser-proof-lab.md#decision-frame)
- **Lane:** A · program · P3
- **GitHub issue:** `#2005` · [review and decision](https://github.com/mgagp/ezkey/issues/2005)
- **Created at:** `2026-12-28`
- **Updated at:** `2027-01-02`
- **Captured by:** Codex with Marc

## Vision lock trace

The [idea's decision frame](ideas/I-2026-12-25-browser-proof-lab.md#decision-frame)
is the source of the owner decisions, accepted risks, delegation and stop conditions.
This mapping carries them into the brief. G1 remains open.

| Owner decision | Where it applies | Evidence or deferral |
|---|---|---|
| Minimal extension and controlled first key | [Scope and trust](#scope-and-trust) | [Local comparison](ideas/browser-proof-lab/first-pairing.md#first-lab-boundary) before sign-in. Remote operator or device-assisted pairing needs its own trust analysis. |
| Clean Start with Demo Login, Demo Device and Admin UI | [Interface and evidence gate](#interface-and-evidence-gate) | Use separate profiles and both issuer counts. Physical mobile and store distribution are outside this experiment. |
| F1 · B2, central verification, local session | [Transport](#browser-proof-transport) and [contract](#proposed-recurring-contract) | One signature per attempt. Present it on every protected wait. B1 would require another design decision. |
| F2 · Opt-in, recovery without ordinary access | [Admin recovery](#admin-recovery-and-first-access) | Include the first Global Admin. A missing eligible profile can block access. |
| F3 · Keep the key, suspend authorization | [Phone replacement](#phone-replacement) | [Test both lifecycles](ideas/browser-proof-lab/extension-runbook.md#phone-replacement-walk) before reconsidering independent lifetimes. |
| F4 · H1 then H2 with mkcert and one Caddy | [Trusted local HTTPS](#trusted-local-https) | Keep the dedicated lab CA outside Docker. Confirm workstation trust scope and exact origins before installation. H3 is independent. |
| F5 · Keep each application's cadence and one authorization rule | [Wait renewal](#wait-renewal) | [Count requests and sessions](ideas/browser-proof-lab/extension-runbook.md#wait-renewal-and-session-issuance). No new gesture, attempt or deadline on renewal. |
| F6 · Option C, local guidance and private server reasons | [Sign-in feedback](#sign-in-feedback) | [Test what Alice does next](ideas/browser-proof-lab/extension-runbook.md#sign-in-feedback-walk) after a confirmed refusal and after a lost response. |
| F7 · Lab only | [Promotion decision](ideas/I-2026-12-25-browser-proof-lab.md#promotion-notes) | An optional supported mode requires a separate ADR based on measured results and approved by Marc. |
| F8 · Scope logging fixes and protect H2 bootstrap | [Logging and bootstrap](#logging-and-bootstrap) | [Capture actual output](ideas/browser-proof-lab/extension-runbook.md#logging-checks) from startup. Keep ordinary Clean Start unchanged and preserve automated enrollment in H2. |
| F9 · B, cancellation until atomic consumption | [Cancellation and session issuance](#cancellation-and-session-issuance) | [Test both orderings](ideas/browser-proof-lab/extension-runbook.md#cancellation-walk) at each issuer, including a lost reply. A confirmed cancellation excludes issuance even after phone approval. |
| F10 · B, compare before building | [WebAuthn comparison](#webauthn-comparison) | Only the extension enters Lab A. Revisit the comparison with [H2 evidence](ideas/browser-proof-lab/extension-runbook.md#comparison-after-h2) before proposing any second experiment. |

## Browser proof transport

**Marc chose B2 for Lab A on 2026-12-30** ([review F1](../hygiene/critical-review/2026-12-28-issue2005-browser-proof.md#decisions),
[#2005](https://github.com/mgagp/ezkey/issues/2005)). The extension signs once.
Every protected wait carries that proof through the application that will issue
the session. Core verifies it for that request and checks the mobile decision
on the same attempt. The issuer alone can consume the local flow, once.

| Option | What the issuer and Core would do | Decision |
|---|---|---|
| A · direct submission | The extension sends a signature directly to the Authentication API. Core stores a receipt. | Set aside. This keeps the signature out of the app but adds a public route and a separate submission to correlate. |
| B1 · separate deposit | The issuer checks the local flow and forwards proof once over an authenticated route. Later waits rely on a stored receipt. | Reserve for a design review if repeated verification proves costly or verification must precede the mobile prompt. It requires receipt expiry, retry and invalidation rules. |
| B2 · proof on every wait | The issuer checks the flow on every wait. Core verifies the supplied proof each time. | Selected. No separate deposit or durable proof receipt. The app now handles sensitive proof data on every slice. |

**B1 is a design alternative only.** Plan only B2 for Lab A. Never switch
to B1, ordinary wait or mobile-only authorization on failure. A change of
transport needs a new decision. The Authentication API still serves the phone.
Future device-assisted pairing remains a separate question.

**One fresh attempt per local flow** lets the SDK carry the proof without
distributing a browser key directory or giving the extension integration
credentials. Presenting two values together cannot establish physical
co-location. The design depends on trusted challenge provenance, an immutable
mapping to the initiating flow and secrecy of both the proof and the flow binding.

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
    Note over E,A: A can sign only its own fresh challenge A
    B->>S: Wait on flow B with an unpaired signature
    S->>E: Check that proof against attempt B
    E-->>S: No joint authorization for B
    S-->>B: No session
    Note over S,A: A has no approval for A either
```

### Scope and trust

- **Owner scope.** Minimal extension, Demo Login, Demo Device and Admin UI on
  Docker Clean Start. See [the walk](ideas/browser-proof-lab/extension-runbook.md).
  The [trusted setup](ideas/browser-proof-lab/first-pairing.md#first-lab-boundary)
  supplies the first key. Device-authorized pairing, invitations and remote operator
  confirmation are deferred. Loss of the profile can lock out a lab account.
- **Trusted components.** Healthy browser and extension, trusted install and
  operator, authentic TLS endpoints, intact application origin including its
  scripts and service workers, honest backend and issuer. Flow cookies and waiter
  secrets remain confidential. A signature authenticates a key's statement.
  The server cannot independently inspect a tab, detect a cloned profile or
  attest the binary that signed. No physical proximity, hardware protection,
  session theft protection or general phishing-resistance claim follows.
- **Policy.** Opt in at stack setup. Require proof for the dedicated Demo
  integration and the Admin passwordless surface in the protected run,
  independently of whether a key exists. Pin the requirement at both the issuer
  and Ezkey before allowing sign-in. Missing key,
  unsupported client, stale configuration or missing evidence stops issuance.
  No request flag may weaken policy. Keep ordinary integrations unchanged.
  Stop the experiment if any alternate route can silently issue an equivalent session.
- **First key.** Use a host-local fixture after normal mobile enrollment, including
  for the first Global Admin. Generate one distinct P-256 key per profile,
  account and origin. Compare SHA-256 over the DER SubjectPublicKeyInfo bytes
  (all 64 hex digits) in the toolbar and the verifier's import preview. Confirm
  the target, activate once and close import. Reject duplicates or replacement.
  Only the public key enters Ezkey. No new public pairing endpoint in Lab A.

## Admin recovery and first access

**F2 · Marc, 2026-12-30, [#2005](https://github.com/mgagp/ezkey/issues/2005).**
Recovery can restore the mobile credential without the paired browser. It must
never grant ordinary Admin privileges or authorize a browser key. A successful
reset revokes the admin's existing session tokens. First activation, bootstrap,
recovery, reset and successful mobile verification each issue **zero** ordinary
sessions. For every protected Global or Tenant Admin, including the initial
Global Admin, start a fresh B2 login after setup or recovery. Enforce the same
decision for a session cookie and a bearer token.

| Operation | What it may authorize | Boundary to preserve |
|---|---|---|
| First activation or Docker bootstrap | Prepare the first mobile enrollment | Keep activation material scoped to setup. No privileged test account exception. |
| Recovery code → `RECOVERY` token | Reset only the eligible admin's own enrollment under existing checks | No paired browser required. Consume the token on successful reset. No ordinary API access, browser import or replacement. |
| Reset → mobile bind and verify | Establish the replacement mobile credential | Invalidate pre-reset attempts for session issuance, including approvals still in flight. Never carry an old wait into the new credential lifetime. |
| Fresh protected login | One ordinary `SESSION` after both proofs and local consumption | A missing eligible profile can leave the admin locked out. After replacement, enforce [F3](#phone-replacement) first. |

**Progressive adoption.** Leave ordinary Clean Start and existing functional
and elective test runs outside the experiment by default. Select an isolated
protected run before creating attempts. Use the default Docker enrollment path,
then supervised local pairing, then B2. The optional Maven token bootstrap
also performs a login. Keep it outside the protected run until it can supply
B2. Never accept a pre-issued token, a special username or a test switch as
proof. If protected setup cannot complete, stop that run.

**Implementation follow-up.** Recheck callers of `authenticateAfterMfa` before
removing the unused session issuer in the Admin change. If a caller exists,
review its authority before proceeding. The [review note](../hygiene/critical-review/2026-12-28-issue2005-browser-proof.md#follow-ups)
records the source evidence. Extend Bruno `authentication-login-admin`,
`admin-provisioning-admin`, `enrollments-admin` and `enrollments-auth` with
the [Admin walk](ideas/browser-proof-lab/extension-runbook.md#admin-recovery-walk).

## Phone replacement

**F3 · Marc chose [option 3](ideas/browser-proof-lab/phone-replacement.md#option-3-in-lab-a)
on 2026-12-30 ([#2005](https://github.com/mgagp/ezkey/issues/2005)).** Keep the
browser key. Suspend authorization at mobile reset or revocation. A trusted local
operator must confirm the same key and target after replacement verification.
This preserves a healthy laptop's key without assuming account continuity.
Only attempts created after confirmation can use the new grant. Keep
independent key lifetimes open for later study. Run the [replacement walk](ideas/browser-proof-lab/extension-runbook.md#phone-replacement-walk)
for both Admin and Demo. The [Demo commit window](#decision-rules-and-failure-behavior)
still limits what Core can guarantee about a result already delivered.

## Proposed recurring contract

| Who calls whom | Change for a protected target |
|---|---|
| Demo backend → Integration API · `POST /api/v1/auth-attempts` | Existing authenticated create, existing request. Add `browserChallenge` to 201. Use a single configured origin per integration. |
| Extension's tab → Demo Login · `POST /api/login` | Pass that field through on 200 alongside the current login, display data and flow cookie. Store one immutable login → attempt mapping. |
| Extension's tab → Admin API · `POST /api/v1/admin/auth/login` | Same additive field on the pending 200, including a random indistinguishable value for decoys. Admin uses its own configured origin, key and waiter secret. |
| Isolated script → Demo Login · `POST /api/login/{loginId}/wait` | Send `browserChallenge` and `browserSignature` in the body on every slice. Demo checks the flow cookie and resolves the attempt from its own mapping. |
| Demo backend → Integration API · proposed `POST /api/v1/auth-attempts/{id}/wait` | Authenticate the integration, check attempt ownership and carry the same pair alongside the wait settings. Only a joint success may return `ACCEPTED` and top-level `browserProofVerified: true`. The local cookie stays with Demo. |
| Isolated script → Admin API · `POST /api/v1/admin/auth/passwordless-wait` | Add the same pair to the current attempt ID, selector and waiter secret on each slice. Verify the local capability and use Core directly. Keep the Admin secret inside this exchange. |
| Enrolled device → Authentication API · `POST /api/v1/auth-attempts/pending` and `/respond` under the same prefix | Existing typed and scanned paths and [signed strings](../../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md) stay unchanged. Keep explicit approval for the baseline. |
| Integration API · existing `GET /api/v1/auth-attempts/{id}/wait` | Keep ordinary integrations unchanged. Refuse this route for protected attempts before mapping the outcome, including when the device already approved. |

These paths and fields are proposed for review. POST keeps the proof out of
URLs and avoids relying on a GET body ([RFC 9110 §9.3.1](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.3.1)).
[F6](#sign-in-feedback) settles how to handle failure. Exact wire codes and
localized wording remain design details. A protected failure
must not return an accepted attempt, a device token or an authorization marker.

The protected SDK must require the challenge at create. On success it checks the
authenticated response for `ACCEPTED`, completion, the expected nested attempt ID
and the positive marker. Reject missing or contradictory evidence, including a
plain `ACCEPTED` from an older server. A page cannot assert verification.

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
    T-->>X: Challenge from this document and invocation
    X-->>T: Sign once and return only to the initiating script
    par Protected wait
        loop One request per wait slice
            T->>S: POST wait with flow cookie, challenge and signature
            S->>S: Check flow and resolve attempt
            S->>I: Authenticated POST wait for that attempt with proof
            I->>C: Verify proof for this request and await device
            opt Still pending at slice boundary
                C-->>I: No decision yet
                I-->>S: Pending
                S-->>T: Renew within original deadline
            end
        end
    and Mobile decision
        T-->>U: Display code or QR
        U->>M: Select and approve this attempt
        M->>H: Existing signed response
        H->>C: Record mobile decision
    end
    I->>C: Check final request, mobile decision and live eligibility
    C-->>I: Joint success
    I-->>S: ACCEPTED and browserProofVerified true
    S->>S: Check and consume local flow once
    S-->>T: Session cookie
```

The happy path shows a single signature even across several wait slices. The
screen can present the selector while the first wait is in flight. B2 does not
promise that Core verifies the browser before the device sees the request.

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
    T->>T: Sign origin and login challenge once
    T->>A: POST passwordless-wait with selector, secret and proof
    A->>C: Check proof after validating the waiter
    opt Wait slice ends while still live
        A-->>T: Retryable slice timeout
        T->>A: Renew same wait with same secret and proof
        A->>C: Verify proof again for this request
    end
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
2. Bind that digest immutably to the attempt, tenant, integration, subject,
   enrollment and mobile credential lifetime, configured application origin,
   policy version, browser key generation, current authorization and server
   deadline. Include admin identity and actual admin tenant even when MFA uses
   a system integration. Never repoint a challenge.
   The issuer binds the same attempt ID to exactly one new local flow and
   account incarnation before exposing the challenge. Never accept a supplied
   attempt ID to create or resume another login.
3. The extension selects its key using the configured account and **observed**
   top-level origin. Restrict the fixture to canonical ASCII HTTPS origins,
   lowercase DNS name, no trailing dot, default port omitted, exact non-default
   port included, no slash or path. Compare parsed origins for equality. Reject
   frames, redirects, document changes and ambiguous input. Core reconstructs
   the expected origin from stored configuration. The HTTP origin of a backend
   request cannot identify the login tab.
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
POST /api/v1/auth-attempts/12345/wait HTTP/1.1
Content-Type: application/json

{"timeout":25,"polling":1,"browserChallenge":"<43 characters>","browserSignature":"<86 characters>"}
```

This Integration API example omits the normal authorization header. Core stores
the challenge digest. Each wait must therefore present the original challenge
as well as the signature. Core loads the attempt by its authorized ID, compares
the digest of the decoded challenge with that attempt's stored digest, then
verifies the signature over the canonical encoded challenge and expected origin.
The proof cannot select or change the attempt.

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
| Protected wait starts | Check the local binding and caller scope. Verify the proof against the active key once per request. Keep the result scoped to that request and key generation. Internal polling does not require another signature. |
| Mobile credential changes | Apply [F3](#phone-replacement). Recheck both the credential and the browser authorization that applied at attempt creation before granting access. A matching public key or enrollment ID alone cannot revive an attempt. |
| Slice ends while pending | Send the same pair again only for the same live flow. Verify anew. No deadline extension, cached authorization or second user gesture. Loss of the pair prevents renewal. Check any uncertain outcome before starting over. |
| Device accepts before or during a wait | Keep the signed mobile outcome. Either order can succeed only on a wait carrying a valid proof for the same attempt. Before authorizing, recheck deadline, scope, policy, key generation, eligible parents and cancellation. A previous wait cannot satisfy the proof requirement. |
| Missing, malformed, stale or invalid proof, unavailable verifier or rate limit | Fail closed. Bound work and request size, reject duplicate fields and invalid encodings. Preserve the decoy response and timing envelope. A failed request cannot alter another flow or yield any authorization. |
| Rejection, effective cancellation, expiry or account replacement | No new authorization. Check expiry even for stored approvals. Under [F9](#cancellation-and-session-issuance) a cancellation that wins at the issuer blocks every wait for that flow. |

**Integration boundary.** Apply the joint check before constructing the wait DTO,
including its nested attempt and any device token. Keep the raw mobile outcome
for audit. Do not expose a second success path through cancel, alternate reads,
polling or SDK shortcuts. A protected caller consumes only the authenticated
joint wait result. Keep server-side refusal reasons private. Distinguish
a confirmed end of the flow from an unknown issuance outcome.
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
authorize a second issue. Inspect the first session before starting over.

**Operations.** Use short transactions around mutations. Never hold a database
connection for a browser gesture or long wait. For new browser-proof events
log only an internal correlation
ID, coarse outcome and duration. Sanitize caller-controlled values. No raw
challenges, fingerprints, signatures, codes, QR content, credentials or cookies
in logs, traces or evidence. Test both success and refusal with log capture.
See the [bootstrap constraint](#logging-and-bootstrap) before claiming coverage.
Keep scope checks aligned with [lifecycle governance](../../../docs/LIFECYCLE_GOVERNANCE.md).

## Pre-existing conditions touched

**F5 · repository evidence at `a620ad7c3`.** Defaults can differ from the running
stack. The last column describes proposed checks for B2. No protected walk has run.

| Existing path and lines | Current behavior | Check for Lab A |
|---|---|---|
| [EzkeyCoreProperties.java:83–99](../../../ezkey-core/src/main/java/org/ezkey/config/EzkeyCoreProperties.java), [AuthAttemptService.java:457–522,636](../../../ezkey-core/src/main/java/org/ezkey/authattempt/service/AuthAttemptService.java) | 120 s default and maximum applied lifetime. Three live attempts per enrollment by default. | Use the returned `expiresAt` even on renewal. One login still occupies one attempt. |
| [AuthAttemptWaitService.java:131–186,227–236,332](../../../ezkey-core/src/main/java/org/ezkey/authattempt/service/AuthAttemptWaitService.java), [wait DTO:29–44](../../../ezkey-core/src/main/java/org/ezkey/authattempt/dto/AuthAttemptWaitResponseDto.java) | Short transactions per poll. Wait 1–300 s. Poll interval 1–60 s, bounded by the wait. `PENDING` and `READ` remain open until expiry. Final status can outlive expiry. | Polling never asks for a signature. Check the deadline again before exposing any joint result. |
| [Integration controller:228,444–504,544–563](../../../ezkey-integration-api/src/main/java/org/ezkey/integration/api/controller/IntegrationApiAuthAttemptController.java), [integration-api.ts:102,158–174,210–230](../../../ezkey-sdk/javascript/src/integration-api.ts) | GET defaults to 30 s / 2 s. Server caps the slice. SDK starts a 60 s timer and clears it before reading the body. | Check the protected POST, bounded body handling and strict response shape. Never request an 80 s slice through a 60 s client. |
| [login-flow.ts:66,158–216](../../../ezkey-demo-login/src/server/login-flow.ts), [http.ts:110,182–219](../../../ezkey-demo-login/src/server/http.ts), [login-page.tsx:36–42,95–121](../../../ezkey-demo-login/src/web/login-page.tsx) | Demo requests up to 25 s with 1 s polls. UI repeats on pending and shows read status. Flow cookie lasts 600 s. Pending map cap 1,000. | A cookie cannot extend the attempt. Check the deadline and consume once inside the SQLite write transaction. |
| [Admin wait factory:44–50,94–103](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthAttemptWaitRequestFactory.java), [AdminAuthService.java:358–415,466–495,524–538](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthService.java), [login.tsx:39,125–189,532–561](../../../ezkey-admin-ui/src/pages/login.tsx) | Poll every 2 s. Remaining time plus 15 s is capped by the request slice. UI counts down and can renew a 408 after ≥5 s while live. | Keep the waiter secret, decoy behavior and countdown. Scheduling slack grants no extra validity. One protected wait loop in the isolated script. |
| [AuthAttemptRepository.java:171–197,384–388](../../../ezkey-core/src/main/java/org/ezkey/authattempt/domain/repository/AuthAttemptRepository.java), [AuthAttemptPendingService.java:364–367](../../../ezkey-core/src/main/java/org/ezkey/authattempt/service/AuthAttemptPendingService.java) | Device retrieval sets `READ`. Response and cancellation use conditional writes. Admin marks session issuance only once. | Recheck eligibility at issuance. Enforce [F9](#cancellation-and-session-issuance) locally and keep the [Demo commit limit](#decision-rules-and-failure-behavior) explicit. |
| [Demo config:53](../../../ezkey-demo-login/src/server/config.ts), [Integration limits:54–57](../../../ezkey-integration-api/CONFIGURATION.md), [Admin limits:172–180,253–254](../../../ezkey-admin-api/CONFIGURATION.md) | Defaults per minute include 10 Demo starts per IP, 200 Integration waits/cancels per key and 10/20/100 Admin waits/cancels per IP+attempt/IP/process. Concurrent Admin waits cap at 10/IP and 100/process. | Count each renewal. Verify limits on protected routes and measure overlapping waits, refusals and decoys in a rate-limited run. |
| [Admin error mapping:39–55,76–80](../../../ezkey-admin-ui/src/lib/map-passwordless-wait-error.ts), [Demo mapping:250–263](../../../ezkey-demo-login/src/server/login-flow.ts) | Admin accepts a timeout type or status 408. Demo maps 403 to an integration mismatch. | Classify by typed outcome. Fail closed on missing evidence. Apply [F6](#sign-in-feedback) before choosing a user action. |
| [Admin:50–53](../../../ezkey-admin-api/config/application-docker.properties), [Integration:53–56](../../../ezkey-integration-api/config/application-docker.properties), [Auth dev:49–52](../../../ezkey-auth-api/config/application-docker-dev.properties), [Demo:6–18](../../../ezkey-demo-login/src/server/log.ts) | Docker Admin and Integration set Ezkey INFO, Spring Web and SQL bind WARN. Auth dev sets DEBUG, INFO and WARN respectively. Demo logs fields to standard streams. | Check effective levels with profile overrides. Capture all container output on success, refusal and malformed or oversized bodies (F8). |

### Wait renewal

**F5 · Marc, 2026-12-30, [#2005](https://github.com/mgagp/ezkey/issues/2005).**
One gesture signs one attempt. Core verifies the same proof on each protected
wait for that attempt. Internal polls require no proof exchange. The issuer
can consume a successful flow only once. The original deadline never moves.

Keep each application's existing wait duration and polling interval. One
shared 80 s slice could exhaust the SDK timer. A shared 25 s slice would
increase Admin renewals and proof checks without improving the session
binding. Keep the authorization rule common. Renew only on an expected
slice result for the live flow. On an ambiguous failure stop automatic
renewal and check whether the issuer already committed. See the
[90 s example](ideas/browser-proof-lab/extension-runbook.md#wait-renewal-and-session-issuance).
Revisit a distinct renewal response if the Admin timeout signal proves
ambiguous in the protected walk. Lab A adds no renewal endpoint or
response type beyond the [B2 proposal](#proposed-recurring-contract).

## Host

- [repo] [Caddyfile:45–86](../../../docker/caddy/Caddyfile) rewrites forwarded IPs. [Demo:89–96](../../../ezkey-demo-login/src/server/http.ts) can trust the first forwarded value. Prove the actual proxy chain and direct-port isolation live before GO.
- [repo] [Budget:53–59,95](../../../ezkey-core/src/main/java/org/ezkey/config/HttpRequestBudgetProperties.java) defaults to 80 s per slice within 90 s per request. Both API Caddy and [Admin UI Caddy:29](../../../ezkey-admin-ui/docker/Caddyfile) allow 95 s for upstream response headers. Check the actual H2 path. No Cloudflare or tunnel is assumed.
- [repo] [Clean Start:87–97](../../../ezkey-tests/clean-start.sh) normally selects permissive test profiles. Check active limits, ports, TLS and log levels on the [isolated stack](handoffs/HANDOFF-clean-start-local-https.md). Live evidence is pending.

## Interface and evidence gate

- **Keep** the typed selector, QR, explicit device decision and cancellation.
  **Adapt** both login screens to ask for the toolbar action and show the
  existing display data once the extension returns the signature. **Hide** ordinary start and
  automatic approval for this baseline. A direct request must still fail closed.
  [Known-browser recognition](../../../docs/QR_SIGN_IN.md#limits-and-evidence)
  and matching IP never satisfy the proof requirement.
- Demo Device simulates the existing device exchange in a separate profile.
  Physical mobile, camera usability and Firefox support need separate evidence.
  Java and Dart SDKs and PAM have no protected browser flow in this experiment.
  Keep them off protected integrations and prove no downgrade for older clients.
- Future contract work covers OpenAPI generation, TypeScript SDK and UI
  regeneration, the [F2 checks](#admin-recovery-and-first-access),
  Bruno `auth-attempts-auth`, `auth-attempts-integration-api`,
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

## Sign-in feedback

**F6 · Marc chose option C on 2026-12-31 ([#2005](https://github.com/mgagp/ezkey/issues/2005)).**
Alice approves on her phone and her browser shows no confirmation. The phone
knows its own decision. Only the issuer can establish whether this flow
created a session. Give Alice the next action supported by the evidence.

| Option | What Alice learns | Cost or risk |
|---|---|---|
| A · One generic failure everywhere | Sign-in failed. | She can approve repeatedly in a profile that has no usable key. A lost response may hide a successful login. |
| B · Specific server response such as `browser-proof-missing` | A precise reason if the server can establish it. | More public error states. A flow cookie or waiter secret identifies an initiator who can still be anonymous. Revealing key or account eligibility could distinguish Admin decoys. |
| **C · Selected. Explain local facts and give a safe next action** | The extension explains what it can observe. The application distinguishes refusal from uncertainty without naming a server-side cause. | Some failures need operator help. Test whether the action is clear before adding protocol detail. |

Apply [§4](../design-principles.md#where-to-stop). Check local configuration,
origin and key availability before starting. Show the selector or QR only
after local signing succeeds. The server may still refuse the proof. Retire
the displayed code on exit. A fresh start never resubmits a refused attempt.
An ordinary [wait renewal](#wait-renewal) stays silent.

- **Confirmed refusal.** When the issuer establishes that the flow ended
  without a session, discard it. If Alice wants to continue, she starts a
  fresh login. Never resubmit the old proof or ask her to approve it again.
- **Uncertain outcome.** A lost response or a competing wait can leave
  issuance unknown. Stop automatic renewal. Offer a session check. A failed
  request alone says nothing about another wait that may have committed.
  If still uncertain, refer Alice to the operator. Never report a refusal,
  start another attempt automatically or request a second approval.

For a protected Demo wait, [today's 403 mapping](../../../ezkey-demo-login/src/server/login-flow.ts)
would tell Alice [her device belongs to another application](../../../ezkey-demo-login/src/web/i18n.ts).
HTTP status alone cannot establish that. Keep the existing diagnosis only
for a confirmed mismatch. Classify trusted structured outcomes at the issuer,
never by message text. Keep unrecognized outcomes inconclusive. Avoid exposing
raw problem details or internal reason codes on the screen.

For Admin, preserve the [decoy contract](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminLoginDecoy.java)
across status, body, timing and subsequent waits. A quick proof refusal only
for a real username would break that contract even with identical copy.
Compare [OWASP authentication responses](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html#authentication-responses)
and [RFC 9457 §5](https://www.rfc-editor.org/rfc/rfc9457.html#section-5).
Keep diagnostics with the operator under [the logging rules](#decision-rules-and-failure-behavior).
Try the [feedback walk](ideas/browser-proof-lab/extension-runbook.md#sign-in-feedback-walk)
before adding a public error code, permission or endpoint.

## Cancellation and session issuance

**F9 · Marc chose B on 2026-12-31 (#2005).** Alice approves on her phone,
then clicks Cancel while the browser still shows a countdown. If the issuer
accepts her cancellation before it consumes that flow, no session can follow.
If issuance commits first, cancellation cannot undo it. Delivery of the
response to the browser may come later.

**Current behavior at `ae39d4de8`.** The [Admin UI](../../../ezkey-admin-ui/src/pages/login.tsx)
stops waiting and sends a best-effort cancel. [AdminAuthService:748–784](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthService.java)
treats a final attempt as success. The [controller](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/controller/AdminAuthController.java)
can therefore return 204 after approval. The [repository:181–197,384–388](../../../ezkey-core/src/main/java/org/ezkey/authattempt/domain/repository/AuthAttemptRepository.java)
expires only pending or read attempts. Its separate issuance update checks
whether a session was already issued. An accepted attempt can still win.

[Demo Login:192–201,220–232](../../../ezkey-demo-login/src/server/login-flow.ts)
removes the bound flow from memory before contacting Ezkey. The final
[local transaction](../../../ezkey-demo-login/src/server/http.ts) must still
consume that same entry. In this single-process design, local cancellation
can therefore win even after mobile approval. That tells us nothing about
the order of events in a different application.

| Choice | Consequence for Alice | Cost |
|---|---|---|
| A · End the guarantee at the phone decision | After approval she can only stop waiting. A session may follow. | Keeps Admin behavior. Requires clear feedback and accepts different outcomes across applications. |
| B · Let the issuer decide until it consumes the flow | If cancellation wins locally, no session can follow for that flow, even after approval. Once issuance commits, use normal sign-out. | Keep Demo's local check. Admin needs a durable cancellation decision mutually exclusive with issuance. |
| C · Also revoke a session already issued | Requires identifying and revoking exactly that session. Earlier use remains possible. | Adds revocation authority, correlation and recovery for lost responses. |

**Lab A rule.** Keep the mobile decision for audit.
Use the existing flow binding for cancellation. At each issuer, serialize
cancellation and consumption for the same flow. Once either wins, duplicate
requests and renewed waits cannot change the outcome. In Admin, make the
two writes mutually exclusive and commit consumption with session creation.
Check the result of the conditional write before token rotation. In Demo, keep
consumption inside the synchronous write before remembering a browser.
This local guarantee does not extend the [Core revocation window](#decision-rules-and-failure-behavior).

Stop local renewals on Cancel. A click, a closed tab or today's Admin 204
alone cannot establish that issuance was prevented. Only confirm cancellation
when the issuer can guarantee it. Otherwise follow [F6](#sign-in-feedback)
and preserve decoy behavior. Never silently revoke a different session.
The storage and response contract remain open. Exercise [both orderings](ideas/browser-proof-lab/extension-runbook.md#cancellation-walk)
before claiming the implementation meets this rule.

## Logging and bootstrap

**F8 · Scope agreed with Marc on 2026-12-31 (#2005).** Implementation and
runtime evidence remain pending. At `6095ef5ca`, the [Admin controller](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/controller/AdminAuthController.java)
sanitizes the username for its own login and recovery messages. The original
value still reaches [AdminAuthService](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminAuthService.java)
(196, 235) and [AdminRecoveryService](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminRecoveryService.java)
(189, 214, 229, 253, 271). Both write it to application logs. The existing
[controller test](../../../ezkey-admin-api/src/test/java/org/ezkey/admin/controller/AdminAuthControllerLoggingTest.java)
captures the controller logger. The [service challenge test](../../../ezkey-admin-api/src/test/java/org/ezkey/admin/service/AdminAuthServiceChallengeLoggingTest.java)
checks the challenge. Neither establishes safe username handling in both services.

**Application logs.** In the Admin change remove redundant username fields on
the touched paths. Route any necessary caller-controlled text through
[LogSanitizer](../../../ezkey-core/src/main/java/org/ezkey/util/LogSanitizer.java)
at the logging call. It neutralizes control characters and leaves ordinary
names readable. Omit secrets entirely, even at DEBUG. Preserve identity lookup,
structured audit semantics and F6 responses. In the protected [Demo error path](../../../ezkey-demo-login/src/server/login-flow.ts)
use a controlled outcome instead of copying exception text or upstream details.
Avoid a repository-wide rewrite.

**Separate H2 constraint.** [Compose](../../../docker/docker-compose.yml)
defaults to `FULL`. [Admin bootstrap](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminBootstrapService.java)
deliberately prints the initial enrollment token, challenge and QR, as required
by its [current test](../../../ezkey-admin-api/src/test/java/org/ezkey/admin/service/AdminBootstrapServiceLoggingTest.java).
The [two current modes](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/config/BootstrapCredentialsOutputMode.java)
keep recovery codes out of logs. `RECOVERY_PRIMARY` also omits the bind material
from the credentials file that [bootstrap-init](../../../docker/bootstrap-init/bootstrap-init.sh)
needs to enroll Demo Device on an empty stack.

**What expires.** The [QR](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/QrCodePayloadService.java)
contains the enrollment proof token and Auth URL. The six-digit code travels
separately. Anyone reading the initial output sees both while setup is live.

| Step | What closes | What remains |
|---|---|---|
| [Bind](../../../ezkey-core/src/main/java/org/ezkey/enrollment/service/EnrollmentBindService.java) | The transition from `CREATED` to `BOUND` prevents a second bind. | The device receives the same token. Verification still needs the code. |
| [Verify](../../../ezkey-core/src/main/java/org/ezkey/enrollment/service/EnrollmentVerifyService.java) | Success records the device public key and moves from `BOUND` to `VERIFIED`. The old code cannot enroll another key on this record. | The token stays with the active enrollment. The state change does not erase copies of the code or rotate the token. |
| Later use | The original invitation cannot reopen this enrollment. | [Instance info](../../../ezkey-core/src/main/java/org/ezkey/enrollment/service/EnrollmentInstanceInfoService.java) accepts the active token for signed public branding. [Pending](../../../ezkey-core/src/main/java/org/ezkey/authattempt/service/AuthAttemptPendingService.java) uses it for lookup and separately requires a valid device signature. |

The printed values alone cannot sign as the verified device or grant an
Admin session. Removing a copy from a file cannot recall startup logs.
The [Admin redactor](../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/BootstrapCredentialsBindSecretRedactor.java)
checks on startup and on a schedule. It removes the token and code from
the bootstrap file at `BOUND` or `VERIFIED`, retaining recovery codes.
Demo Device keeps its own enrollment copy for later use.

**Protected H2 stack only.** Deliver the initial material to the
[F2](#admin-recovery-and-first-access) automation through the restricted
credentials file. Suppress token, code and QR at the console source from the
first startup message. Keep the file restricted after cleanup. Neither
existing mode alone achieves this. The implementation mechanism remains open.
Leave ordinary Clean Start unchanged. H1 can proceed independently. Require
[output checks](ideas/browser-proof-lab/extension-runbook.md#logging-checks)
before claiming H2 coverage.

## Trusted local HTTPS

**F4 · Marc chose H1 then H2 for Lab A on 2026-12-30
([#2005](https://github.com/mgagp/ezkey/issues/2005)).** H3 is independent.
This separates evidence about the signing document from evidence about the
whole login path without requiring a migration of unrelated test clients.
Neither milestone has been demonstrated.

**Foundation selected by Marc on 2026-12-31 (#2005).** Use
[mkcert](https://github.com/FiloSottile/mkcert) on the host with a dedicated
lab CA and one Caddy in the opt-in stack. Caddy serves the Admin UI files
and proxies the four public origins (Admin, Demo Login, Demo Device and
Auth). Keep each login's API on its own UI origin. This removes a proxy hop
and lets the same operator issue certificates for internal servers in H2
without running a CA service. The operator owns renewal and removal.

Keep the CA directory and signing key outside Git, Docker and disposable
stack state. Never mount that directory. Mount only each server's own leaf
certificate chain and matching key read-only. Give clients only the public
CA certificate. Verify the root fingerprint independently before import
and on every start. Stop on unexpected change. An empty database requires
new browser pairings while the approved CA remains stable.

Apply [§4](../design-principles.md#where-to-stop). A different site can have a valid
certificate too. If setup learns its target from that site's QR or page, TLS
can succeed for the wrong target. Choose the [expected service identity](https://www.rfc-editor.org/rfc/rfc9525.html#section-6.1)
independently. Agree on the [exact web origin](https://www.rfc-editor.org/rfc/rfc6454.html#section-4)
in the extension, issuer and verifier before pairing.

| Scope | Evidence required for | What must pass |
|---|---|---|
| H1 · Browser exercise | Signing in the intended top-level document | Compare each configured HTTPS origin (scheme, host, effective port) against an independent operator record. Check the same origin on each use. Require verified TLS 1.3. Refuse a lookalike site even with a valid certificate, another port, an untrusted chain, a redirect or a challenge from another tab. No signature for the foreign flow. |
| H2 · Protected B2 walk | Session delivery to the authorized flow under the stated trust assumptions | Keep H1. Also verify TLS 1.3 and peer identity on each HTTP hop carrying setup, challenge, proof, decision or session material, including proxy upstreams. Exclude alternate routes. Exercise success and refusal at each issuer. A browser-only run cannot establish this result. |
| H3 · Independent Clean Start migration | Adoption by other suites and clients | Decide separately after measuring compatibility, setup effort and removal. Leave existing test runs isolated. H3 gates neither H1 nor H2. |

The [proxy override](../../../docker/docker-compose.with-proxy.yml) maps HTTP
ports. [Compose](../../../docker/docker-compose.yml) also sends Demo Login to
the Integration API and Demo Device to the Authentication API over HTTP by
default. Start with the [H1 handoff](handoffs/HANDOFF-clean-start-local-https.md).
Verify the existing login over HTTPS before the extension exists. Record
internal HTTP hops explicitly. Extension signing checks and protected B2
evidence remain pending until their respective implementations exist.
The extension never installs a root or bypasses TLS.

## WebAuthn comparison

**F10 · Marc chose B on 2026-12-31 (#2005).** Compare designs before G1,
exercise only the extension in Lab A and revisit the comparison after H2.
Apply [§4](../design-principles.md#where-to-stop) to the
same login. Keep the enrolled Ezkey phone, explicit mobile approval,
trusted first registration, central verification and local session issuer.
Vary only the browser proof. The comparison authorizes no new dependency,
fallback or change to [product intent](../product-intent.md#non-goals-and-boundaries).

**Two questions.** Can an unrelated site get a valid proof for the service?
Can another profile on the genuine site use the same credential? The first
concerns [verifier name binding](https://pages.nist.gov/800-63-4/sp800-63b.html#phish).
The second tests what pairing means to the adopter.

| Check | Lab A extension | Narrow WebAuthn comparison |
|---|---|---|
| Initial trust | Supervise import of the public key for one account, profile and origin. Trust the extension installation and updates. | Supervise [registration](https://www.w3.org/TR/webauthn-3/#sctn-registering-a-new-credential) at the application origin. Assume no attestation requirement. Record the credential ID, public key, account and relying party (RP) configuration. |
| Recurring proof | Trust the extension to start its own login, check the top-level origin and sign the challenge for that flow. Core checks the signed statement. | The app calls `navigator.credentials.get()` on its own origin. Core [verifies the assertion](https://www.w3.org/TR/webauthn-3/#sctn-verifying-assertion), including challenge, exact expected origin, RP ID hash, flags and signature. The [RP ID](https://www.w3.org/TR/webauthn-3/#rp-id) alone does not distinguish ports. |
| Access from another profile | Expect refusal when that profile lacks the paired key. A healthy extension and separate key storage are assumptions. A signature cannot attest a unique profile. | Test actual credential availability. Even a [single-device credential](https://www.w3.org/TR/webauthn-3/#sctn-credential-backup) says nothing about which browser profile can invoke that authenticator. |
| Cost to measure | Installation, permissions, updates, two app adapters and support after profile loss. | Registration, prompts, available authenticators, server library and RP configuration. Account for handling repeat waits within one attempt without treating an assertion as a fresh login or prompting again. |

In both designs bind the challenge to the application's original local flow.
The issuer must still enforce F9. Neither signature by itself determines
which browser receives a cookie. Compare these outcomes separately.

1. Alice starts in paired profile A and approves. Expect one session for A.
2. A remote, unpaired B starts a genuine login and Alice approves its QR.
   B has no access to her credential. Expect zero sessions for that attempt.
3. A second profile on Alice's healthy workstation starts its own flow on
   the genuine site. Can it invoke the same credential with the user's
   cooperation? Record this separately from the remote relay. Accepting
   that profile would reopen the current pairing requirement.

**Design assessment.** The paired profile is the open research question.
WebAuthn already addresses service identity. Its credential scope alone
does not settle the second-profile case. The extension gives us a specific
assumption to test about key isolation in a healthy profile. That justifies
trying it first. We have measured neither the isolation nor the operating
cost. If remote relay alone becomes the goal, return to Marc before coding.

Waiting until the F7 ADR could surface a simpler design too late. Building
both now would commit to two implementations before we know which question
needs measurement. After H2, [compare the observations](ideas/browser-proof-lab/extension-runbook.md#comparison-after-h2)
with this analysis. Propose a separate, bounded WebAuthn test only if a
specified result could change the choice. The [F7 ADR](ideas/I-2026-12-25-browser-proof-lab.md#promotion-notes)
remains necessary for any supported mode.

## Remaining review

Use the [Lab A handoff](handoffs/HANDOFF-lab-a-browser-proof.md) to prepare the first
browser experiment while the [H1 agent](handoffs/HANDOFF-clean-start-local-https.md)
works on HTTPS.

The [review summary](../hygiene/critical-review/2026-12-28-issue2005-browser-proof.md#review-summary)
records the scope of the independent review and the [ten decisions](#vision-lock-trace).
G1 remains open. Before coding, agree the following with Marc.

1. **Trust and installation.** With [mkcert and one Caddy](#trusted-local-https)
   selected, confirm the exact origins, local pairing authority, host trust
   scope and acceptable installation effort. Agree on the workstation changes
   and any additional dependencies before applying them.
2. **Issuance contract.** Confirm the [B2 fields and routes](#proposed-recurring-contract),
   how Admin records [F9](#cancellation-and-session-issuance) and reports an
   uncertain result, and whether the [Demo revocation window](#decision-rules-and-failure-behavior)
   is acceptable. A stronger guarantee across both databases requires redesign.
3. **Experiment.** Agree the [evidence and rollback](#interface-and-evidence-gate)
   and the scope of the first implementation. Record a proceed, revise or stop
   decision in [#2005](https://github.com/mgagp/ezkey/issues/2005).

Stop if a page can choose the signed challenge, a weaker path issues a
session, or keeping the extension trustworthy costs more than the narrow
benefit justifies. No gate or stack walk has run.
