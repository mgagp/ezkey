# First browser pairing and the limits of a QR

Design discussion for the [browser proof lab](../I-2026-12-25-browser-proof-lab.md).
The [Lab A design](../../TB-2026-12-28-central-browser-proof.md) starts with a
trusted local import. The remote ceremonies below are alternatives for later study.

## What grants trust?

Alice has an active mobile enrollment and a fresh, trusted extension. When a separate
operator participates, they must identify Alice independently and have authority
over the target account. A lab
configuration supplies the pairing service and the permitted application origin
before any QR is read. HTTPS authenticates the service. A key delivered for the
first time inside its own signed response cannot independently establish its identity.

In pure TOFU the first association wins. The controlled setup below supplies the
first key through a trusted handoff. Later logins rely on continuity of that key.

## First lab boundary

**Proposed scope, 2026-12-28.** Test recurring web sign-in after a trusted first
association. Treat the first key as a controlled input. The experiment asks whether
a valid mobile approval can open a session for a different, unpaired initiator.

> Given a correctly paired browser profile and intact trusted components, the
> intended outcome is that a relayed sign-in QR or code and a valid device approval
> cannot issue a new session to an unpaired browser. The experiment assumes correct
> first pairing. It provides no evidence of physical proximity, secure remote
> enrollment or general phishing resistance.

This is a test objective. The [current QR flow](../../../../../docs/QR_SIGN_IN.md#limits-and-evidence)
has no such browser proof. Report actual outcomes per issuer and client once tested.

1. On a controlled workstation, open the installed extension from the browser's own
   toolbar. Generate a separate profile key for each account and exact application
   origin. Use a trusted local operator to import the public key into the selected
   verifier. Compare the full public-key fingerprint with the extension's own display
   and verify the target account, integration and origin before enabling it. Record
   the verified public key and target in the trusted local fixture, outside logs
   and test reports. Reject an existing association. Close the setup path before
   testing. A single self-hosting operator can do this under the same physical
   setup assumption. [Phone replacement](phone-replacement.md#option-3-in-lab-a)
   uses a separate check against this prior record.
2. Follow the [first access and recovery decision](../../TB-2026-12-28-central-browser-proof.md#admin-recovery-and-first-access)
   for the first Global Admin. Exercise Admin UI as a protected login target and Demo Login
   as an integrating application. Use Demo Device in a separate profile. A clean
   Docker run tests protocol behavior, while camera use and human recognition of
   the extension require a separate walk.
3. Inspect the registered key before each run. Compare fresh sessions in two
   profiles on two HTTPS origins. Count new sessions at the issuer and check
   each profile's `/me`. Test a valid paired login, an approved unpaired attempt,
   crossed flows in the same profile, missing proof, cancellation, expiry and
   concurrent waits. A valid flow issues once even with concurrent waits. Invalid
   flows must issue zero sessions, including through alternate routes. A wrong initial key invalidates
   the setup. Correct the fixture before interpreting any sign-in result.

Keep remote invitations, pairing QR, six-digit operator confirmation, new mobile
pairing messages and policy switches outside this first run. The earlier
[administrator-assisted ceremony](#supervised-walk) is an alternative to evaluate
if an operator must authorize a profile remotely.

## What a relayed QR hides

Imagine a valid pairing request for profile B. The phone sees the same QR bytes,
server-authenticated context and proof of possession whether B displays its QR
directly or another screen displays a copy. The phone can identify the candidate
key exactly in both cases. It has received no independent observation of the local
profile A. The account, expected origin and freshness can all be correct for B.
Comparing two values taken from the same relayed content has the same limitation.

Copying A's own QR leaves A's key selected. Substituting B's complete valid request
can register B if the user approves it. Future proof checks would then trust B.
The registered key is the first observable to inspect in a pairing experiment.

See [RFC 8628 §5.4](https://www.rfc-editor.org/rfc/rfc8628.html#section-5.4) on
remote authorization and [CTAP 2.2 §11.5](https://fidoalliance.org/specs/fido-v2.2-ps-20250714/fido-client-to-authenticator-protocol-v2.2-ps-20250714.html)
for a design that adds a Bluetooth proximity signal to a QR exchange. Neither a
matching IP nor a generic Bluetooth observation identifies the intended profile.

## Two experiments before a policy

Marc considers an authorized administrator a plausible source of trust and wants
to explore a role for the user's existing mobile enrollment (2026-12-28).

1. **Trusted setup, then sign-in.** Use the [first lab boundary](#first-lab-boundary)
   above to isolate the session decision.
2. **Device-authorized first pairing.** If self-service enrollment is allowed,
   the existing device can authorize the account's first browser key without an
   administrator present. Test the independent local step below on a separate
   clean baseline before extending any claim to pairing. An organization may
   separately require an administrator to open the invitation.

Treat the choice as an experimental variable. Decide after both walks whether to
retain a single ceremony or offer a policy. If a run requires device consent, a
missing device, timeout or older client must leave the key inactive. Pin the
required authority when the invitation is issued and reject a subsequent downgrade.

### What the device would approve

After the extension proves possession, it displays a pairing-specific QR in its
own UI. The device uses its enrolled service address to retrieve the frozen
candidate and verifies the authenticated context. Require an exact match between
the locally presented key reference and the server's candidate. Show the account,
origin and durable consequence, for example **Allow this browser for future
sign-ins to login.pme.example?** Require an explicit decision even when automatic
QR sign-in is enabled.

The signed decision must identify the pairing purpose, enrollment, account,
integration, origin, candidate key, one-time ceremony and expiry. Refuse a normal
[sign-in decision](../../../../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md) here.
The Auth API verifies the enrolled device's decision. Activation requires all
current eligibility checks, any mandated operator authorization and evidence
linking the candidate to the intended local profile.

**Candidate for a later walk.** After scanning, the phone shows a fresh one-use
return value specific to the frozen candidate. The user opens the installed
extension from the toolbar and transfers the value there. The extension can only
complete its own locally initiated ceremony with the key it generated. It cannot
import an external request to finish. The server requires the same ceremony, a
proof from that exact candidate key bound to the return value and explicit device
consent. Keep the return value unavailable to the candidate over its network
channel. Set entropy, lifetime, attempt limits and error behavior before testing.
The earlier six-digit callback serves a different purpose.

| Test observation | Expected result under these assumptions |
|---|---|
| Phone selects A and the user returns the value to extension A | Only A may activate after consent. |
| Phone selects B, user returns the value to A | A cannot finish B. B lacks the return value. Neither activates. |
| A has no local ceremony | Stop. No activation and no fallback to a web form. |
| User also sends the value to B or enters it in a web page that relays it | B may satisfy the checks. The design depends on a trusted human transfer and gives no physical proximity guarantee. |

The return step is a research candidate. Before claiming resistance to a relay of
the entire exchange, require an independent trusted association or a proximity
mechanism bound to this ceremony and evaluate its own relay limits.

**Self-hosted by one person.** The administrator and the user may be the same
person. Reading digits back to oneself adds no independent identity check.
An already enrolled phone can provide a distinct key and a separate approval
surface. Check who can replace the enrollment, reset access or weaken the policy
before claiming that an operator cannot act alone. Treat first administrator
bootstrap separately, since it may precede any trusted administrator session.

### Why the name stays specific

Keep `browser` in candidate API names such as `browser-pairings`. The trusted
participant observes the top-level HTTPS origin and acts in a browser profile.
The [PAM experiment](../../../../../ezkey-pam/README.md) also creates and waits
for an Ezkey attempt, but sshd invokes PAM on the server. There is no browser
origin in that exchange. Revisit only if a concrete SSH use case calls for
binding an approval to the initiating SSH session. Keep the two contracts separate
while the shared requirement is still hypothetical.

## Supervised walk

Use [mobile bind and verify](../../../../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md)
as a reference for purpose-specific proofs and explicit outcomes. Give the browser
its own invitation, key and lifetime. The existing mobile enrollment remains usable
throughout pairing. A protected account with no paired browser cannot start a normal
web session.

```mermaid
sequenceDiagram
    actor A as Authorized operator
    participant S as Ezkey pairing service
    participant E as Alice's extension
    actor U as Alice
    A->>S: Create invitation for one account and origin
    S-->>A: One-use invitation
    A->>U: Hand over invitation through trusted channel
    U->>E: Open extension and import invitation
    E->>S: Bind with invitation
    S-->>E: Context and fresh challenge
    E-->>U: Show service, account and exact origin
    U->>E: Pair this profile
    E->>S: Verify with public key and signed pairing context
    S-->>E: Pending operator confirmation and six digits
    E-->>U: Display digits in extension UI
    U->>A: Read digits during independent callback
    A->>S: Confirm exact pending key with those digits
    S-->>A: Active or refused
    E->>S: Read outcome with proof of the same key
    S-->>E: Final outcome for this association
```

1. **Invite.** In Admin UI the operator chooses the account, integration and a
   configured origin. The server checks authority and creates a short-lived,
   high-entropy, one-use invitation. For discussion, use 128 random bits and a
   five-minute deadline. A QR or copyable string carries the same opaque value.
   Keep it out of URLs, logs and analytics. The invitation cannot redirect the
   extension or supply a new trust anchor.
2. **Bind.** The extension imports the invitation in its own UI and contacts its
   configured service. The server reserves one ceremony and returns its identifier,
   account and service context, target origin, expiry and fresh challenge. The
   extension checks the configured origin and asks Alice to confirm the context.
3. **Verify possession.** Generate the profile key locally. Sign a purpose-specific
   message binding the invitation, ceremony, challenge, account, tenant, integration,
   origin, expiry and public key with its algorithm. The server reconstructs the
   context, verifies possession and freezes exactly one candidate. Define the wire
   encoding at contract review. A successful proof alone leaves the key pending.
4. **Confirm identity and intent.** After freezing the candidate, Ezkey draws six
   random digits for that record and returns them only to the extension in the
   successful verify exchange. Alice opens the extension herself and reads its
   digits during a callback to a previously known contact. The operator checks
   Alice's identity, account and origin and enters the digits in that record in
   Admin UI. The console never prompts the operator with the expected answer.
   One wrong submission ends this invitation. Limit fresh invitations too.
5. **Activate once.** In one transaction recheck operator authority, live account,
   scope, deadline, key, confirmation and absence of an active association. Consume
   the invitation and activate the key. Send an independent notification and allow
   immediate suspension. A signed status read recovers a lost final acknowledgment.
   Pairing creates no session. Require a fresh browser proof and an ordinary mobile
   approval for the first login.

The six digits connect a conversation to one frozen candidate. Anyone controlling
that candidate can read them. If Alice reads them from an email, a shared page or
another person's screen, the identity check loses its link to her local extension.
An operator who can fabricate both sides of the ceremony is trusted by this option.
For reference, NIST specifies much longer binding codes in its cross-endpoint model,
and cautions against email delivery. Its requirements inform this design without
establishing conformance. See [NIST SP 800-63B-4 §4.1.2](https://pages.nist.gov/800-63-4/sp800-63b.html#binding)
and [RFC 8628 §5.4](https://www.rfc-editor.org/rfc/rfc8628.html#section-5.4).

## Decisions for the administrator-assisted alternative

| Question | Candidate and consequence |
|---|---|
| Who authorizes a key? | Start with a Tenant Admin pairing a user of that tenant. Use a Global Admin for an administrator in the pilot. Recheck the target administrator's actual tenant, including when mobile MFA uses the system integration. Decide whether any administrator may unilaterally authorize a user key. |
| How is the first Global Admin paired? | Use host-local supervised public-key import for the initial profile and the existing mobile bootstrap. Close the initial import atomically after use. Establish the first protected Admin session before issuing other invitations. Exercise this separately from the ordinary console path. |
| Which channel is trusted? | A supervised handoff on a known workstation is the baseline. A remote variant needs an independently authenticated callback. Use email or SMS for scheduling or notification. A forwarded QR and digits on the same screen share provide little independent assurance. |
| How does Demo Login learn the decision? | Compare an authenticated Integration API lookup of the active key and version with central proof verification. Scope to integration, stable account incarnation and origin. Define how the local account generation maps to Ezkey, what happens on revocation during wait and how stale results are refused before selecting either design. |
| What if the operator is untrusted? | Test the [device consent variant](#what-the-device-would-approve) against the operator's actual powers over enrollment, recovery and policy. |
| What if an invitation is claimed twice or abandoned? | A single candidate may progress. Expiry, cancellation, mismatch and loss of the comparison value require a fresh invitation. A stale confirmation must fail. Scope retries to the same operation. A second key never silently replaces the first. |

## What would change our mind?

Compare direct supervised import, the ceremony above and a device-confirmed variant.
Count the human steps and what each participant must trust. Reject any design in
which the wrong key becomes active when Alice follows the prescribed procedure.
On a clean stack use two profiles, two origins and Demo Device in a separate context.
Inspect the authoritative key record and each profile's session after confirmation,
failed confirmation, cancellation, concurrent claims, a lost reply, account recreation
and loss of operator authority. Check both typed and scanned login paths where
supported. An approved device decision with an unpaired initiator must yield zero
sessions. Record failures separately for pairing and for login.
