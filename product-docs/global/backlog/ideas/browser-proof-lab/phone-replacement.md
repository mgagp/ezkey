# F3 · Does the browser stay trusted when the phone changes?

**Marc chose option 3 for [Lab A, #2005](https://github.com/mgagp/ezkey/issues/2005)
on 2026-12-30.** Keep the browser key and suspend its authorization when the
mobile credential changes. Only a separate trusted operator check can authorize
that same key again. Full independence of the two lifetimes remains a future
design option. This is a lab decision awaiting implementation and evidence.

## What we want to establish

Alice opens her own application in paired profile A. Someone else's profile B
initiates a separate flow and its genuine QR reaches Alice. Even if her phone
approves B, **B must receive zero new sessions**. A's own proof for A must
not help B. Verify this before and after a phone change.

The browser observes an authenticated application origin and signs a fresh
challenge from its own login. The issuer knows which local flow and account
that attempt belongs to. Core checks both proofs against that attempt. This
argument depends on honest endpoints, an intact browser and extension, and
confidential proof and flow material. A reverse proxy such as Caddy can be a
legitimate part of the deployment. Counting network intermediaries cannot
identify the recipient of a session.

A signature says that the key was used. It cannot prove that only one browser
exists, that the user is physically present or that the session remains bound
to that key after issuance. A browser profile may share cookies across tabs.
The test concerns a new session for an authorized flow. Keep the issuer count
and both profiles' identity checks as the evidence. See the distinction between
verifier name binding and channel binding in [NIST SP 800-63B-4 §3.2.5](https://pages.nist.gov/800-63-4/sp800-63b.html#phish).
This experiment makes no conformance claim.

## Three lifetimes

| Object | What changes on phone replacement |
|---|---|
| Mobile credential | Retire the old credential. A new key must complete its own trusted enrollment. |
| Login attempt | End the old credential's outstanding authority, including accepted but unconsumed attempts. Start fresh even if the same browser key remains eligible. |
| Browser pairing | Keep the private key on the healthy laptop and the trusted public reference at the verifier. Suspend use at reset or revocation. A new authorization can cover the same key. |

An Admin reset reuses an enrollment row and clears the old device public key.
An ordinary user's re-enrollment creates a new row linked to a revoked source.
See [lifecycle governance](../../../../../docs/LIFECYCLE_GOVERNANCE.md) and
[re-enrollment API](../../../../../docs/ENDPOINT.md). The same enrollment ID
can span two mobile keys. A replacement link records lineage, and
`userIdentifier` can change or be shared. None alone establishes that the
application account is the same. [Demo's local account generation](../../../../../ezkey-demo-login/src/server/db.ts)
can invalidate local flows, but Core cannot infer it from a username.

Scope an authorization to the trusted issuer, tenant, integration, account
incarnation, exact HTTPS origin and browser key generation. Include the real
admin scope even when MFA uses the system integration. Check the live parent
chain. A temporary suspension blocks use while suspended. Replacing a credential
is a separate event. Decide how the issuer and Core establish account continuity
before allowing any automatic carry-over.

## Compare the same event

Alice has her original healthy laptop and a new phone. The original phone has
been retired. The operator can verify the account and the application origin.

| Choice | First sign-in on the laptop | Benefit | Failure to guard against |
|---|---|---|---|
| 1 · Independent lifetimes | After mobile verification, A signs a fresh B2 login with the existing key. | No operator work. A pre-existing browser key remains an independent barrier even if somebody else obtained recovery material. | A stale, shared or compromised profile stays eligible. Requires reliable account continuity across both replacement paths. |
| 2 · Require a new key | Generate and supervise a new local key before B2. | Clear break when the laptop or profile might also be affected. | Every routine phone change creates a new first-pairing ceremony, operator work and potential lockout. A weak re-pairing process can erase the protection the old key provided. |
| **3 · Keep the key, suspend authorization** | After mobile verification, an operator confirms the same key and target. A fresh B2 login proves possession. | Preserves key continuity without automatic transfer. Reuses controlled setup. | Requires a trusted prior record, operator access and an independent check. Reading a value from the recovery page alone is insufficient. |

## Option 3 in Lab A

Apply [Where to stop](../../../design-principles.md#where-to-stop). Regenerating
the key on Alice's healthy laptop adds no evident protection against this relay.
Removing the continuity check could give the former holder of a reassigned
account a still-eligible browser. That alone cannot authorize a login, but a
relayed approval by the new holder could then complete both proofs. Keep the
check while reliable continuity across both replacement paths is unproven.

1. **Suspend at retirement.** Reset or revocation ends the old authorization
   at the verifier, even if the enrollment ID stays the same. Invalidate outstanding
   attempts and exclude any started while suspended. A credential generation check is
   one possible implementation. Ordinary temporary deactivation remains separate.
2. **Verify the new mobile credential.** [Recovery](../../TB-2026-12-28-central-browser-proof.md#admin-recovery-and-first-access)
   and successful verification issue zero sessions and leave the browser suspended.
3. **Confirm locally.** Through an independent host-local fixture, compare the
   full SHA-256 fingerprint of the DER SubjectPublicKeyInfo in the extension
   toolbar with the trusted record from [first pairing](first-pairing.md#first-lab-boundary).
   Confirm the same account incarnation and scope above. Recheck live eligibility,
   the current replacement credential and absence of key revocation at commit.
   A second reset, a changed target or a conflicting import invalidates the check.
4. **Authorize once.** Grant only that key a new authorization for this lifetime.
   Keep the previous grant retired. Allow at most one eligible key per target.
   Confirmation grants zero sessions. Require a [fresh B2 login](../../TB-2026-12-28-central-browser-proof.md#browser-proof-transport)
   with both proofs. Never reopen first import or an old wait. No new public API.

```mermaid
flowchart TD
    R[Phone credential reset or replaced] --> E[End old attempts and block the old association]
    E --> M[Verify replacement phone. Browser still suspended]
    M --> H{Original profile still trusted?}
    H -->|Compromise suspected| K[Revoke browser key and require fresh supervised setup]
    H -->|Unknown| S[Stop until independently verified]
    H -->|Yes| T{Same account, scope, origin and prior fingerprint confirmed?}
    T -->|No| S
    T -->|Yes| P[Operator confirms live target and same key. Zero sessions]
    P --> B[New B2 login with fresh browser proof and mobile approval]
    K --> B
```

Option 3 treats a planned phone upgrade and emergency recovery alike
in the first lab. A label such as "planned replacement" is weak evidence if
the caller can choose it. A later experiment could test a transfer authorized
by both the still-valid old device and the paired profile before retirement.
It would need its own trust and failure analysis.

The comparison value must come from a record trusted before recovery. A matching
fingerprint alone does not establish that a workstation is safe. If the profile
is suspected compromised, revoke it and require independent fresh setup on a
healthy workstation. If the prior record, key or authority is unavailable, stop.
Neither a recovery code nor control of the new phone can authorize a new browser.
A sole operator needs host-local access independent of an Admin session. Losing
it can mean lockout in this lab.

## Evidence that would change the decision

- Compare all choices against the same typed and scanned relay case where
  supported. A new phone alone must never qualify unpaired B. Never use IP
  similarity, a matching label or `knownBrowser` as evidence of continuity.
- Test a pending wait and a mobile approval still awaiting joint authorization
  across reset. Neither may produce a new session afterwards. Check the Admin
  issuance transaction and the separate
  Demo decision-to-commit window described in the [brief](../../TB-2026-12-28-central-browser-proof.md#decision-rules-and-failure-behavior).
  Document the timing boundary instead of assuming a distributed transaction.
- Exercise Admin reset with unchanged row ID, user re-enrollment with a new
  ID, account recreation under the same name, ambiguous identifiers, a changed
  origin, a revoked key and concurrent import. No silent reassignment.
- For option 3, require zero sessions through confirmation. After it, one
  fresh B2 login should yield exactly one session for A. Confirm that a wrong
  fingerprint, uncertain scope or cancelled confirmation changes no trust.
- Count operator steps, downtime and loss of access. Revisit retention only
  if stable account continuity is demonstrated and supervised confirmation
  costs more than its measured benefit. Revisit fresh keys when device or
  workstation compromise is plausible.

**Leave option 1 open.** Independent lifetimes would let the browser grant
survive replacement for the same account. Each new login would still require
both current proofs. Show how the issuer and Core agree on the continuing
account, exclude reassignment, respect separate revocation and reject old
attempts. Compare the same relay outcomes and operator burden before changing
the decision. Lab A has one rule, with no runtime switch or recovery fallback.
