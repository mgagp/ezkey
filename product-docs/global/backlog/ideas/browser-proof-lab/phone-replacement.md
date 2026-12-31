# F3 · Does the browser stay trusted when the phone changes?

**Open decision · 2026-12-30 · [Lab A, #2005](https://github.com/mgagp/ezkey/issues/2005).**
[Browser proof transport](../../TB-2026-12-28-central-browser-proof.md#browser-proof-transport)
and [Admin recovery](../../TB-2026-12-28-central-browser-proof.md#admin-recovery-and-first-access)
are settled for the experiment. The key lifetime rule below is a proposal.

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
| Browser pairing | The private key may still be on the same laptop. F3 decides whether the server continues to authorize its public key for this account and origin. |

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
| Retain the existing authorization | After mobile verification, A signs a fresh B2 login with the existing key. | No operator work. A pre-existing browser key remains an independent barrier even if somebody else obtained recovery material. | A stale, shared or compromised profile stays eligible. Automatic transfer needs a reliable account continuity rule across both replacement paths. |
| Retire the authorization and require a new key | Generate and supervise a new local key before B2. | Clear break when the laptop or profile might also be affected. | Every routine phone change creates a new first-pairing ceremony, operator work and potential lockout. A weak re-pairing process can erase the protection the old key provided. |
| Keep the key and require explicit reauthorization | After mobile verification, the operator independently checks the original fingerprint and target, then authorizes that same public key for the new credential lifetime. A fresh B2 login proves possession. | Preserves key continuity without an automatic transfer. Reuses controlled setup. | Requires a trusted prior record, operator access and an independent check. Reading a value from the recovery page alone is insufficient. |

**Candidate for Lab A.** Try explicit reauthorization. Keep the original public
key reference for comparison. On reset or replacement, make the old authorization
ineligible through a credential generation mismatch. An isolated operator
fixture can establish a new association after checking the full prior SPKI
fingerprint against the installed extension and confirming account, scope and
origin. Keep the old record retired and enforce one eligible key per target.
This is a separate supervised action, never silent replacement of an active key.
No new public recovery or pairing API is needed for that experiment.

```mermaid
flowchart TD
    R[Phone credential reset or replaced] --> E[End old attempts and block the old association]
    E --> M[Verify the replacement phone]
    M --> H{Original profile still trusted?}
    H -->|Compromise suspected| K[Revoke browser key and require fresh supervised setup]
    H -->|Unknown| S[Stop until independently verified]
    H -->|Yes| T{Same account, scope, origin and prior fingerprint confirmed?}
    T -->|No| S
    T -->|Yes| P[Operator authorizes same key for the new lifetime]
    P --> B[New B2 login with fresh browser proof and mobile approval]
    K --> B
```

This candidate treats a planned phone upgrade and emergency recovery alike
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
- Start two waits before reset, one already approved. Neither may produce a new
  session afterwards. Check the Admin issuance transaction and the separate
  Demo decision-to-commit window described in the [brief](../../TB-2026-12-28-central-browser-proof.md#decision-rules-and-failure-behavior).
  Document the timing boundary instead of assuming a distributed transaction.
- Exercise Admin reset with unchanged row ID, user re-enrollment with a new
  ID, account recreation under the same name, ambiguous identifiers, a changed
  origin, a revoked key and concurrent import. No silent reassignment.
- For the candidate, require zero sessions before confirmation. After it, one
  fresh B2 login should yield exactly one session for A. Confirm that a wrong
  fingerprint, uncertain scope or cancelled confirmation changes no trust.
- Count operator steps, downtime and loss of access. Revisit retention only
  if stable account continuity is demonstrated and supervised confirmation
  costs more than its measured benefit. Revisit fresh keys when device or
  workstation compromise is plausible.

**Decision requested.** For a healthy retained laptop, may a trusted operator
reauthorize the same key after phone replacement, or should the lab instead
retain eligibility automatically or require a new key every time?
