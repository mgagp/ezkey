# ezkey-jenkins status

**Posture:** experimental lab (#972). Not product-core. Not on the operable-release
roadmap. Success means demonstrable, not shipped.

| Milestone | Status | Gate |
|-----------|--------|------|
| **M0** skeleton + Jenkins in Docker + `m0-ls` green | **done** | Marc sees Jenkins up with the job green |
| **M1** hello-world plugin + tutorial | **done** | plugin built, installed, visible + working |
| **M2** mock auth + prior-art + break-glass | **done** | login hooked; break-glass admin |
| **M3** SDK fit decision | **done** | one-line SDK decision recorded |
| **M4** real Ezkey Integration round-trip | **done** | confirm → create → challenge → wait; approve + deny |
| **M5** dedicated seed + UI states; Credentials deferred | **done** | lab integration ≠ system #1; clear login states |
| **M6** credible passwordless sign-in (#1184) | **done** | enabled users only, challenge code on every sign-in, Sign in is Ezkey, cooldown, JCasC |

## M3 decision (gate)

> Java SDK (`org.ezkey:ezkey-sdk`) is **adequate as-is** for Jenkins login over the Integration API; the plugin adds only a thin UX/session adapter (confirm → create → display challenge → wait), not a new SDK.

Frame: Auth API ↔ phone (device); Integration API ↔ SDK (this plugin). See [`DESIGN.md`](DESIGN.md).

## Proof commands

```bash
cd ezkey-jenkins
./scripts/up.sh && ./scripts/smoke.sh                          # M0
./scripts/build-plugin.sh && ./scripts/install-plugin.sh \
  && ./scripts/demo-hello-job.sh                               # M1
./scripts/build-auth-plugin.sh                                 # Docker JDK 21
# M5: dedicated integration+enrollment (requires Ezkey clean-start + Demo Device):
./scripts/m5-provision-lab-integration.sh                      # dedicated lab seed
source .ezkey/m5-integration.env
./scripts/configure-mock-auth.sh
./scripts/m4-live-demo.sh approve                              # live approve
./scripts/m6-live-passwordless.sh approve                      # M6: typed challenge
./scripts/m6-live-passwordless.sh wrong-code                   # mistyped code → no Jenkins session
# UI: /ezkey-login/ → Send Ezkey sign-in request → waiting → result
./scripts/ci-plugin-test.sh                                    # Docker Temurin 21 + mvn test (CI)
```

## Challenge code

- Every sign-in carries a code; the plugin has no setting for it (#1649).
