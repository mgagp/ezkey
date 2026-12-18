# Ezkey Mobile Screens and Wireflows

## Purpose and Reading Scope

This document describes the current screen model of the React Native reference app, what each primary screen shows,
which actions it owns, and how navigation moves across enrollment and authentication. It is grounded on the current
screen implementations rather than an idealized future UX.

It focuses on Home, Enrollment Wizard, Enrollment Detail, and Pending Authentication first, then captures the
secondary Settings, What's new, About, Danger Zone, and Licenses screens. Decision limits and state transitions
are canonical in [MOBILE_APP_STATE_MACHINE.md](MOBILE_APP_STATE_MACHINE.md) (leave-as-deny on `main`
since #833 merged 2026-10-16). Application-independent rules:
[`docs/CLIENT_BEHAVIOUR_CONTRACT.md`](../../docs/CLIENT_BEHAVIOUR_CONTRACT.md).

## Navigation Model Overview

```mermaid
flowchart TD
  Home --> EnrollmentWizard
  Home --> EnrollmentDetail
  EnrollmentDetail --> PendingAuth
  Home --> Settings
  Home -->|release banner| ReleaseNotes
  Settings --> ReleaseNotes
  Settings --> About
  Settings --> Language
  Settings --> Appearance
  Settings --> DangerZone
  Settings --> Licenses
  PendingAuth --> EnrollmentDetail
```

The main operational path is intentionally narrow: Home lists enrollments, Enrollment Detail confirms identity and
server context and takes the code the person reads on the initiating screen, and Pending Authentication owns
approve/deny. Home pulls only through **Scan to sign in** (#1892): the person's scan of the QR on the
integrating screen, which selects the exact attempt; there is no other pull from Home.

**Scan entry (#1906).** Show it for usable non-admin accounts. The action and viewfinder
announce review, required phone confirmation or possible immediate approval. Home uses a
conditional warning for mixed accounts. Detail stays on the chosen account. Keep manual
entry available. [Risk and recovery](../../docs/QR_SIGN_IN.md) also apply to an uncertain
result. The result confirms approval only. The service confirms the browser session.

**Scan entry presentation (#1910).** Presentation only. On Home the action is a blue key button (`primary`, white label, pressed state), the same blue as
checking pending requests, separate from a blue-outlined **i** button that opens the risk guidance
(an alert) without opening the camera. The mode cue sits under the row, outside the tap target, and
the viewfinder still repeats it. Related actions share one colour family (Marc, #1910 test: the
orange read as out of place). On the account page the automatic sign-in explanation is collapsed
behind "Show details", so the switch stays light.
In the code-entry panel, "Scan the QR instead" is an outlined secondary button and Cancel a bold accent text button with a 48 dp target (Material / HIG hierarchy: filled primary, outlined secondary, text tertiary).

## Screen Inventory

| Screen | Purpose | Primary actions | Main dependencies | In primary flow? |
| --- | --- | --- | --- | --- |
| Home | List locally stored enrollments grouped by installation and tenant; top-of-home release banner | Open enrollment, Scan to sign in (#1892), start enrollment wizard, open What's new | `useEnrollments`, `useRefreshInstallationMetadata`, tenant grouping utilities | Yes |
| Enrollment Wizard | Bind and verify a new enrollment from QR payload | Scan QR, bind, enter challenge, complete enrollment | `enrollmentsApi`, `instanceInfoApi`, `cryptoService`, save mutation | Yes |
| Enrollment Detail | Show selected enrollment identity, own auth polling entry, and surface the latest local response summary | Check pending (type the code, or Scan the QR instead, #1892); Automatic sign-in from known browsers (per enrollment, hidden on admin MFA) | `useEnrollments`, `useScanSignIn`, navigation store, volatile recent-auth summary state | Yes |
| Pending Authentication | Show the verified request; approve or deny; automatic branch and its result screen (#1892) | Approve, deny; on the result screen Turn off automatic sign-in, Done | `authAttemptsApi`, `cryptoService`, payload builders | Yes |
| Settings | Secondary navigation hub | Open What's new, About, Language, Appearance, Security, Danger Zone, or Licenses | Navigation only | No |
| Appearance | Choose Light, Dark, or System default theme (#1156) | Pick a theme; applies immediately, no restart | `appearanceStorage`, `app/services/appearance`, `EzkeyAppearanceModule` (Android per-app night mode; iOS `UserDefaults` applied by `SceneDelegate`, #1188) | No |
| What's new | Current experimental-release notes (bundled copy) | Open ezkey.org | i18n `releaseNotes.*` | No |
| Security | Manage the local approval-confirmation preference | Switch between Standard and Confirm before approvals | `securityPreferenceStorage`, native device confirmation for downgrade protection | No |
| About | Show app metadata and project link | Open `ezkey.org` | Native build timestamp, app info constants | No |
| Danger Zone | Perform destructive local actions | Delete one enrollment, clear all local data | `useEnrollments`, delete mutation, storage clear-all | No |
| Licenses | Third-party components shipped on this platform: app libraries (JS), native libraries, vendor components | Tap a row to open its license | `thirdPartyLicenses.json` snapshot | No |
| License detail | One component: version, license, project link, full license text (offline); vendor components link to their terms | Read; open project or terms link | `thirdPartyLicenses.json` snapshot | No |

## Home Screen

Home is the landing screen for the mobile app. It acts as a local catalogue of enrollments, not as a polling surface.
Its structure emphasizes installation and tenant grouping so the user understands where a given enrollment belongs.
Order inside an installation (admin MFA block first, then header-less regular cards, then tenant sections) is owned by
[MOBILE_POSITIONING.md § Home order within an installation](MOBILE_POSITIONING.md#home-order-within-an-installation) (#1904).

| Entry condition | Description |
| --- | --- |
| App launch with local enrollments | Home renders grouped enrollments and silently refreshes stale installation metadata. |
| App launch without local enrollments | Home renders a first-use empty state with QR enrollment guidance. |

| Content block | What it shows/collects | Data source |
| --- | --- | --- |
| Installation shell | Installation name, description, host hint, expand/collapse control | Derived installation metadata from persisted enrollments |
| Tenant section | Eyebrow `Tenant`, tenant name, optional description — only when the tenant is a distinct business org (not the installation name, not an admin-MFA-only group: a Tenant Admin enrollment carries its managed tenant, a Global Admin the system tenant) | Persisted enrollment tenant fields; `shouldShowHomeTenantSection` |
| Enrollment card | Purpose (Administration or integration name), Account subtitle, Role line for admin MFA. No tenant line on the card. | `StoredEnrollment` via `enrollmentDisplay` |
| Empty state | Welcome message, one-line value proposition, QR hint card | Static copy |
| Release banner | Always-on experimental-release card (eyebrow, title, body, Learn more) | Bundled i18n `home.releaseBanner*` — not dismissible |
| Floating action button | Entry point to enrollment wizard | Static action |

| User action | Effect | Next state/navigation |
| --- | --- | --- |
| Tap enrollment card | Select enrollment and open details | Navigates to Enrollment Detail |
| Tap `Remove` on an unusable row | Confirmation, then deletes the broken enrollment locally | Stays on Home; row disappears |
| Tap installation header | Toggle expansion of installation group | Stays on Home |
| Tap `+` button | Start enrollment flow | Navigates to Enrollment Wizard |
| Tap release banner | Open What's new | Navigates to ReleaseNotes |

| State type | How it appears | User consequence |
| --- | --- | --- |
| Loading | Full-screen spinner | Wait for persisted enrollments to hydrate |
| Empty | Welcome card and QR hint | User is directed to start enrollment |
| Populated | Grouped list by installation and tenant | User can inspect and select a specific enrollment |
| Unusable rows present | Broken enrollments render inline in their group with an "Unusable" badge, a short plain-language line, and a `Remove` action | User sees honestly that the enrollment exists but cannot work on this device |
| Unusable local data | Warning notice ("saved enrollment data is unusable") above any remaining rows; shown when all rows are broken or the collection is unreadable | User is directed to remove/re-enroll or clear all data from the Danger Zone — never mistaken for the first-use welcome |

### Home local-failure honesty (MOB-015)

The empty welcome state and the unusable-local-data state must never collide: the welcome copy is
reserved for a genuinely empty device. Any storage or crypto failure surfaces as visible unusable
rows (fail-open visibility) while authentication remains impossible on those rows (fail-closed
auth). Copy avoids "compromise/breach" language and never mentions internal taxonomy — see
[MOBILE_DATA_MODEL.md § Enrollment Rehydration Outcomes](MOBILE_DATA_MODEL.md#enrollment-rehydration-outcomes-and-local-failure-honesty-mob-015)
and the
[campaign note](../../product-docs/global/hygiene/mobile-protocol-security/2026-07-19-pass-2.md).

## Enrollment Wizard

Enrollment Wizard is the only primary screen that creates a new durable enrollment record. It stages the bind response
in memory, collects the six-digit challenge, then persists the record only after verify-result trust checks pass.

| Entry condition | Description |
| --- | --- |
| User starts enrollment from Home | Wizard opens with no draft and expects QR-driven input, or the pasted enrollment code. |
| QR includes or implies valid Auth API URL | Wizard can route bind/verify to the correct Auth API base URL. |

| Content block | What it shows/collects | Data source |
| --- | --- | --- |
| Scan stage | CTA to open scanner, camera-permission guidance, bind errors; hidden after a successful bind | Local wizard state |
| Paste field ("Can't scan?") | One text field and **Use this code**, in every build, for a user who cannot scan (same device, camera, accessibility). Takes the enrollment code the Admin UI copies next to the QR (the same JSON); it accepts exactly what the camera accepts, through the same `normalizeSeedPayload` → `parseQrPayload`. System paste only, autocorrect and autofill off, cleared once read; scan stays the primary action (#1185) | User input |
| Enrollment info card | Purpose title, Account row (never Device), Role for admin MFA; hide tenant/integration when they equal the installation. A **Server** row shows the host of the Auth API the draft is bound to (plus the port when it is not the default), for every seed source, camera included, so the user sees where they enroll before typing the challenge (#1185) | Trusted bind response draft via `enrollmentDisplay`; server from the resolved bind URL (`getInstallationHost`) |
| Challenge stage | Six-box challenge input | User input |
| Primary/secondary actions | Open scanner, complete enrollment, cancel, learn more. Before a draft exists they sit in the bottom footer. Once a draft exists, **Cancel** and **Complete enrollment** sit directly under the six boxes, so they stay above the number pad (#1082). | Local wizard state |

| User action | Effect | Next state/navigation |
| --- | --- | --- |
| Open scanner | Requests camera access and opens QR modal | Remains in wizard |
| Paste code, then Use this code | Same parse and bind as a scan; an invalid code shows *Invalid enrollment code* and never binds | Bind, then the challenge stage |
| Successful scan/bind | Draft becomes available | Wizard hides scan guidance and switches focus to the challenge stage |
| Enter 6-digit challenge | Enables **Complete enrollment** (disabled until the sixth digit). The number pad stays open | Remains in wizard |
| Complete enrollment | Runs verify and save flow. One press, pad open or closed | On success, returns to Home |
| Cancel after draft exists | Clears draft and challenge state | Stays in wizard reset state or returns |

| State type | How it appears | User consequence |
| --- | --- | --- |
| Pre-bind idle | Scan-focused CTA | User can start the flow |
| Binding | Primary CTA shows `Binding...` | User waits for bind result |
| Draft ready | Challenge input first, then enrollment info card; scan guidance is removed | User can inspect context and complete enrollment |
| Verify error | Challenge error below challenge stage | User can correct/retry |
| Submitting | Primary CTA shows `Finishing...` | User waits for final verification and persistence |

## Enrollment Detail

Enrollment Detail is a narrow identity and routing screen. It confirms Account, Purpose, and Role (admin MFA), and
exposes the single primary action `Check pending`, which opens the code step. Vocabulary:
[MOBILE_POSITIONING.md § Enrollment identity vocabulary](MOBILE_POSITIONING.md#enrollment-identity-vocabulary).

| Entry condition | Description |
| --- | --- |
| Enrollment selected from Home | Route parameter or store selection identifies the target enrollment. |
| Enrollment still exists locally | Detail can render full identity block and metadata. |

| Content block | What it shows/collects | Data source |
| --- | --- | --- |
| Identity zone | Account hero, Purpose, Role (admin MFA), installation only when distinct; host hint when branding equals host | Persisted enrollment via `enrollmentDisplay` |
| Meta lines | Created and last verification timestamps | Persisted enrollment timestamps |
| Server zone | Custom Auth API URL when present | Persisted `authUrl` |
| Primary button | `Check pending`, then an inline code step (top to bottom: `Continue`, 2 to 6 digit field on a number pad, hint, `Cancel`; `Continue` is above the field so the keyboard does not hide it, #1730; no auto-submit; the field caps text scaling at 1.8 so six digits fit) | Static action, user input (code kept in component state only) |
| Latest response card | Most recent verified local response summary for this enrollment, when available; hidden while the code step is open | Volatile local UI state |

| User action | Effect | Next state/navigation |
| --- | --- | --- |
| Tap `Check pending` | Opens the code step | Stays on Enrollment Detail |
| Type the code, tap `Continue` | Pulls the attempt of this enrollment that carries the code | Stays on Enrollment Detail with "No sign-in request matches this code" when none matches; navigates to Pending Authentication when one does |
| Tap back | Returns to previous screen | Usually Home |

| State type | How it appears | User consequence |
| --- | --- | --- |
| Loading | Full-screen spinner | Wait for enrollments query to hydrate |
| Missing enrollment | Error text and `Back to Home` button | User must recover by returning to Home |
| Unusable enrollment (MOB-015) | Identity block plus "Unusable on this device" banner, `Remove from this device` action, and `Back to Home`; `Check pending` is not offered | User can identify the enrollment, remove it, and re-enroll via a new QR from their administrator — no auth action is possible |
| Normal detail view | Identity card plus primary action | User can intentionally pull by typing the code |

## Pending Authentication

Pending Authentication owns the trusted review/respond branch once the typed code selected a real attempt. It is the trust gate
for request context and respond submission, then returns control to Enrollment Detail.

| Entry condition | Description |
| --- | --- |
| User comes from Enrollment Detail with the attempt the typed code selected | Enrollment ID and the verified attempt (with its code) are in the route params. There is no direct entry. |
| Persisted enrollment contains proof token and integration public key | The pull already verified the integration signature. |

| Content block | What it shows/collects | Data source |
| --- | --- | --- |
| Enrollment identity box | Account / Purpose / Role from `enrollmentDisplay`; pending card uses Account | Persisted enrollment + trusted pending response |
| Code echo | `Code N`, the code the person typed, so the card matches the initiating screen | Typed code |
| Action buttons | Approve, deny, and a permanent line that leaving this screen declines the request. Approve sends the code with the decision; Deny sends none. | Screen state |

| User action | Effect | Next state/navigation |
| --- | --- | --- |
| Tap approve | In protected mode, biometric or device credential, then signs and submits an accepted respond | Returns to Enrollment Detail with latest response summary |
| Tap deny | Signs and submits a denied respond. **Q11 decided:** no biometric prompt (approve-only). Reference app code may still prompt on Deny until the code follow-up ships | Returns to Enrollment Detail with latest response summary |
| Leave with loaded attempt (back / gesture) | Same as Deny via `respond(accepted=false)`. A permanent line under the buttons says so before the gesture (Question 5). | Returns to Enrollment Detail when deny succeeds; on deny failure still allows leave |

| State type | How it appears | User consequence |
| --- | --- | --- |
| Loading | Spinner and `Contacting Ezkey Auth API...` | Wait for the enrollment to hydrate |
| Global error | Error body plus retry (respond error, retryable) or `Back` | User can retry the decision or leave |
| Pending request | Request context and actions | User can approve or deny |
| Verified respond result | Immediate return to Enrollment Detail | User sees the latest response summary in the detail screen |

## Supporting Screens Appendix

| Screen | Purpose | Why secondary | Notes |
| --- | --- | --- | --- |
| Settings | Single hub for app-adjacent actions | Does not participate in enrollment/auth protocol flow directly | Routes to About, Language, Appearance, Security, Danger Zone, and Licenses. |
| Security | Local security preference for this phone | Secondary preference surface, but security-sensitive when lowering protection | The app requires device confirmation before saving a downgrade from protected mode to standard. |
| Language | Manual language selection | Secondary preference only | System default (follows the phone when it is English or French, else English), English, or French; applied immediately via i18next (no app restart). The choice is the system per-app language (iOS Settings → Ezkey → Language, Android Settings → App languages), synced both ways; the app keeps nothing in AsyncStorage (#1157, #1754). Dates use the app language. |
| Appearance | Light / Dark / System default theme | Secondary preference only | Persists the choice (default System default) and applies it immediately; System default follows the phone's dark theme live. Both palettes meet WCAG AA text contrast (`__tests__/themeContrast.test.ts`). |
| About | App metadata and project context | Informational only | Shows version, native build timestamp, MIT/open-source note, and link to `ezkey.org`. |
| Danger Zone | Destructive local maintenance | Explicitly separated to avoid accidental deletion in the main flow | Supports deleting one enrollment or clearing all local enrollment data. |
| Licenses | Third-party package inventory | Compliance/information surface only | Reads generated JSON snapshot from `yarn license:app-data`. |

## Cross-Screen Data Visibility Matrix

| Field/concept | Home | Enrollment Wizard | Enrollment Detail | Pending Authentication | Supporting screens |
| --- | --- | --- | --- | --- | --- |
| `installation.name` | Shown in installation headers | Not primary, but derived server shown optionally | Shown | Not normally shown except fallback identity context | No |
| `installation.host` | Optional host hint in installation header | Server row in info card at the challenge stage (host, plus non-default port; #1185) | Optional host hint | No | No |
| `tenantName` | Shown in grouping headers when distinct from the installation and the group is not admin-MFA-only | Shown in info card after bind when distinct | Shown when distinct | Shown as fallback identity when distinct | Danger Zone shows a minimal tenant line |
| `tenantDescription` | Shown under the tenant section name when the section is visible | Shown under the tenant name after bind | Shown under the tenant name when the tenant is shown | No | No |
| `integrationName` | Shown on enrollment cards | Shown in info card after bind | Shown | Shown in enrollment box | Danger Zone context line; title fallback if no enrollment/device name |
| `integrationDescription` | Shown on enrollment cards when present | Shown in info card | Not shown directly | No | No |
| `enrollmentName` | Shown on cards when present | Shown in info card | Shown | No | Danger Zone title (fallback: `deviceLabel`, then `integrationName`) |
| `createdAt` | Not shown | Not shown | Shown in meta line | No | Danger Zone sort + recency fallback |
| `lastActivityAt` | Not shown | Not shown | Shown in meta line | No | Danger Zone recency line |
| Latest verified response summary | No | No | Shown when available | No | No |
| `installation.authUrl` | Hidden | Optional server line during draft stage | Shown when custom server exists | Used for routing, not display | No |
| `enrollmentProofToken` | Hidden | Hidden | Hidden | Hidden | Hidden |
| `integrationPublicKey` | Hidden | Hidden | Hidden | Hidden | Hidden |

## Wireflow Diagrams

```mermaid
flowchart TD
  Home -->|tap +| WizardScan[Enrollment Wizard: scan]
  WizardScan -->|bind succeeds| WizardChallenge[Enrollment Wizard: challenge]
  WizardChallenge -->|verify succeeds| Home
  Home -->|tap enrollment| Detail
  Detail -->|Check pending: type the code| CodeStep[Code step on Detail]
  CodeStep -->|no match| Detail
  CodeStep -->|code selects an attempt| PendingDecision[Decision state]
  PendingDecision -->|approve or deny| DetailWithSummary[Detail with latest response summary]
```

```mermaid
flowchart TD
  Home --> Settings
  Home -->|release banner| ReleaseNotes
  Settings --> ReleaseNotes
  Settings --> About
  Settings --> Language
  Settings --> Appearance
  Settings --> DangerZone
  Settings --> Licenses
```
