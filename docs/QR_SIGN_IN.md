# Signing in by QR

**Scan only a sign-in you just started.** Open Ezkey Mobile and choose **Scan to sign in**.
If you prefer, open the account and type the code shown beside the QR. A code always leads to
a request you can review. An enrollment invitation belongs in the enrollment wizard.

## What happens when I scan?

| Before you scan | What to expect |
|---|---|
| The service does not recognize this browser for your account, or automatic approval is off at either end | Check the service, account and code on the card. Approve or deny. |
| The service and this account allow automatic approval, the browser is recognized, and confirmation is required | The phone asks for biometrics or its device credential. Cancelling returns to the card without sending a decision. |
| The same conditions, with no confirmation required | **Scanning can approve immediately.** The app warns you on the entry action and in the scanner. |

The Home warning covers all eligible accounts. Opening a particular account limits the scan to
that account. An invalid, ambiguous or unmatched QR cannot switch accounts. A failed signature
check stops the flow. Administrators use the manual path.

**Your choices.** Automatic sign-in starts off for each enrollment. Enabling it asks for device
authentication. Only a phone that explicitly reports no screen lock, with no confirmation
requirement, can offer a separate informed choice without that prompt. Keep confirmation on in
**Security** if you want the phone to ask for it. A required confirmation that cannot run blocks
approval. An unreadable preference never relaxes it.

**Unexpected approval?** Turn automatic sign-in off for that account from the result or account
screen. Then use the service's session controls and **Forget all browsers**. Turning the phone
option off affects future scans. Existing sessions and remembered browsers can survive it.
Re-enabling it can make those browsers eligible again. The phone reports Ezkey's signed approval.
Check the service for the actual session, especially after an uncertain result.

## What the service must do

1. Resolve the account in your application and keep the username step. Bind each login to its
   initiating browser with a fresh, unpredictable flow cookie. Require it on wait and cancel,
   including the first login. Capture identity and account generation in one read. Keep
   that snapshot with the pending context on the server.
2. Pass `knownBrowser: true` only for a live browser association for this exact account. Omit
   the flag or send `false` when you have no such mechanism. Never accept it from browser input.
   The Auth API signs the resulting eligibility. It relies on the application's assertion.
3. Use HTTPS. Show the returned SVG as an image next to the code. Keep both out of logs,
   analytics, URLs and caches. If the QR fields are absent, the code still works. An expired,
   old-version or unreadable QR requires a fresh request or deliberate manual entry.
4. After `ACCEPTED`, check the browser, account lifetime and revocation generation again.
   Consume one live attempt, verify or update trust and issue the session atomically, serialized
   with revocation. At consumption, enforce the original sign-in deadline even if Ezkey
   returns an earlier approval. An expired or forgotten association on a known start
   requires a new sign-in.
   A successful wait alone cannot tell you whether the user tapped Approve.
5. Provide a visible way to forget every browser and end other sessions. The reference
   implementation rotates the account generation even with no rows. It preserves the invoking
   session and other users on the same computer. Ordinary sign-out ends just the session.

A remembered pair expires at **30 days idle or 90 days from its first approval**, whichever
comes first. Showing a cookie or starting a login advances neither deadline. A later approval
within a live period advances only its last use. A new period requires a fresh explicit path.
Use the [TypeScript SDK example](../ezkey-sdk/javascript/README.md#sign-in-by-qr-and-the-known-browser-signal)
and [Demo Login](../ezkey-demo-login/README.md) together. Local HTTP with secure cookies disabled
exercises the explicit path only.

**Operator switch.** A Tenant Admin or Global Admin turns the feature on or off per integration in
the Admin UI (integration page, off by default, absent on the system integration). Off applies at
the next pull and to a QR already scanned; it ends no session already issued. The attempt list
and detail show "Approved automatically" for an automatic approval. See the
[walk record](../product-docs/global/backlog/walk-gates/WALK-2026-12-18-qr-auto-accept-1892.md).

## Why keep the short code?

The usual two digits select a live attempt **within an already chosen enrollment**. Different
accounts can both show 42. A scan from Home starts without that choice, even when the phone
holds several accounts in one integration. A fresh selector also distinguishes an expired
attempt from a later one that reuses the same digits.

The phone computes a temporary hint for each eligible **device** public key at the enrolled
installation. It needs exactly one match before signing a pull. An integration public key or
integration ID would still group multiple accounts. Bind already supplies the enrollment ID,
and both sides have the device public key. No bind change or re-enrollment is needed.
The old prototype (`EZKA1`) is rejected. Never extract its digits for an automatic retry.

## Demo Device (the phone simulator)

The Demo Device follows the same contract as the phone, with a screenshot in place of the camera.
On its **home screen**, drop, browse for or paste (Ctrl+V) an image of the sign-in QR, or paste its
`EZKA2|...` text. It decodes the QR in the browser, compares the hint with **every stored
enrollment locally** (no request), and needs **exactly one** match. One match opens that
enrollment's sign-in with **one** signed pull. No match, several matches or a text that is not a
sign-in QR stops with a message and no request. Inside an enrollment, the same drop zone applies
only to that enrollment, like the phone's Detail scanner (a wrong account makes 0 requests).

**Automatic sign-in on the Demo Device** follows the phone's branch. A sign-in with no card needs
**all four** of these, and the Demo Device does not recognize browsers itself:

| Condition | Where it lives | How to set it |
|---|---|---|
| Automatic sign-in on for the integration | the service (Auth API) | Admin UI, integration page |
| The service recognizes the browser (`knownBrowser`) | your application (Demo Login) | approve once with the card from that browser |
| The attempt was scanned, not typed | the person | drop the QR on the home screen |
| Automatic sign-in on for this account | the phone, kept in the enrollment file, never visible in the Admin UI | the enrollment's sign-in page, with the warning; **off by default** |

When the Auth API answers `eligible` and the account has it on, the device signs the automatic
approval (`proofToken|true|auto`, with the attempt's code) at once and shows **Signed in
automatically** with **Turn off automatic sign-in**. Otherwise it shows the card and says which
condition was missing. It never denies automatically, and it has no device authentication (the
warning is the confirmation). To see it work: turn the account option on, sign in once with the
card, then sign in again. A *Lab* section on the card still sends the automatic form by hand, to
watch the server refuse it.

Manual walks that start many sign-ins from one browser can hit Demo Login's **429**: it allows 10
sign-in starts per client address per minute. Raise `DEMO_LOGIN_RATE_LIMIT_PER_MINUTE` for the
walk (see the [Demo Login configuration](../ezkey-demo-login/CONFIGURATION.md)); the default stays 10.

An enrollment bound without its own URL is compared with `EZKEY_QR_AUTH_BASE_URL` (the public Auth
URL), because the container reaches the Auth API at an internal address. This comparison never adds
a host to the allowlist and never changes where a request goes. See the Demo Device
[configuration](../ezkey-demo-device/CONFIGURATION.md#docker-httpauth-api8080-vs-http-outside-loopback).

## Wire format and cross-reader fixture

```text
EZKA2|routeHint|code|selector|authUrl
H = lowercase_hex(SHA-256(UTF8(devicePublicKey)))
M = "EZKA2|route|" + H + "|" + selector + "|" + code + "|" + authUrl
routeHint = unpadded_base64url(SHA-256(UTF8(M))[0:16])
```

Use the exact standard Base64 text of the P-256 SPKI DER used at enrollment verification,
including padding, on one line. Take the first 16 **bytes** of the second digest. The selector
is an independent, fresh 128-bit random value. Both tokens use canonical 22-character
[Base64URL](https://www.rfc-editor.org/rfc/rfc4648.html#section-3.5) without padding. The
decimal code has 2–6 digits with no leading zero. Use the raw URL field in the digest.
Normalize separately to check installation equality. **Send only to the enrolled URL.**
If the issuing server lacks the key hash or a usable Auth base URL, it omits both QR fields.

Synthetic example for Java, Demo Device and mobile tests

```text
devicePublicKey = MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEHV3fn1nOPpqTNHs1dZz3hrJEvn40SrGStTfeL2cztynmtzqHlHiOdYI7MQcohE65sKpvC4einoUiPNNWa8FO6Q==
H = d7b4e3762da3268da749b4a42df16ab42d10dd2f214ae3cf1e326a447cadc1e5
QR = EZKA2|8TwuT20EDLaFxFkYPaqn0A|42|AAECAwQFBgcICQoLDA0ODw|https://auth.example.org
```

Read existing public keys without generating replacements. No unique match means no request.
A match permits at most one signed `pending` request. Recheck that the scan is current
after signing and immediately before sending. Once a request is in flight, leaving the
screen can discard the reply but cannot undo the pull. Every outcome ends selection, including
204, 429, invalid signatures and transport failures. The hint stays local. Only the code and
selector join the device proof in the [signed pull](AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md).
Verify the four-field pending signature before trusting eligibility. A valid `false` shows
the card. A missing, malformed or unverifiable flag stops the scan. Never retry a different
signature form. See the [API reference](ENDPOINT.md) and [integration configuration](../ezkey-integration-api/CONFIGURATION.md).

## Limits and evidence

A QR can be relayed. Selecting one exact attempt establishes neither proximity nor the website
the person is viewing. A borrowed computer or a browser that gained a session through phishing
can remain recognized. A subsequent lure may then need only a scan. This design makes no
claim of phishing resistance or equal exposure with manual entry. See the
[NIST distinction between channel and verifier name binding](https://pages.nist.gov/800-63-4/sp800-63b.html#phish).

The hint contains no stable account, integration or enrollment identifier. Anyone with a
candidate public key or its hash can still recognize that key's QR offline. A forged hint
can cause a targeted failed pull. The signature, selector and server checks remain necessary.
Keep the hash, selector, QR and cookie out of traces.

The server can disable automatic approval and rechecks it on response. The mobile app
enforces local confirmation separately. The current server does **not** distribute a fresh
per-integration biometric minimum or attest a biometric event. An automatic audit entry
identifies the signed response mode. It cannot certify user intent, presence or the final
application session. See [mobile policy scope](../ezkey_mobile/docs/MOBILE_LOCAL_AUTH_POLICY_AND_AUDIT_FUTURE_WORK.md).

| Check | Evidence to require |
|---|---|
| Routing | Shared fixture, reused digits, same-service accounts, other tenants, missing or duplicate keys, administrator exclusion, Detail scope, multiple QRs and abandoned scans. Count pulls and activity writes. |
| Consent | Opt-in off/on, protected/standard, cancellation, unreadable settings, capability unavailable, disabled during the attempt, lost response and immediate opt-out. |
| Session | Fake-clock boundaries at 30/90 days, two users on one computer, swapped cookies, concurrent waits, cancel and forget during wait, rollback on write failure. Inspect both sessions and associations. |
| Physical devices | Try the real camera, glare, system prompt and cancellation, screen reader warning before capture, then turn off and rescan. Record Android, iOS simulator and physical iPhone separately. Debug paste does not test optics. |

### Recorded runs

One entry per device class. It states what ran, not what is claimed beyond it, and holds for the
build named in it only. Pulls are counted on the Auth API; attempt states come from the attempt row.

**2026-12-18, iOS simulator, `82cc53bcd`** (`main` after #1920 and #1921). Xcode 27.0, iOS 27.0,
Debug build, clean-start stack, Auth API over HTTPS through a named tunnel, Demo Login in a
scripted browser, simulated Face ID, debug paste in place of the camera. An earlier pass on
`207cfb8c0` (HTTP on `localhost`, partial rebuild) gave the same card and automatic results.

- **Hint parity:** the vector in [Wire format](#wire-format-and-cross-reader-fixture) gives the same
  hint in Jest and in an independent recomputation. Stored public keys are SPKI base64 with padding.
  Their hash is unchanged after each scan, so no key is generated on the scan path.
- **Card, fresh browser:** 1 pull, 1 respond, `autoAccepted` false, browser session opened.
- **Automatic, known browser, option on:** 1 pull, 1 respond, `autoAccepted` true, session opened.
- **Known browser, option off:** card shown, 1 pull, 1 respond, `autoAccepted` false.
- **Typed code, known browser, option on:** the card is required, 1 pull, 1 respond.
- **Wrong account** (the *Detail scope* check of the Routing row): one account's QR in another
  account's Detail scanner makes 0 requests and leaves the attempt pending. The same QR from Home
  makes 1 pull, to the right account, and 1 respond.
- **Protected approval:** a refused Face ID sends nothing, and a later valid one sends 1 respond.
  Cancelling the system sheet sends nothing and shows the "not sent" message. *Try again* restores
  the card without a second pull. Cancelling while turning the account option on leaves it off.
- **Forget all browsers:** the other browser's session ends (401), the invoking session stays, and
  the formerly known browser then shows the card.
- **Not covered:** camera optics, glare and optical ambiguity; physical iPhone; Android (emulator and
  device); lost reply through a proxy; screen reader and keyboard. Face ID was simulated, so the
  sensor and the system prompt wording on hardware are unchecked.

Design history and test owners live in [ADR-0021](../product-docs/global/architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)
and the [implementation brief](../product-docs/global/backlog/TB-2026-12-17-qr-sign-in-fluid-path.md).
