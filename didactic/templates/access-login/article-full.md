---
title: "Ezkey protocol trace — enrollment, verify, MFA (access login path)"
audience: "Experienced API developers revisiting Ezkey’s signed enroll + auth posture"
scenario: "access_login_accept_or_reject_via_run_yaml"
---

# Ezkey enrollment and authentication — access-login trace

This article reconstructs one complete **integration access** exchange from a single capture session: an operator issues a pending enrollment, a handset binds and verifies itself, then that same handset approves a sign-in request for the integration. **Recording context:** a disposable lab stack where Admin API, Auth API, and Crypto API were reachable together (typically **9080 / 8080 / 9090** on the workstation that produced this file).

The point is **not** to dump raw JSON and call it documentation. The value here is the stitched reading path: **who acts**, **which UTF‑8 canonical line is signed**, **which key verifies it**, and **what trust decision follows** at each step. Canonical signing lines appear **verbatim** beside the cryptography helper excerpts; no companion reader kit is assumed.

**Lab versus production crypto path:** excerpts labeled **Crypto API** reproduce the same **deterministic canonical strings** (pipe-separated UTF‑8 lines) that a shipping mobile client builds and signs locally. Production devices **never** delegate those steps to Ezkey Crypto API—the service exists in the lab **only** to make payloads inspectable beside the REST traffic. Admin API and Auth API traffic match real deployments.

## What this trace covers (and what it omits)

**On the wire here:** credentials issued with a **Global or scoped-admin Bearer token** via **Admin API**—**pending enrollments** tied to **`integrationId`**, then **authentication attempts** initiated the same way. A **simulated device** consumes **bind**, **verify**, **pending**, and **respond** on **Auth API**. The story is the one Ezkey serves: a person approves an access to an integration that they have just requested.

**Intentionally off-screen:** fetching the bearer used to call Admin API through **passwordless operator login** (device approval flows). Those steps run **outside** this transcript—they never occupy an enrollment payload line below. Likewise, enrolling the administrator’s personal MFA posture for console access is **a different storyline** than the integration-scoped credential shown here.

**Out of scope for this choreography:** provisioning an integration exclusively through **tenant API keys** or driving every issuance call from integration credentials—the capture below keeps **operator Bearer automation** explicit so the cryptography stays observable.

---

## Scope and posture

Enrollment **activation** binds a pending credential to hardware (via proof-token possession), **verifies** the device signing key against the enrollment challenge, then treats the row as usable. Separately an **authentication attempt** expresses MFA demand: an integrating backend creates the attempt and shows its **code** on the initiating screen; the person types that code on the handset, which **pulls** the attempt holding it and emits a signed decision. No notification is pushed to the handset. In this template the decision is framed as a straightforward **sign-in or access approval** for the integration.

**Algorithms:** Integration authorities sign fixed canonical lines with **Ed25519**. Device attestations rely on **EC P‑256 ECDSA** over deterministic strings—clients never authenticate by blindly signing opaque JSON blobs.

### Outline

| # | Actor | Functional step |
| --- | --- | --- |
| 1 | Operator API | Create enrollment; follow with administrative **GET** to pull **proof token** and challenge—the create envelope alone routinely omits the proof token operators need downstream. |
| 2 | Simulated device | **Bind:** redeem proof token for integration metadata plus integration-signed **`enrollmentBindPayloadSignedByIntegration`**; verify integration Ed25519 before interpreting fields. |
| 3 | Device + oracle | Build bind canonical UTF‑8 line; verify Ed25519; mint device keypair; derive verify-device canonical line; ECDSA-sign for Auth API `/verify`. |
| 4 | Auth API | Approve enrollment when policy allows and return integration-signed **verify-result**. |
| 5 | Simulated device + oracle | Fetch enrolled **`instance-info`**, rebuild the canonical `INSTANCE_INFO` payload, and verify the integration Ed25519 signature before trusting branding fields. |
| 6 | Operator API | Create an authentication attempt (it carries a code) for the enrolled user, then a second one to show that attempts coexist. |
| 7 | Device + oracle | Fresh **device proof token**; **pending** pull signed over `deviceProofToken\|code`; verify the integration signature over `authAttemptProofToken\|authAttemptId\|code`; ECDSA-signed **respond** decision; verify the integration-signed **respond-result**. |
| 8 | Operator API (often) | **Wait** call blocks until MFA attempt settles—matching synchronous integrator UX probes. |

Each section pairs a short explanatory lead with the matching request and response payloads.

---

## Administration — issuing enrollment credentials

The operator inserts a **pending enrollment** keyed to **`integrationId`**. The **create** handshake hands back identifiers and enrollment **challenge**. **Bind** consumes **`enrollmentProofToken`**; that nonce is ordinarily revealed through the administrative **GET** shown next, rather than echoed wholesale in **create**.

Illustrative captures often label enrollments using the familiar cryptographic roster personas (**Alice**, **Bob**, **Carol**, … with realistic surnames) so payloads resemble production roster imports without inventing lore.

### POST `/api/v1/enrollments` (create)

<<<ARTIFACT admin.enrollment_create request>>>

<<<ARTIFACT admin.enrollment_create response>>>

In **create**, **`integrationId`** scopes issuance to exactly one integration record; **`name`** survives into signed payloads with integration-facing title strings. Every MFA attempt carries a short challenge code.

---

### GET `/api/v1/enrollments/:id`

<<<ARTIFACT admin.enrollment_get request>>>

<<<ARTIFACT admin.enrollment_get response>>>

**Bind** prerequisite: **`enrollmentProofToken`** is mandatory. Many stacks omit returning it verbatim on **POST create** responses; authoritative retrieval for operators feeding QR or copy channels is **`GET`** on the enrollment identifier.

---

## Device posture — bind, verify, then fetch signed instance branding

On **bind**, possessing **`enrollmentProofToken`** earns the handset integration-backed metadata bundles plus **`enrollmentBindPayloadSignedByIntegration`**. Clients rebuild the deterministic **canonical bind line**: a single UTF‑8 row with **`|`** between enrollment proof fragments, hashing aids, **`ed25519`**, integration and tenant copy, the **`isSystemIntegration`** boolean, and the optional **`adminType`** literal when the enrollment is administrator-linked. Ed25519 must validate against **`integrationPublicKey`** from the same envelope before any field becomes authoritative.

### POST `/api/v1/enrollments/bind`

<<<ARTIFACT mobile.enrollment_bind request>>>

<<<ARTIFACT mobile.enrollment_bind response>>>

The preceding JSON summarizes human-visible labels and PEM material. Integrity evidence is **`enrollmentBindPayloadSignedByIntegration`**. The paired Crypto excerpts below regenerate the canonical UTF‑8 substrate and certify Ed25519 against **`integrationPublicKey`**—matching how production SDKs wire their local crypto providers.

### Crypto API — bind canonical line and Ed25519 verification

**Helper usage:** `payload-helper` with type `enrollment-bind` materializes the canonical string; `verify-ed25519` pins that signature to the bind response’s **integration** public key and exact bytes.

<<<ARTIFACT crypto.enrollment_bind_payload request>>>

<<<ARTIFACT crypto.enrollment_bind_payload response>>>

<<<ARTIFACT crypto.enrollment_bind_verify request>>>

<<<ARTIFACT crypto.enrollment_bind_verify response>>>

---

### Device keys and verify-device canonical line (`enrollment-verify-device`)

The handset provisions an **EC P‑256** keypair (here via Crypto API `GET /keypair`; shipping apps use keystore / secure enclave surfaces). `payload-helper` type `enrollment-verify-device` concatenates `enrollmentProofToken|enrollmentId|challengeResponse|devicePublicKey|deviceKeyAlgorithm` as one canonical UTF‑8 line. **`POST /crypto/sign`** produces ECDSA over that exact string; the signature populates **`enrollmentProofTokenSigned`** on **POST `/api/v1/enrollments/verify`**.

<<<ARTIFACT crypto.device_keypair request>>>

<<<ARTIFACT crypto.device_keypair response>>>

<<<ARTIFACT crypto.enrollment_verify_device_payload request>>>

<<<ARTIFACT crypto.enrollment_verify_device_payload response>>>

<<<ARTIFACT crypto.enrollment_verify_sign request>>>

<<<ARTIFACT crypto.enrollment_verify_sign response>>>

---

### POST `/api/v1/enrollments/verify`

Auth API validates ECDSA device evidence, activates enrollment consistent with tenancy policy, then returns **`enrollmentVerifyPayloadSignedByIntegration`** attesting integration approval over the canonical **verify-result** line.

<<<ARTIFACT mobile.enrollment_verify request>>>

<<<ARTIFACT mobile.enrollment_verify response>>>

### Crypto API — verify-result integration signature

Rebuild the canonical **verify-result** line with the same tooling pattern as bind, then certify Ed25519 with the unchanged integration signing key surfaced earlier.

<<<ARTIFACT crypto.enrollment_verify_result_payload request>>>

<<<ARTIFACT crypto.enrollment_verify_result_payload response>>>

<<<ARTIFACT crypto.enrollment_verify_result_verify request>>>

<<<ARTIFACT crypto.enrollment_verify_result_verify response>>>

---

### POST `/api/v1/enrollments/instance-info`

Once enrollment is active, the official mobile path does **not** trust unsigned public branding. It calls enrolled **`instance-info`** with the same **`enrollmentProofToken`** used during bind/verify, receives deployment branding plus **`instanceInfoPayloadSignedByIntegration`**, and must verify that Ed25519 signature before applying **`authApiPublicBaseUrl`**, **`instanceName`**, **`instanceDescription`**, or **`aboutUrl`**.

<<<ARTIFACT mobile.enrollment_instance_info request>>>

<<<ARTIFACT mobile.enrollment_instance_info response>>>

### Crypto API — enrolled instance-info integration signature

The lab oracle reconstructs the canonical line `proofToken|enrollmentId|INSTANCE_INFO|authApiPublicBaseUrl|instanceName|instanceDescription|aboutUrl`, then verifies the returned Ed25519 signature with the same integration key used for bind and verify-result.

<<<ARTIFACT crypto.enrollment_instance_info_payload request>>>

<<<ARTIFACT crypto.enrollment_instance_info_payload response>>>

<<<ARTIFACT crypto.enrollment_instance_info_verify request>>>

<<<ARTIFACT crypto.enrollment_instance_info_verify response>>>

---

## Administration — opening an MFA attempt

### Authentication attempt TTL

After **POST** creating an MFA attempt the stack enforces **`timeoutSeconds`** with an absolute **`expiresAt`**. **`respond`** on the handset must conclude inside that horizon—TTL metadata for this capture fills the block below.

<<<SUMMARY_TTL>>>

Opening an MFA **authentication attempt** for a verified enrollment yields an attempt identifier and a code, **`authAttemptChallenge`**. The initiating screen shows that code; it is how the handset finds this attempt. The request carries no title or message: the person approves the sign-in they have just started.

<<<ARTIFACT admin.auth_attempt_create request>>>

<<<ARTIFACT admin.auth_attempt_create response>>>

### A second attempt does not replace the first

Anyone able to start a sign-in for the same enrollment gets an attempt of their own, with a different code. The first one stays **`PENDING`**. An enrollment holds at most three live attempts (the default); beyond that a create is refused with **`409`** and **`Retry-After`**.

<<<ARTIFACT admin.auth_attempt_create_second request>>>

<<<ARTIFACT admin.auth_attempt_create_second response>>>

---

## Device posture — pending then respond

MFA choreography reuses the disciplined pattern above: ECDSA-signed **proof token and typed code**, **pending** retrieval with **`authAttemptProofTokenSignedByIntegration`** requiring Ed25519 confirmation, ECDSA-signed **respond**, then **`authAttemptProofTokenResultSignedByIntegration`** validating the eventual integration stance over the **respond-result** canonical substrate.

### The code selects the attempt

The person types the code from the initiating screen before the handset contacts the server. The server returns the live **`PENDING`** attempt of this enrollment that holds that code, or **`204`** when none does. A successful pull moves that attempt, and only that one, from **`PENDING`** to **`READ`**. The handset verifies the integration Ed25519 signature before showing the request, which echoes the code so the person can compare it with their screen.

The code narrows what a mistake or a third party can reach; it is not an origin binding. A mistyped or stale code can select another live attempt, and a real-time phishing proxy can show the person its own code.

Cryptography snippets below occupy the same structural role handset firmware plays in deployment.

### Crypto API — device proof token, typed code, and ECDSA

Issue a fresh ephemeral **`deviceProofToken`**, join it to the typed code as **`deviceProofToken|code`**, and ECDSA-sign that line with the enrollment’s device private key. The code is therefore inside the device-signed data.

<<<ARTIFACT crypto.device_proof_token request>>>

<<<ARTIFACT crypto.device_proof_token response>>>

<<<ARTIFACT crypto.pending_request_payload request>>>

<<<ARTIFACT crypto.pending_request_payload response>>>

<<<ARTIFACT crypto.device_proof_token_sign request>>>

<<<ARTIFACT crypto.device_proof_token_sign response>>>

---

### POST `/api/v1/auth-attempts/pending`

The request carries the signed token and **`authAttemptChallengeResponse`**, the typed code. **`200`** returns **`authAttemptId`**, **`authAttemptProofToken`**, and **`authAttemptProofTokenSignedByIntegration`**. The id is the first attempt’s, not the second’s. Verify Ed25519 over **`authAttemptProofToken|authAttemptId|code`**, using the code the handset sent, before trusting any of it.

<<<ARTIFACT mobile.auth_pending request>>>

<<<ARTIFACT mobile.auth_pending response>>>

### Crypto API — pending integration signature verification

<<<ARTIFACT crypto.pending_payload request>>>

<<<ARTIFACT crypto.pending_payload response>>>

<<<ARTIFACT crypto.pending_verify request>>>

<<<ARTIFACT crypto.pending_verify response>>>

---

### Respond canonical line (`authAttemptProofToken|accepted`)

The accept/deny decision reduces to an ECDSA commitment over **`authAttemptProofToken|accepted`**. On the acceptance branch, that means the handset signs **`authAttemptProofToken|true`** and the server recomputes the exact same two-segment line before recording the result. On approval the request also repeats **`authAttemptChallengeResponse`**, which the server checks against the attempt; the code is not part of this signed line, and the person does not type it again.

<<<ARTIFACT crypto.respond_device_sign request>>>

<<<ARTIFACT crypto.respond_device_sign response>>>

---

### POST `/api/v1/auth-attempts/respond`

<<<ARTIFACT mobile.auth_respond request>>>

<<<ARTIFACT mobile.auth_respond response>>>

### Crypto API — respond-result integration signature

The JSON embeds **`authAttemptProofTokenResultSignedByIntegration`**. Reproduce the **`respond-result`** canonical string using `payload-helper` type **`respond-result`**, then certify Ed25519—closing the MFA loop exactly as integrations signed earlier segments.

<<<ARTIFACT crypto.respond_result_payload request>>>

<<<ARTIFACT crypto.respond_result_payload response>>>

<<<ARTIFACT crypto.respond_result_verify request>>>

<<<ARTIFACT crypto.respond_result_verify response>>>

---

## Administration — synchronous wait

When tooling chains **admin `/wait`**, transcripts include the blocking poll that observes Auth API attempt convergence—useful symmetry for backends that hinge UX on deterministic completion cues.

<<<ARTIFACT admin.auth_attempt_wait request>>>

<<<ARTIFACT admin.auth_attempt_wait response>>>

---

## Closing

Ezkey concentrates trust in explicit **canonical UTF‑8 scaffolding**: integration Ed25519 for integration-issued payloads, ECDSA handset math for proofs and MFA decisions, and a read-once pending handshake, selected by the code the person typed, that forces the device to bind its final decision to the exact attempt it claimed. The Crypto API excerpts prove the strings **mechanically**; production mobiles implement the identical math locally without round-tripping through lab services.
