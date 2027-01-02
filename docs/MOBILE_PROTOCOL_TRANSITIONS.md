# Mobile protocol transitions

How a change to the Auth API ↔ mobile protocol ships without stranding the installed apps. The
decision and its reasons are in
[ADR-0023](../product-docs/global/architecture-decisions.md#adr-0023--one-previous-protocol-generation-stays-supported-for-mobile-clients).
This page owns the working method.

A **generation** is one incompatible wire contract between the device and the Auth API. It is not a
product version: most releases do not change it.

| Generation | Contract | State | Pinned clients |
|---|---|---|---|
| 1 | The 0.3.x contract | Current | Automated: `ezkey_dart` at tag `v0.3.1`. Android: [`versionCode` 12](../ezkey_mobile/docs/play-release-notes/vc12-0.3.0.md). iOS: no 0.3.x build in the [TestFlight ledger](../ezkey_mobile/docs/IOS_TESTFLIGHT.md#upload-history) yet |

**Pinned clients** represent a generation in the tests. They are fixed when the generation ships and kept
until it is retired. "The previous release" is not a substitute: during a window, the latest release
can already be N+1 while N is still supported.

Clients older than 0.3.0 are outside the method. Nothing is tested or repaired for them.

## 1. Classify the change

Ask this in the design and again in the PR:

> For each supported generation, which flow in the distributed iOS and Android apps still works against
> the proposed server, what changed on the wire or in behavior, and what proves it?

| Class | Meaning | What to do |
|---|---|---|
| **Compatible** | Every flow of the installed apps still works unchanged | Ship normally. No new generation. |
| **Coexistence** | An established flow would break | New generation. Follow sections 2 to 6. |
| **Security cutover** | Keeping the old contract is unsafe | Follow section 7. |
| **Forced re-enrollment** | Existing enrollments cannot continue, for example because the old device keys are no longer accepted | Stop: Marc decides. The window does not cover it. |

Look beyond the OpenAPI diff. A break can also come from a signed string, an accepted value, a status
code or error type, a new required field, a QR format, or the edge schema (API Shield). An optional
field is compatible only when its absence keeps today's behavior.

## 2. Add N+1 beside N

- The server handles N and N+1 on the same routes. The request selects **one** generation, and one
  signed contract applies to it. A failed verification is final: never retry it as the other generation.
- Every device-signed string that changes meaning in N+1 is distinct from its N form, so changing or
  removing the unsigned marker cannot turn one into the other.
- When a string signed by the server changes, the device-signed string of the same operation changes
  too, even if the request is otherwise identical. If the marker is lost, the device signature then
  fails before anything is recorded. Otherwise the server could record a decision whose result the app
  cannot verify.
- Some operations carry no device signature. For each one that N+1 changes, name in the PR the first
  write that cannot be undone, and what stops a request read as the wrong generation from reaching it.
  Bind is the main case: its body is one proof token, so an N+1 bind without its marker looks like an N
  bind. The N+1 body then carries a field of its own, and the server refuses that field when the marker
  does not say N+1.
- An existing enrollment works in both generations. If it cannot, the change is a forced
  re-enrollment (section 1), not a coexistence change.
- Keep the N code easy to delete, and open the issue that retires it in the same PR.
- An app build speaks one generation. It does not carry both. The only exception is reading QR codes.
- **QR codes: read first, issue later.** The app reads a QR code before it can send the marker, and the
  server does not know which app will scan it. When N+1 changes the sign-in or the enrollment QR
  format, the N+1 app reads both formats and the server keeps issuing the N format until N is retired.
  A new format is therefore of no use during the window: do not make N+1 depend on it.
- **One edge schema for both generations.** The generated schema accepts N and N+1 requests. A field
  that only one generation requires is optional in the schema, and the server enforces it for that
  generation. A request that the edge blocks never reaches the server, so the app gets a Cloudflare 403
  and not the message about generations.

The marker is the `Ezkey-Protocol-Generation` request header, read since v0.4.0 (#2036). Its values and
its error are owned by [`ENDPOINT.md`](ENDPOINT.md#protocol-generation). To add N+1 on the server, start
from `ProtocolGenerations.SUPPORTED`. Keep the header free of any enum in the OpenAPI document, so the
edge lets an unknown generation reach the server.

## 3. Prove it

Fill this table in the PR. Name the exact client builds (tag, `versionCode`, Apple build number).

| Client | Server | Flows | Expected |
|---|---|---|---|
| N | N+1 | Existing enrollment: approve, decline, scanned QR | Works |
| N | N+1 | New enrollment: bind, verify | Works |
| N+1 | N+1 | All of the above, on an enrollment made with N and on a new one | Works |
| N+1 | N+1 | If a QR format changes: scan the old format and the new one | Both are read |
| N+1 | N, 0.4.0 or later (reads the marker) | Any | Clear message: this server must be updated. No state change |
| N+1 | N, 0.3.x (ignores the marker) | Any | Not guaranteed. Accepted risk, see below |
| Unknown generation | N+1 | Any | Refused before any state change |

**Accepted risk: 0.3.x servers** (Marc, 2026-12-31, #1966). A 0.3.x server ignores the marker, so it
processes an N+1 request as generation 1. It can change state before the app finds the answer
unusable: for example, a bind consumes the invitation, and the enrollment then needs a new one. The
app may also show a generic error. No adopter runs 0.3.x, so N+1 apps do not add a check for it. The
changelog of the first N+1 names 0.4.0 as the oldest server that refuses cleanly.

Minimum evidence:

- The pinned automated client of **each** supported generation against the new server: the
  `ezkey_dart` end-to-end suite (`bin/ezkey_e2e.dart`) at the tag of that generation, run from
  `git archive <tag> ezkey_dart`. Rehearsed in #2036: the `v0.3.1` client, which sends no marker, passed
  22 of 22 cases against the server that reads the marker. `ezkey_dart/scripts/e2e.sh` expects the
  default container names; for an isolated stack, call `scripts/dart-docker.sh --network` directly.
- Protocol results reported apart from the rest. That suite also provisions through the Admin API and
  compares its payloads with the running Crypto API. A failure in either is not a protocol failure, and
  it does not count as a pass: run the protocol cases another way.
- Fixed test vectors for the signed strings of both generations, in both directions (device and server).
- Negative cases for each operation that N+1 changes. The server refuses, and records no decision, when
  the marker is missing or names the other generation, when a signed segment is altered, or when a
  required field is missing. The client refuses an altered server signature.
- One pass with the pinned N app on Android and on iOS. The Dart suite does not show how a shipped app
  behaves. If a platform has no N build, say so: there is nothing to prove there.

## 4. Deploy the server, then ship the apps

1. Deploy the server, then upload the edge schema that accepts both generations. Follow the
   [community upgrade playbook](lightsail/community/UPGRADE-PLAYBOOK.md), which owns this order.
2. Delete the old schema, on Marc's go, as described in
   [*Replace a schema*](cloudflare/auth-api-schema-validation.md#replace-a-schema-upload-new-then-delete-old).
   While both are active, the old one can still block N+1 requests.
3. Through the public hostname, with the new schema alone and mitigation on **Block**, check an N app
   and an N+1 build. Do not publish N+1 before both pass.
4. Say in the [changelog](../CHANGELOG.md) that self-hosters must update the server before their
   users receive the N+1 app, and that servers older than 0.4.0 cannot refuse it cleanly (section 3).
5. Record the rollback target in the deploy ledger
   ([`DEPLOYED.md`](lightsail/community/DEPLOYED.md)): the last server commit and edge schema that
   passed step 3 together.
6. Publish Android and iOS independently. Neither waits for the other.

An app store can update a phone before a self-hoster updates the server. That person cannot sign in
until it is. From server 0.4.0, the app says that the server must be updated. Revisit this limit at
the first adopter.

### Rollback once N+1 is published

As soon as one store has distributed N+1, a server that speaks only N locks out every updated phone,
and the older app cannot be pushed back to them. From then on:

- Roll back only to a server and edge schema that speak **every generation still supported**, or fix
  forward. During the window, that means both N and N+1. On the first N+1 deployment there is often no
  earlier one, so expect to fix forward.
- Never bring back a generation withdrawn by a security cutover (section 7).
- Going back to an N-only server withdraws N+1. Marc decides, and users are told what stops working.
- Before publication, the ordinary rollback of the playbook applies.

## 5. Open the window

The window opens on the day N+1 is available to **both** mobile audiences. Announce the retirement of
N on that day, with its earliest date. The window lasts at least **30 days**.

## 6. Retire N

Retire N when all of these are true:

- N+1 is available to both audiences and the window has elapsed.
- The retirement was announced.
- The remaining use of N was looked at and its impact accepted. Read the counter described in
  [`ENDPOINT.md`](ENDPOINT.md#protocol-generation). Only the `docker-dev` profile exposes `metrics`, so
  turn it on for the observation period, on the internal management port:
  `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,info,metrics`. The counter is per node and starts
  again at zero on restart.

Then remove the N handlers, tests, edge schema and documentation in one PR, and update the generation
table above. If N+1 has a new QR format, the server starts issuing it in that PR. Later app builds stop
reading the old format once no invitation or sign-in request that carries it can still be used.

An N app then gets the "app must be updated" message (builds made before #2036 cannot show it). For
that message to reach it, the edge schema must still let the N request through. If it cannot, say so in
the retirement announcement. N+2 cannot ship before N is retired: the server never handles more than
two generations.

## 7. Security cutover

When N itself is unsafe, the window can be shortened or skipped. Marc decides. Record the reason, tell
operators and users what to do, and have the N+1 builds ready on both platforms first when the risk
allows it. Publish through the [security policy](../SECURITY.md).
