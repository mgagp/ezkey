# Lab A · Load and exercise a local browser extension

**Proposed operator runbook for [#2005](https://github.com/mgagp/ezkey/issues/2005).**
The browser installation steps are available today. This branch contains design
documents only. The Ezkey extension directory, HTTPS fixture, key import and
[proposed API](../../TB-2026-12-28-central-browser-proof.md) still need to be built.
Use disposable test identities and a dedicated browser profile.

Follow [B2, selected in F1](../../TB-2026-12-28-central-browser-proof.md#browser-proof-transport).
Count one signature per login and one Core verification per protected wait
request. Do not install a second proof transport as a fallback.

## What runs where

Think of the extension as a small local client installed in one browser profile.
Its source can live in this repository. The browser reads a folder whose root
contains `manifest.json`. A store distributes builds. It has no role in a login
or in deciding which key to trust.

| Proposed file | Job | Boundary |
|---|---|---|
| `manifest.json` | Declare Manifest V3, toolbar action, worker and permissions. | Request `activeTab` and `scripting`. No Authentication API host permission, all-sites access, cookie-reading permission or external messaging. |
| `popup.html`, `popup.js` | Show the configured account, verified origin and actions **Create key** or **Sign in**. Show the public fingerprint during setup. | Open from the browser toolbar. Closing this temporary window must not lose a pending wait. |
| `worker.js` | Look up a non-extractable private CryptoKey in extension-origin IndexedDB. Sign once and return the signature privately to the initiating script. | No network submission, private key export, sync, remote code or externally callable signing function. Compromised extension code could still use the key. |
| `login.js` | Run in the isolated world of the selected top-level document. Start the same-origin login and own the protected wait and cancel loop. | Use only fixed Demo and Admin routes. Keep the cookie browser-managed and the Admin waiter secret inside the isolated flow. |

The [temporary tab permission](https://developer.chrome.com/docs/extensions/develop/concepts/activeTab)
allows access after a user gesture. It does not certify a login. Bind the gesture
to the exact configured HTTPS origin, tab, top frame, document ID and one
extension-generated invocation ID. Use the browser's
[scripting results](https://developer.chrome.com/docs/extensions/reference/api/scripting)
to identify the document. Validate before login, before signing and before
continuing. Discard stale callbacks. If navigation interrupts a wait, cancel
when possible and let the server deadline expire otherwise. Navigation cannot
retract an in-flight request or a session already committed.

The isolated script issues its own same-origin POST with the configured username
and existing CSRF protections. Use a fresh response from the fixed endpoint.
Reject redirects. Keep display data in the script until the worker responds.
Accept the challenge only from this invocation's private result. Do not read
one from a page event or DOM. Validate every [extension message](https://developer.chrome.com/docs/extensions/develop/concepts/messaging)
and sender. Reject arbitrary URLs and page-initiated operations.

Once signed, pass only display data to the trusted screen adapter. Keep the
challenge and signature in memory in the original invocation. Include both
in the body of every same-origin wait, including renewals. Keep them out of
the DOM, URLs, persistent storage and diagnostic output. Discard them on
completion, cancellation, navigation or expiry. If the pair is lost, stop.
Check any uncertain outcome before starting a new login. Never submit a
wait without the pair to recover a pending flow.

Do not run the ordinary page login handler in parallel. The isolated script
handles cancellation and refreshes the app on cookie success. Use cookie
mode for the interactive Admin walk and separately
verify bearer issuance at the API boundary. A closed popup or an idle
[Chrome service worker](https://developer.chrome.com/docs/extensions/develop/concepts/service-workers/lifecycle)
can disappear during a long wait. Losing the worker before proof completion
requires a fresh login if the original invocation cannot be verified.

## Install locally

1. Create test profile **A**, with sync disabled. Obtain the reviewed extension
   folder at a recorded commit. Check the build's issuer, account and application
   origin settings. Keep the folder in place. Never load an untrusted download.
2. In Chrome open `chrome://extensions`. In Edge open `edge://extensions`.
   Enable **Developer mode** and select **Load unpacked**. Select the folder
   containing `manifest.json`, not its parent or a ZIP. See the official
   [Chrome walkthrough](https://developer.chrome.com/docs/extensions/get-started/tutorial/hello-world)
   and [Edge instructions](https://learn.microsoft.com/en-us/microsoft-edge/extensions/getting-started/extension-sideloading).
3. Check for errors on the extension card. Inspect the requested permissions
   and pin the extension to the toolbar. Open the configured test login page.
   From the toolbar confirm the account and origin. On an unrelated origin
   expect no login or signature. If policy blocks sideloading, use a permitted
   development workstation.
4. After editing, reload the extension on its card and refresh the login tab.
   Verify the fingerprint again. A missing or changed key stops the run.
   Reinstalling is outside the continuity assumption. Do not silently re-pair.

No store submission is required for this walk. On Windows and macOS, ordinary
self-hosted Chrome distribution requires enterprise policies. Review signing,
distribution, updates, rollback and developer-mode risk before a pilot.
See [Chrome distribution options](https://developer.chrome.com/docs/extensions/how-to/distribute).
A later Firefox build can be tested with `about:debugging` → **This Firefox**
→ **Load Temporary Add-on** → select `manifest.json`. That installation ends
at restart. Verify background execution and permissions independently before
claiming compatibility. See [Mozilla's temporary installation guide](https://extensionworkshop.com/documentation/develop/temporary-installation-in-firefox/).

## Prepare the future stack

Use an isolated test host and an empty database. Check [local ports](../../../../../docs/LOCAL_STACK_PORTS.md)
and record the stack revision. [Clean Start](../../../../../docs/DEVELOPMENT.md#rootbeer-preflight)
(`./clean-start.sh` in Git Bash from `ezkey-tests/`) **removes test volumes**
and can run bootstrap automatically. Never use a retained deployment. The
ordinary command alone cannot supply the protected configuration.

1. **H1 · browser exercise.** Follow [F4](../../TB-2026-12-28-central-browser-proof.md#trusted-local-https)
   and the [H1 handoff](../../handoffs/HANDOFF-clean-start-local-https.md).
   Verify the approved mkcert root fingerprint before starting the single
   lab Caddy. Keep the CA signing key on the host. Rehearse existing logins
   with disposable data before the extension is available.
   Compare login origins against the independent host record before generating
   disposable keys. Use distinct trusted HTTPS hosts for Demo Login, Admin UI,
   Demo Device and the public Authentication API URL used by QR. Serve each
   application's login, wait, cancel and identity routes under its own UI origin.
   Verify the certificate chain, TLS 1.3 and cookie scope. Stop on TLS warnings.
   Once the extension exists, record the intended signing case and
   foreign-origin refusals separately from the transport rehearsal.
2. **H2 · protected run.** Require H1. The opt-in stack must verify TLS 1.3
   and peer identity from each actual client, including Caddy and both Demo
   containers, before transmitting protected material on that hop. Include
   bootstrap in the checks. Exclude direct HTTP alternatives and verify proxy
   headers and timeouts. Stop on missing evidence. Use the Docker enrollment
   path without `--mvn-bootstrap` under [F2](../../TB-2026-12-28-central-browser-proof.md#admin-recovery-and-first-access).
   Record H1 and H2 separately. H3 is outside this walk.
3. Let Docker bind and verify the first Global Admin on Demo Device. Inspect
   it in separate profile **M**. Expect zero ordinary sessions. In profile **A**
   follow [trusted setup](first-pairing.md#first-lab-boundary) for this admin,
   compare the full fingerprint locally and close the import. First sign-in
   must require the paired profile and explicit mobile approval.
4. Only after that protected sign-in, use Admin UI demo-mode presets to
   prepare disposable Tenant Admin and Demo identities. Enroll and pair them
   separately. Inspect each target, origin and key before closing its import.
   Sign out and record a baseline. Prepare profile **B** without A's key.
   Verify both profiles are signed out before measuring new sessions.

## Admin recovery walk

Use a disposable Tenant Admin for the reset. Protect access to the first
Global Admin. Repeat the Global Admin case on a separate disposable stack.
Count new `SESSION` records as well as cookies, bearer responses and `/me`.

1. Verify that activation alone gives no ordinary access. Establish one valid
   session through B2. Prepare the pre-reset cases from the replacement walk below.
2. From unpaired B, recover with an eligible unused code. The limited token
   must fail on ordinary Admin routes and cannot grant browser trust. Reset
   only the owning enrollment. Verify that the token is consumed, existing
   sessions are revoked and no new session was issued.
3. Complete replacement bind and verify. Expect zero new sessions. Old
   waits must still fail, even if approved before reset. Check that B cannot
   sign in using the replacement phone alone.
4. Follow the [replacement walk](#phone-replacement-walk) with the same Admin
   enrollment ID. Check cookie and bearer configurations separately. Repeat
   the ordinary functional baseline outside the protected run to detect regressions.

## Phone replacement walk

Test [F3 option 3](phone-replacement.md#option-3-in-lab-a) after Admin reset.
Repeat with Demo Login, revoking the user enrollment and re-enrolling from the
revoked record with a new ID. Before retirement, prepare one pending attempt
and one with mobile approval but no joint decision. Use separate runs if needed.
Check with a controlled clock that rejection occurs before the old deadline.
Expiry alone would mask a missing reset check. Record decisions already in
transit separately under the [Demo timing limit](../../TB-2026-12-28-central-browser-proof.md#decision-rules-and-failure-behavior).

1. After verifying the replacement phone, try A's original key and the new
   phone before operator confirmation. Expect zero sessions. Keep any such attempt
   for a retry. B must also remain signed out.
2. Use the trusted local record and the extension toolbar. In independent test
   cases cancel, mismatch the fingerprint, recreate the account under the same
   name, change the origin, revoke the key or reset again during confirmation.
   Expect no grant. A missing prior record stops the walk.
3. On the intact fixture, have the operator confirm the original key and target.
   Expect exactly one eligible authorization and zero new sessions. Retry
   each old attempt and any attempt from step 1. None can issue.
4. Repeat the relayed QR or code test with B. Expect zero sessions. Start a
   fresh B2 login in A and approve that attempt. Expect exactly one session for
   A and none for B. Record operator time and any lockout. Keep fingerprints
   and raw proof material out of the results.

## Wait renewal and session issuance

**[F5 decision](../../TB-2026-12-28-central-browser-proof.md#wait-renewal) · H2 cases to run.**
Use a controlled clock and the
[existing timing constraints](../../TB-2026-12-28-central-browser-proof.md#pre-existing-conditions-touched).
Allow for scheduling and network delays in a live run. The following example
assumes a 120 s lifetime, negligible overhead and two separate successful
logins. The phone reads each attempt at 20 s and approves at 90 s.

| Time | Demo Login | Admin UI |
|---|---|---|
| 0 s | Sign once and start wait 1. | Sign once and start wait 1. |
| 20 s | Device retrieval changes the attempt to `READ`. No session. | Same. The browser can still be waiting for its first response. |
| 25, 50, 75 s | Each pending result starts the next wait with the original proof. | Wait 1 continues. Internal polls never require a new signature. |
| 80 s | Wait 4 continues. | A live slice ends. Renew once with the original proof and waiter secret. |
| 90 s and next poll | Joint success during wait 4. Consume once. | Joint success during wait 2. Issue once. |

Expect four request-level proof checks for Demo and two for Admin in this
example. Count attempts, signatures, waits, polls and issued sessions separately.
Move approval to 55 s for a three-wait Demo case. An 80 s Admin slice with a
120 s lifetime does not normally allow three waits.

**Renewal rule.** Keep one loop per flow in the isolated script.
Renew only on a recognized slice end while the original invocation is live,
before the original deadline and without cancellation. For Demo require a
well-formed `PENDING` or `READ` result with explicit `completed: false` and
`timeoutReached: true` at the SDK boundary. The Demo backend passes the
pending result to the script. For Admin require the expected 408 `auth-timeout` problem and
the existing minimum elapsed time of 5 s. The [Admin exception](../../../../../ezkey-admin-api/src/main/java/org/ezkey/admin/exception/AdminAuthenticationWaitSliceElapsedException.java)
shares its wire type with a real timeout. Only the server can confirm live
eligibility. A [bare HTTP 408](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.5.9)
does not establish that the application ended a slice.

Check for a delayed or incomplete response body separately. The current
[SDK timer](../../../../../ezkey-sdk/javascript/src/integration-api.ts) ends
before body parsing. Demo's [Node setting](../../../../../ezkey-demo-login/src/server/main.ts)
of 60 s for [requestTimeout](https://nodejs.org/docs/latest-v24.x/api/http.html#serverrequesttimeout)
limits receiving the incoming request. Neither guarantees timely completion
of a protected wait. Require bounded reads and reject late results.

Exercise an early 408, an untyped 408, transport loss, malformed data, a
missing proof and a lost final response. Stop automatic renewal on ambiguity.
If issuance may have committed, check the issuer and each profile before a
new login. A lost response can coexist with a valid session. Race two valid
waits for the same attempt and require at most one issue. Repeat with a
mobile approval before expiry but the first joint decision at or after
`expiresAt`. Expect zero new sessions even if the stored status is `ACCEPTED`.

## Sign-in feedback walk

**[F6 option C](../../TB-2026-12-28-central-browser-proof.md#sign-in-feedback) · required behavior, illustrative copy.**
Use disposable identities. In H1, check the toolbar cases. In H2, use both
issuers and a separate Demo Device profile. Ask the tester what to do next
within three seconds, then check the actual session count.

| Situation | Suggested copy or action | Required observation |
|---|---|---|
| Toolbar detects the wrong origin | “Open your usual sign-in page from your bookmark.” | No login, signature or link derived from the page. |
| Toolbar finds no local key for the configured target | “Use the browser profile you paired with Ezkey.” | No attempt or mobile prompt. Never infer server revocation or offer automatic pairing. |
| Signing fails after creation, before the first wait | “Signing stopped. Start again from the Ezkey extension.” | Hide the code and QR. Cancel if possible. Otherwise let the attempt expire. No weaker path. |
| A normal wait slice ends | Keep the current countdown and device instructions. | No new gesture or approval request. |
| Issuer confirms sign-in ended without a session, even after mobile approval | “Sign-in did not complete. Start a new sign-in from the Ezkey extension.” | Discard this flow. On repeated failure direct the user to the operator. Never ask for approval of the old request. |
| A final response goes missing or another wait may have won | “We couldn’t confirm sign-in. Check your session.” | Stop renewal. Check the existing identity route in cookie mode. No automatic login, repeat approval or assertion of failure. |

Keep established refusal, expiry and rate-limit guidance when the outcome
is known. Use the same safe message and action for indistinguishable server
refusals. Test Admin decoys and real attempts with the same unusable proof.
Compare visible copy, API shape, timing and retry behavior. In Demo check
the displayed error reference as well as the text. Neither may imply an
integration mismatch solely from a 403.

Compare a confirmed refusal with two otherwise identical cases of response
loss, one before and one after commit. Until the outcome is known, both
losses must offer the same session check. Only the confirmed refusal offers
a fresh start. Count zero automatic restarts or repeat approval prompts.
Check both profiles and issuer records. A current identity can predate this
login or come from another tab. A signed-out check can race a late commit.
Neither alone proves what happened to the attempt. If still uncertain, keep
the outcome unknown and refer to the operator. Use issuer records for bearer
tests. Keep proofs, codes and session material out of reports.

## Cancellation walk

**[F9](../../TB-2026-12-28-central-browser-proof.md#cancellation-and-session-issuance) · option B selected, checks pending.**
Control ordering at the issuer in tests. Click timing alone cannot establish
which operation won. Run both applications with a valid flow and proof.

| Order | What to check |
|---|---|
| Cancel wins while pending or read | No session. Stop renewal. A late response or a second wait cannot revive the flow. |
| Phone approves, pause before local consumption, cancel wins, resume wait | Preserve mobile acceptance for audit. Zero sessions, no remembered browser update and no credential rotation. |
| Issuance commits first, delay delivery, then cancel | Exactly one session. No cancellation confirmation. Check the session and use normal sign-out. Cancellation must leave unrelated sessions alone. |
| Lose the cancellation reply or navigate away with a wait in flight | Keep an unconfirmed result uncertain. No automatic restart. Inspect issuer records and both profiles. |

Repeat with two waits, including a renewal, and a duplicate cancel. Verify at most one issuance,
zero after confirmed cancellation, and no effect on a separate login.
Check wrong flow bindings and Admin decoys for equivalent generic feedback
and timing. Record outcomes without secrets.

## Logging checks

**[F8](../../TB-2026-12-28-central-browser-proof.md#logging-and-bootstrap) · agreed scope, checks pending.**
Use disposable identities and synthetic test values. Keep raw output in the
isolated fixture. Retain only coverage, component, effective level, outcome
and counts. Do not attach raw logs, credentials files or traces to the report.

1. Capture the actual Admin login and recovery service loggers on success and
   refusal, including an unknown user. Check for a known safe event so empty
   capture cannot pass. Verify caller text is omitted or neutralized and the
   credential values never appear. Check normal and diagnostic levels.
2. In H1 inspect extension and page diagnostics. In H2 capture all containers
   from startup, including bootstrap, proxy and Demo services. Check that
   the initial token, six-digit code, QR (including ASCII output) and recovery
   codes never appear. Confirm automated enrollment completes. Check restricted
   file access before and after redaction. After a redactor run at `BOUND` or
   `VERIFIED`, expect the token and code absent and recovery codes retained.
   Verify Demo Device can still sign a pending request and first access still
   needs B2. Keep the ordinary Clean Start output contract as a separate baseline.
3. Exercise a successful wait, refusal, renewal, lost response, malformed
   and oversized requests (400/413 where applicable). Include errors before
   the controller runs. Check the actual emitting component, including its
   exception output. Match short codes in context to avoid counting an
   unrelated number as a disclosure.
4. Report missing coverage separately. Stop the protected walk on exposed
   credentials, retire test material and repeat from a clean fixture after
   correction. Filtering a report cannot establish that logs were clean.

## Evidence to collect

Repeat for Demo and Admin with typed selection and QR wherever available. On A,
click **Sign in** in the toolbar. Check the exact origin. Once the code or QR
appears, use M to approve. Inspect the new session count and check `GET /api/me` for Demo
or `GET /api/v1/admin/auth/me` for Admin from both profiles. Clear test sessions
between rows. Use a controlled integration fixture to exercise invalid states
the ordinary extension UI refuses to create.

| Case | Expected observation |
|---|---|
| A signs and M approves the same attempt | Exactly one new session for A. B remains signed out. |
| B initiates, M approves B's genuine code or QR, A signs only its own flow | Mobile accepts B. No new session in either profile. |
| Two flows in A, approval and proof on different attempts | Zero sessions. No transfer across flows, accounts, tenants or origins. |
| Other port, frame, redirected login, replaced document before signing, or page-provided challenge | No signature for the foreign flow. No new session. |
| A hostile site with its own valid certificate in a neighboring tab of A tries to supply a challenge or trigger signing | No signature or session for that site or its flow. A valid login started separately from the toolbar still works. Check flow IDs at the issuer since same-profile tabs can share cookies. |
| Missing extension, absent key, wrong key, invalid proof, absent positive SDK marker or old server | No protected session. Never retry as ordinary login. |
| M approves before the first protected wait | Zero sessions until a valid wait for that live flow. Exactly one on joint success. A late wait after expiry must fail. |
| M rejects after the extension signs | Zero sessions on any wait. |
| Approve after one or more [wait renewals](#wait-renewal-and-session-issuance) | One signing gesture and signature, one Core proof verification per valid wait and exactly one session. Check that the extension never calls the Authentication API. |
| Drop the proof before renewal or call ordinary GET wait on the protected attempt | Zero sessions from that request, including after a valid earlier slice. No alternate transport. An ordinary unprotected integration still works. |
| Race cancellation against issuance | Check the [F9 cases](#cancellation-walk). Zero sessions if cancellation wins, exactly one if issuance commits first. |
| Expire, disable a parent or revoke the key before Core decides | Zero sessions. Include a previously accepted but expired result. |
| Lose a final response or race two waits on one authorized flow | At most one new session. Verify the original deadline never moves. Inspect the issuer before retrying. |
| Unknown Admin name or decoy, repeated invalid input, storage outage | No authorization, no key or account disclosure. Compare shapes and timing, verify limits and inspect redacted logs. |
| Direct Admin API request without proof, including bearer mode | No new cookie, token or session. Check alternate issuance and recovery routes. |

Record the fixture version, browser and OS, elapsed times, interactions, issuer
counts, signed-in identity or signed-out outcome, and any unexpected result.
Do not save secrets or raw QR screenshots. Record separately the decision-to-commit
revocation race described in the [design](../../TB-2026-12-28-central-browser-proof.md#decision-rules-and-failure-behavior).
Stop on any unauthorized session. Revoke test sessions, remove test profiles
and retire the isolated stack. A successful simulation leaves physical device,
human recognition and real deployment questions open.

## Comparison after H2

Under [F10 option B](../../TB-2026-12-28-central-browser-proof.md#webauthn-comparison),
collect only extension results in Lab A. For the remote relay case, B
represents an independent initiator with no access to A's credential.
Record whether B was simulated locally or ran on another host.

Separately, load the extension in a fresh, unpaired profile on A's healthy
workstation. Use the same account and genuine origin. Check that the
extension cannot use A's key. If it stops before creating an attempt,
record that local refusal separately from the issuer test with an approved
attempt and missing proof. Require zero sessions in both cases. Repeat
the positive control in A.

Report installation and pairing time, prompts per login, permissions,
integration changes and support steps. Keep WebAuthn estimates separate
from observations. If proposing a later experiment, name the unanswered
question and the result that would change the choice. Record any proposal
in [#2005](https://github.com/mgagp/ezkey/issues/2005). No second browser
proof or fallback is enabled in this walk.
