# Ezkey Authenticator — App Store listing (iPhone)

Paste-ready listing text for App Store Connect, the iPhone counterpart of
[`MOBILE_PLAY_STORE_LISTING.md`](MOBILE_PLAY_STORE_LISTING.md). English is the source language. The text
matches the in-app *What's new* screen (`releaseNotes.*` in `app/i18n/resources.ts`, iPhone wording through the
`ios` context) and the privacy policy at https://ezkey.org/privacy.html.

**Where it lives.** App Store Connect → Distribution → *iOS App Version 1.0* (promotional text, description,
keywords, URLs) and → *App Information* (name, subtitle, category). Nothing here is public until the owner
submits the version to App Review and releases it; TestFlight does not use this page
([`IOS_TESTFLIGHT.md`](IOS_TESTFLIGHT.md)). Saved as a draft on 2026-12-11.

## Identity

| Field | Value | Apple limit |
| --- | --- | --- |
| Bundle ID | `org.ezkey.mobile` | |
| Name | Ezkey Authenticator | 30 |
| Subtitle | Approve sign-ins securely | 30 |
| Primary category | Utilities (proposal; owner may prefer Productivity) | |
| Privacy policy URL | https://ezkey.org/privacy.html | |
| Marketing URL | https://ezkey.org | |
| Support URL | **To decide.** Apple expects a page showing how to reach support; `ezkey.org` has none yet (the contact is in the privacy policy, section 13: support@ezkey.org) | |
| Copyright | **Owner's call** (the legal holder; the privacy policy names "Ezkey Project — Marc Gagnon") | 200 |
| Version | 1.0 (the TestFlight builds are 0.2.0; see below) | |

Do not use the long name as the home-screen name: the icon label is **Ezkey**.

## Promotional text (en-US, max 170)

```
Public alpha: approve or deny Ezkey sign-in requests from your iPhone. Keys stay on this device. No analytics, no advertising identifiers.
```

## Description (en-US, max 4000)

```
Ezkey Authenticator is the iPhone companion for Ezkey, a self-hosted cryptographic multi-factor authentication platform.

Scan an enrollment QR code from your organization's Ezkey installation (or tap "Can’t scan?" and paste the enrollment code), then approve or deny authentication requests on this iPhone.

• Enroll a trusted device by scanning a QR code or pasting an enrollment code
• Approve or deny authentication requests from your phone
• Signing keys are created on this iPhone and protected by the Secure Enclave when the device has one
• Optional device confirmation with Face ID or your passcode, handled by iOS and kept on this iPhone
• No analytics, no advertising identifiers, no tracking

Ezkey Authenticator works with an Ezkey installation run by you or your organization, or with the project's community instance (ezkey.online) for evaluation. The app does not create an account by itself.

Public alpha: Ezkey is under active development, and features and wording will change.

Requires iOS 15.5 or later. Camera access is used only to scan enrollment QR codes.

Learn more: https://ezkey.org
Privacy policy: https://ezkey.org/privacy.html
```

Claims are checked against the code: keys in the Secure Enclave when the device has one and a software key
otherwise (`ios/EzkeyMobile/Crypto/EzkeyEnrollmentKeyStore.swift`), camera only for the enrollment QR, no
analytics or tracking (`PrivacyInfo.xcprivacy`), minimum iOS 15.5 (`MinimumOSVersion` of the archive).

## Keywords (en-US, max 100, comma-separated)

```
mfa,2fa,multi-factor,sign-in,approve,security,self-hosted,login,verification,identity,enrollment,key
```

The name and category words are left out on purpose: Apple already indexes them.

## French (Canada), for when the localization is added

Not added in App Store Connect yet; adding a language is the owner's call.

- Subtitle: Approuvez vos connexions
- Promotional text: Alpha publique : approuvez ou refusez les demandes de connexion Ezkey depuis votre iPhone. Les clés restent sur cet appareil. Sans analytique ni identifiant publicitaire.
- Keywords: `mfa,2fa,multifacteur,connexion,approuver,sécurité,auto-hébergé,vérification,identité,enrôlement,clé`

```
Ezkey Authenticator est l'application iPhone compagnon d'Ezkey, une plateforme d'authentification multifacteur cryptographique auto-hébergée.

Scannez un code QR d'enrôlement depuis l'installation Ezkey de votre organisation (ou touchez « Impossible de scanner ? » et collez le code d'enrôlement), puis approuvez ou refusez les demandes d'authentification sur cet iPhone.

• Enrôlez un appareil de confiance en scannant un code QR ou en collant un code d'enrôlement
• Approuvez ou refusez les demandes d'authentification depuis votre téléphone
• Les clés de signature sont créées sur cet iPhone et protégées par le Secure Enclave lorsque l'appareil en a un
• Confirmation facultative avec Face ID ou votre code, gérée par iOS et conservée sur cet iPhone
• Aucune analytique, aucun identifiant publicitaire, aucun pistage

Ezkey Authenticator fonctionne avec une installation Ezkey exploitée par vous ou votre organisation, ou avec l'instance communautaire du projet (ezkey.online) pour l'évaluation. L'app ne crée pas de compte à elle seule.

Alpha publique : Ezkey est en développement actif; les fonctions et les textes vont changer.

iOS 15.5 ou plus récent. L'accès à la caméra sert uniquement à scanner les codes QR d'enrôlement.

En savoir plus : https://ezkey.org/fr/
Politique de confidentialité : https://ezkey.org/fr/confidentialite.html
```

## Screenshots

- Required: iPhone **6.9-inch**, 1320 × 2868 (1290 × 2796 and 1260 × 2736 also accepted); 1 to 10 images. Other
  iPhone sizes scale from it. No iPad images exist, and the app is built for iPhone.
- Captured on 2026-12-11 on an iPhone 18 Pro Max simulator with a **Release** build (no debug banner, no localhost
  server), English, clock 9:41, full battery (`xcrun simctl status_bar <udid> override --time 9:41
  --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4`): home (empty), add enrollment
  (scan and paste the code), settings, what's new.
- Screenshots from Maestro runs are **not** usable: they come from Debug builds and show the dev toast, the
  `127.0.0.1:8080` server and test device names.
- Do not commit screenshots or show a real enrollment QR, code or proof material (same rule as Play). A screenshot
  of an enrolled device or a pending sign-in needs a lab installation and a Release build, which was not set up.
- **No alpha channel.** App Store Connect rejects screenshots with transparency, and `simctl io screenshot` PNGs
  have one. Convert before uploading: `sips -s format jpeg -s formatOptions best in.png --out out.jpg`
  (check with `sips -g hasAlpha out.jpg`). Formats: PNG or JPEG, 10 images per device size at most.
- **Do not drop them in the header zone.** On 2026-12-11 the version page had a single drop zone, *Header and search
  results*, which only takes 5244 × 2950 or 3840 × 1646 artwork and answers "file dimensions are not valid" to a
  screenshot. No screenshots area was shown; it probably appears once a build is attached to the version (see below),
  which is unverified.

## Owner-only declarations (not drafted by the agent)

Age rating questionnaire, content rights, App Privacy ("nutrition labels"), copyright holder, price and
availability, EU trader status (currently *non-trader* in App Store Connect), export compliance (per build,
[`docs/security/mobile-encryption-export-position-2026-12.md`](../../docs/security/mobile-encryption-export-position-2026-12.md)),
and the reviewer contact and notes.

## Version 1.0 versus build 0.2.0

The App Store version here is **1.0** while the builds carry `MARKETING_VERSION` 0.2.0, and the *Add build*
dialog lists them anyway. Which public version number the first store release uses, and whether a 0.2.0 build is
attached to a "1.0" version, is undecided; decide before attaching a build.
