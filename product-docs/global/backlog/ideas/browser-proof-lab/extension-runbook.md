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
completion, cancellation, navigation or expiry. If the pair is lost, start
a new login. Never submit a wait without it to recover a pending flow.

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

1. Use an isolated test host and an empty database. Follow
   [Clean Start](../../../../../docs/DEVELOPMENT.md#rootbeer-preflight) from
   `ezkey-tests/` with `./clean-start.sh` in Git Bash. **This removes test
   volumes.** Never use a retained deployment. Check the [local ports](../../../../../docs/LOCAL_STACK_PORTS.md)
   and record the exact stack revision.
2. Supply distinct trusted HTTPS hosts for Demo Login, Admin UI and the
   Authentication API. Serve each application's login, wait, cancel and identity
   routes under its own UI origin. Verify the certificate chain, TLS 1.3, cookie
   scope, proxy timeouts and container reachability. Do not treat Docker service
   names or plain HTTP port mappings as browser origins. Stop on TLS warnings.
3. Use Admin UI demo-mode presets and existing mobile bootstrap. Enroll the test
   identities with Demo Device in separate profile **M**. Verify the selected
   account and integration on each surface. Confirm any bootstrap sessions are
   closed before measuring sessions.
4. Follow [trusted setup](first-pairing.md#first-lab-boundary) for Demo and
   Admin independently. Compare the full fingerprint in A with the host-local
   import for each. Inspect the active records and close provisioning. Enable
   the dedicated protected configuration before allowing test sign-ins.
   Prepare profile **B** without A's key. Confirm both profiles start signed out.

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
| Missing extension, absent key, wrong key, invalid proof, absent positive SDK marker or old server | No protected session. Never retry as ordinary login. |
| M approves before the first protected wait | Zero sessions until a valid wait for that live flow. Exactly one on joint success. A late wait after expiry must fail. |
| M rejects after the extension signs | Zero sessions on any wait. |
| Let two wait slices time out, then approve during the third | One signing gesture, one signature, three Core verifications and exactly one session. Count requests separately from internal polls. Check that the extension never calls the Authentication API. |
| Drop the proof before renewal or call ordinary GET wait on the protected attempt | Zero sessions from that request, including after a valid earlier slice. No alternate transport. An ordinary unprotected integration still works. |
| Cancel before consumption, expire, disable a parent or revoke the key before Core decides | Zero sessions. Include a previously accepted but expired result. |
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
