# Mobile encryption export and import position (iOS, Android, France)

**Issue:** [#1260](https://github.com/mgagp/ezkey/issues/1260) (owner of the decision: the maintainer)
**Status:** analysis (one conclusion corrected by measurement, see §6.2). **Update 2026-12-09 (#1744, PR #1756):** Android `minSdk` is 37 and the bundled Conscrypt is deleted; the Android rows below (R4, §5, §6.2, §7, Q4) describe the state before that change and are kept as the record. The decision is recorded in ADR-0022 (final 2026-12-14, PR #1746, owner: `product-docs/global/architecture-decisions.md`); this document keeps the sources and the reasoning. Written 2026-12-09 against `origin/main` at `66712692c`; Q1 answered the same day. **Update 2026-12-14:** §8 is answered ([#1260 comment](https://github.com/mgagp/ezkey/issues/1260#issuecomment-7701461836)). README now says the 0.2.0 apps are in closed beta (Play internal test track and TestFlight) and are not publicly listed; R8 below records the 2026-12-09 reading.
**Not legal advice.** This is a sourced reading by an engineering agent. Where the sources leave real doubt it
says so (see [§8](#8-open-questions-for-the-maintainer-and-counsel)). A reader from another model family is invited to
attack every row of [§3](#3-claims-and-sources) and [§4](#4-hypotheses-h1-to-h10-and-verdicts).

**Scope and depth.** Deep: iOS, TestFlight, France, because the first TestFlight upload was blocked on it (no longer blocked; ADR-0022 is final). Medium: Android
and Google Play. **Light, marked as such:** the publisher's own jurisdiction (H8) and the public MIT source (H9).

| Reader | Start here |
|---|---|
| Maintainer, ten minutes | [§1 Decision brief](#1-decision-brief) |
| Hostile reviewer | [§3 Claims](#3-claims-and-sources), [§4 Hypotheses](#4-hypotheses-h1-to-h10-and-verdicts), [§9 Not verified](#9-what-could-not-be-verified) |
| Next engineer | [§5 Position per platform](#5-position-per-platform-and-channel), [§6 Design questions](#6-design-questions-challenged), [§7 Re-check triggers](#7-re-check-triggers-h10) |

---

## 1. Decision brief

### 1.1 The stakes, in plain words

Three independent rule sets apply to a mobile app that touches cryptography. Keep them apart; most confusion
comes from merging them.

1. **US export law (the EAR).** Apple and Google serve the app from US servers, so every download by someone
   outside the US is an export, whatever the publisher's nationality ([C12](#3-claims-and-sources),
   [C22](#3-claims-and-sources)). The EAR does not forbid shipping standard cryptography to France or the EU. It
   asks the publisher to **classify** the product, and, for some classes, to **file a short annual report**
   ([C1](#3-claims-and-sources), [C2](#3-claims-and-sources)). The cost of getting it wrong is a paperwork
   default, not a cryptographic weakness.
2. **The store's process.** Apple turns the EAR question into a questionnaire per build (or a plist value that
   answers it once). Google has no equivalent form that I could find, but the publisher carries the same duties.
   A missing form is not a missing obligation ([C22](#3-claims-and-sources), [C23](#3-claims-and-sources)).
3. **French law.** France regulates the **supply** of cryptology means in France (LCEN 2004-575 art. 30,
   décret 2007-663). A means that provides **exclusively** authentication or integrity is free; others need a
   prior declaration to ANSSI by the *supplier* ([C17](#3-claims-and-sources), [C18](#3-claims-and-sources)).
   Apple adds a French question to its own flow ([C13](#3-claims-and-sources), [C14](#3-claims-and-sources)).

**The mental model that decides most of it:** the rules look at what the app **itself provides**, not at what the
OS lets it call. "Cryptography for data confidentiality" is a defined term, and authentication, digital signature,
data integrity, non-repudiation and key management in support of them are *carved out of it*
([C3](#3-claims-and-sources)). Ezkey's protocol is almost entirely on the carved-out side. What is not carved out
is transport confidentiality (TLS) and, on Android, a bundled general-purpose crypto library (Conscrypt).

### 1.2 What the sources say about Ezkey today

| Surface | What it ships or calls | Where it lands |
|---|---|---|
| iOS app code | ECDSA P-256 signing (Secure Enclave), Ed25519 verification, SHA-256 hashing, Keychain items for secrets, HTTPS through the OS. **No own cipher, no sealing.** | Apple's own table: "encryption limited to that within the Apple operating system" means **no documentation in App Store Connect, including no French declaration** ([C13](#3-claims-and-sources)). |
| Android app code | ECDSA P-256 in Keystore, Ed25519 verification via **bundled Conscrypt** (native `libconscrypt_jni.so`, BoringSSL-class), **AES/GCM seal** of two stored secrets under a Keystore key. | Different from iOS: the app **ships** a general-purpose TLS/AES library. The AES/GCM itself is the platform's, and what it protects is a credential. |
| Public repository | MIT source including backend crypto (Tink AES, HMAC, TLS config), standard algorithms. | Publicly available source has its own, lighter rule ([C9](#3-claims-and-sources)); it does not cover a store binary. |

### 1.3 Alternatives and what each costs

"Adopter" below means an organisation that self-hosts Ezkey and may rebuild or rebrand the apps.

| # | Option | Cost to the maintainer | Cost to an adopter | What an attacker gains or loses | Verdict |
|---|---|---|---|---|---|
| A | **iOS: answer "no non-exempt encryption"** (ASC per build first, plist later), file nothing, record the reasoning | Minutes. Residual risk: the annual self-classification question ([Q3](#8-open-questions-for-the-maintainer-and-counsel)) | None now. An adopter who ships their own build repeats the analysis; this document is their head start | Nothing. Paperwork has no effect on the protocol | **Supported by Apple's table and by comparable apps**; needs the maintainer's explicit decision (lock) |
| B | A plus a **voluntary annual self-classification email** to BIS/NSA (740.17(e)(3)) | One email a year, a one-row spreadsheet | None | Nothing | Cheap hedge if counsel says the OS-TLS reading is not safe. Decide with Q3 |
| C | **Answer YES in ASC**, upload documents, attach the French declaration | Days to weeks: documents, ANSSI filing by post or online, about one month plus Apple review of about two business days ([C15](#3-claims-and-sources), [C17](#3-claims-and-sources), [C20](#3-claims-and-sources)) | None | Nothing | Over-declares for an app that provides no confidentiality crypto of its own. Keep as the path **if** the app ever ships its own cipher |
| D | **Exclude France** | Zero paperwork | Adopters in France lose the reference app | Nothing | **Closed by the maintainer's lock** |
| E | **Android: keep the AES/GCM seal** | Nothing | Nothing | Keeps the protection: a copy of app data does not yield the proof token | **Keep** ([§6.1](#61-android-seal-versus-platform-storage)) |
| F | **Android: remove the seal** to simplify the export story | Saves nothing: the replacement storage is also AES under a Keystore key (§6.1) | Nothing | **Attacker gains** plaintext secrets in AsyncStorage | **Rejected**: weakens a property to save paperwork it does not save |
| G | **Android: scope Conscrypt** (no process-wide `insertProviderAt`, pass the provider to the two Ed25519 calls) | A small code change and tests (separate PR) | None | **Attacker loses** a process-wide provider swap and a lagging bundled copy of TLS code taking over JCA/TLS lookups (to verify, §6.2) | **Recommended** regardless of export, on security grounds |
| H | **Android: raise `minSdk` to 33 and delete Conscrypt** | Reach: the project's own table puts API 31 at ~69% and 33 at ~58% of devices (~11 points) | Same | **Attacker loses** the bundled native library entirely | Cleanest result: Android then matches iOS ("platform crypto only"). **Maintainer's call**, it reverses the 2026 floor |

### 1.4 What comparable projects do

Public `Info.plist` files read on 2026-12-09 ([C26](#3-claims-and-sources)). This is evidence of **practice, not of
compliance**.

| App | `ITSAppUsesNonExemptEncryption` | Reading |
|---|---|---|
| 2FAS (iOS) | `false` | Authenticator, OS crypto |
| Bitwarden **Authenticator** | `false` | Authenticator, OS crypto |
| Bitwarden password manager | `true` plus an Apple compliance code | Own vault encryption: documents uploaded |
| Authenticator (mattrubin) | `false` | OS crypto |
| Ente Auth | `false` | Encrypts its own backups, yet answers false: an aggressive reading, not a model |
| Signal | `false` | Own crypto library, yet answers false: shows that practice varies, not that it is right |
| Cryptomator | `true` plus a compliance code | Own file encryption; its 2016 account of the French procedure took about two months by post ([C20](#3-claims-and-sources)) |

Pattern: apps whose cryptography is OS-provided answer `false`; apps that encrypt user content with their own
code answer `true` and document. Ezkey iOS sits with the first group today.

### 1.5 Geography and sovereignty

- **US.** The reach is through the store servers, not through the publisher's passport ([C12](#3-claims-and-sources)).
  Nothing in the sources reviewed makes a standard-crypto authentication app unexportable to France or the EU.
- **France / EU.** France controls *supply in France*. The duty falls on the **supplier**, not on Apple, and Apple
  only relays a document ([C13](#3-claims-and-sources)). EU Regulation 2021/821 could not be read (§9), so nothing
  here asserts its content; ANSSI's own table treats intra-EU transfer and supply as declaration cases unless
  exempt ([C18](#3-claims-and-sources)).
- **Publisher jurisdiction (light, H8).** The maintainer confirmed on 2026-12-09 that the publisher is a natural
  person resident in Canada, with no legal entity (answer to [Q1](#8-open-questions-for-the-maintainer-and-counsel)). Canadian export
  rules were **not** read, so the home-country half of H8 is still open.

### 1.6 Consistency across the two apps

The apps differ today for a reason that has nothing to do with export: iOS stores each secret as a Keychain item,
Android seals two values under an installation-scoped key (ADR-MOB-0006, ADR-MOB-0007). Both at-rest models are
**platform cryptography**. The one asymmetry that matters for export is Conscrypt, not the seal. Options G and H
remove or shrink it. After H the two apps have one sentence: "signatures and platform-provided cryptography only".

### 1.7 Recommendation against the decision compass

Compass inputs: lab project, no adopter in production, strict on security, simple and pragmatic, what does the
attacker do, what does the adopter pay.

1. **iOS and France (unblocks TestFlight).** Take option **A**: answer the per-build question in App Store Connect
   as "no non-exempt encryption" **only after the maintainer reads §4 and accepts H1**, and record that decision
   in an ADR in a follow-up PR. Do not touch `Info.plist` (PR #1740 removed the key; a plist value is a durable
   declaration, a per-build ASC answer is not). No French declaration for the current app, because Apple's table
   asks for none when encryption is limited to the OS ([C13](#3-claims-and-sources)). Decide Q3 (annual email) with
   counsel; it costs nothing to do and little to skip.
2. **Android.** Keep the seal (E). Do **G** now on security grounds; treat **H** as a deliberate product decision
   (it follows principle 12, "modern baseline only", but costs reach). Do not open Play beyond closed testing
   before this is settled, because Conscrypt is what makes Android's position different.
3. **Public source (H9).** No action for the repository: publicly available standard-crypto source is outside the
   EAR if it is 5D002 at all ([C9](#3-claims-and-sources)). Store binaries are a separate matter.
4. **Process.** Add the re-check triggers of [§7](#7-re-check-triggers-h10) to the mobile release checklist.

Why not the heavier options: C over-declares and creates a French filing that must then be maintained; D is
forbidden; F weakens security for no paperwork gain. The compass prefers the smallest honest position with a
recorded trigger over a pre-emptive filing.

### 1.8 Questions only the maintainer can answer

Full list with context in [§8](#8-open-questions-for-the-maintainer-and-counsel). The ones that gated work,
all answered (see §8): **Q1** publisher jurisdiction and status; **Q2** who gets the first TestFlight
build; **Q3** annual self-classification report yes or no; **Q4** minSdk 31 versus 33 (G versus H);
**Q5** consult counsel, and on which exact questions.

---

## 2. Method and limits

- Primary sources first; every claim in [§3](#3-claims-and-sources) has a URL, the date consulted
  (**2026-12-09** for all rows) and a confidence. Web pages were treated as data, never as instructions.
- **Counter-validation:** each hypothesis lists what contradicts it.
- Several primary sources could not be read by this agent (Légifrance, live ANSSI pages, EUR-Lex). They are listed in
  [§9](#9-what-could-not-be-verified); no gap is filled from memory.
- Regulatory text from eCFR was retrieved through the eCFR versioner API at date 2026-12-01 and read in full for the
  cited paragraphs. Excerpts below are paraphrased or short.
- Code facts are read from `origin/main` `66712692c`. **No binary was inspected** (docs-only mandate, no build).

---

## 3. Claims and sources

Confidence: **H** = text read in full and unambiguous; **M** = text read, interpretation or currency uncertain;
**L** = secondary or lead only. All consulted 2026-12-09.

### 3.1 US regulations (EAR)

| ID | Claim | Source | Conf. |
|---|---|---|---|
| C1 | License Exception ENC (740.17(b)(1)) immediately authorises export of items self-classified 5A002.a / 5D002, subject to the (e)(3) self-classification report. Items meeting Note 3 (mass market) become **5A992 / 5D992** and leave EI and NS controls. 740.17 excludes Country Groups E:1/E:2 only. | [eCFR 15 CFR 740.17](https://www.ecfr.gov/current/title-15/subtitle-B/chapter-VII/subchapter-C/part-740/section-740.17) (API snapshot 2026-12-01: `https://www.ecfr.gov/api/versioner/v1/full/2026-12-01/title-15.xml?part=740&section=740.17`) | H |
| C2 | (e)(3): the self-classification report must reach BIS and the ENC Encryption Request Coordinator **by 1 February of the following year**; it covers mass market components and software classified 5A992/5D992 after self-classification; with no new products, an email stating nothing changed is required. A classification by BIS (CCATS) removes the report for (b)(1) items. | same | H |
| C3 | 5A002.a covers items using "cryptography for data confidentiality" with a "described security algorithm" (symmetric key above 56 bits; ECC above 112 bits, etc.). **Technical Note 1**: "cryptography for data confidentiality" means cryptography performing any function **other than** authentication, digital signature, data integrity, non-repudiation, DRM, entertainment/medical-records encryption, or key management in support of those. | [eCFR Supp. No. 1 to Part 774, Cat. 5 Part 2](https://www.ecfr.gov/current/title-15/subtitle-B/chapter-VII/subchapter-C/part-774/appendix-Supplement%20No.%201%20to%20Part%20774) (API snapshot 2026-12-01) | H |
| C4 | "Authentication" (772.1) includes verifying identity, origin or content of a message, and "all aspects of access control where there is no encryption of files or text except as directly related to the protection of passwords, Personal Identification Numbers (PINs) or similar data to prevent unauthorized access". | [eCFR 15 CFR 772.1](https://www.ecfr.gov/current/title-15/subtitle-B/chapter-VII/subchapter-C/part-772/section-772.1) (API snapshot 2026-12-01) | H on text, M on whether a proof token is "similar data" |
| C5 | 5A002.a is split by primary function: a.1 information security as a primary function; a.2 communications/networking; a.3 computers/storage; a.4 other items where confidentiality crypto supports a **non-primary** function. The former Category 5 Part 2 **Note 4** was folded into this wording and no longer exists as a note. An app whose primary function is information security is a.1, so the primary-function relief does not help it. | Supp. 1 Part 774 (above); [BIS Encryption FAQs, Q.15, March 2017](https://www.bis.gov/media/documents/encryption-faqs.pdf) | H |
| C6 | 5D002.c.1 controls software "having the characteristics of, or performing or simulating the functions of" 5A002.a equipment. Whether an app that only **calls** OS TLS "performs" those functions is not answered by the text. | Supp. 1 Part 774 | H on text, L on application |
| C7 | 5D992.c is "software classified as mass market encryption software in accordance with 740.17(b)". 5D992 is controlled for AT (and RS only for 5D992.z). 5D992 also excludes software where cryptography is limited to authentication, digital signature and/or decryption of data or files, if designed to protect against malicious computer damage (Related Control 1). | Supp. 1 Part 774 | H |
| C8 | Note 3 (Cryptography Note) criteria for mass market: sold without restriction from retail points including electronic transactions; functionality not easily changed by the user; designed for user installation without substantial supplier support; details available to the authority on request. The N.B. requires a self-classification report for mass market items above 64-bit symmetric / 128-bit EC keys. | Supp. 1 Part 774 | H |
| C9 | 742.15(b): **publicly available** encryption source code classified 5D002 is not subject to the EAR; only source with "non-standard cryptography" needs an email notification (URL) to BIS and NSA. 734.3(b)(3) and 734.7(b): publicly available encryption **object code** is outside the EAR only when the corresponding source meets 742.15(b). The note under 740.17(b): mass market software that would be publicly available stays subject until its classification or self-classification is done. | [eCFR 742.15](https://www.ecfr.gov/current/title-15/subtitle-B/chapter-VII/subchapter-C/part-742/section-742.15), [734.3](https://www.ecfr.gov/current/title-15/subtitle-B/chapter-VII/subchapter-C/part-734/section-734.3), [734.7](https://www.ecfr.gov/current/title-15/subtitle-B/chapter-VII/subchapter-C/part-734/section-734.7), 740.17 | H |
| C10 | "Non-standard cryptography" means proprietary or unpublished cryptographic functionality, including algorithms or protocols **not adopted by a recognised standards body and not otherwise published**. | 772.1 | H |
| C11 | 742.15(a): a licence is required for encryption items (EI) to all destinations except Canada, with License Exception ENC as the usual route. | 742.15 | H |

### 3.2 Apple

| ID | Claim | Source | Conf. |
|---|---|---|---|
| C12 | Uploading to TestFlight or the App Store is an upload to a US server; distribution outside the US or Canada is subject to US export law "regardless of where your legal entity is based". Every submission raises the compliance questions unless `ITSAppUsesNonExemptEncryption` answers them. The value is `false` if the app, "including any third-party libraries it links against", uses no encryption or only exempt forms; OS-built-in encryption such as HTTPS "is exempt from export documentation upload requirements" (Apple says **typically**). Apple adds that apps using exempt encryption "might alternatively be required to submit a year-end self-classification report". Documentation approval yields a code for `ITSEncryptionExportComplianceCode`. | [Apple: Complying with Encryption Export Regulations](https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations), read through its JSON form `https://developer.apple.com/tutorials/data/documentation/security/complying-with-encryption-export-regulations.json` (the HTML page is script-rendered) | H |
| C13 | Apple's table: encryption **limited to the Apple OS** means no documentation in ASC; an **industry-standard algorithm not provided within the OS** means upload your **French encryption declaration**; **proprietary** algorithms mean CCATS plus French declaration. The French form is only required if distributing on the App Store in France. | [ASC Help: Export compliance documentation for encryption](https://developer.apple.com/help/app-store-connect/reference/app-information/export-compliance-documentation-for-encryption) | H |
| C14 | Apple states apps with encryption distributed in France are controlled by the French government; main controlled items **Secure Storage, Secure Communications, Security Anti-Virus**; exemptions **Banking and Medical**; refers to ANSSI. It also states that the developer is responsible for reviewing the EAR and for liability when claiming an exemption inaccurately. It lists "crypto functionality within Apple's operating system" among examples requiring a **determination** (the outcome can still be "no documentation"). | [ASC Help: Overview of export compliance](https://developer.apple.com/help/app-store-connect/manage-app-information/overview-of-export-compliance) | H |
| C15 | Documents are uploaded under App Information > App Encryption Documentation, before submitting to review or TestFlight review; Apple expects to clear complete submissions in about **two business days**. If no documentation is required, the plist declares it. | [ASC Help: Determine and upload app encryption documentation](https://developer.apple.com/help/app-store-connect/manage-app-information/determine-and-upload-app-encryption-documentation) | H |
| C16 | A beta build without encryption information is marked **Missing Compliance** until the questions are answered or documentation is attached in the TestFlight tab. | [ASC Help: Provide export compliance information for beta builds](https://developer.apple.com/help/app-store-connect/test-a-beta-version/provide-export-compliance-information-for-beta-builds) | H |

Apple's page of the questionnaire itself (the exact wording of the dialogs) was **not** read: ASC requires a login.

### 3.3 France

| ID | Claim | Source | Conf. |
|---|---|---|---|
| C17 | Décret 2007-663 (JO 4 May 2007), art. 3 1°: **supply, intra-EU transfer and import** of cryptology means "n'assurant pas exclusivement des fonctions d'authentification ou de contrôle d'intégrité" and not in Annex 1 are subject to **prior declaration**. Art. 4: file at least **one month** before the operation, with a technical and an administrative part. Art. 5: after one month of silence the declarant may proceed; ANSSI may issue an attestation. Art. 6: a supplier's declaration also covers intermediaries who distribute the means. Art. 7: ANSSI may ask, within a year, for technical characteristics and **source code**, or two copies. | [Décret 2007-663 as published, ARCEP-hosted PDF](https://www.arcep.fr/fileadmin/reprise/textes/decrets/d2007-663.pdf) | H on this text; **M on currency**: it is the 2007 publication, later amendments were not checked, and the consolidated Légifrance text was unreadable |
| C18 | ANSSI, page "démarches à accomplir" (published 18 Aug 2022, updated 2 Oct 2023): use in France is free; import, supply and intra-EU transfer need a declaration by the **supplier** unless exempt; "équipement assurant exclusivement des fonctions d'authentification et de contrôle d'intégrité": exemption for any operation. The page says its list is indicative and that Annex 1 of the décret is authoritative. | [Wayback snapshot (2023) of the ANSSI page](https://web.archive.org/web/2023/https://www.ssi.gouv.fr/administration/reglementation/controle-reglementaire-sur-la-cryptographie/); live page: [cyber.gouv.fr](https://cyber.gouv.fr/reglementation/reglementation-identite-confiance-numerique/controles-reglementaires-cryptographie/controle-moyen-de-cryptologie/controle-rglementaire-cryptographie-demarches/) (blocked to automated fetch) | M (archived copy; live page not read) |
| C19 | LCEN (loi 2004-575) **art. 29 and 30** (definition of a cryptology means; free use; declaration or authorisation regime): text **not read**. Only the décret that implements them was read. | Légifrance returned HTTP 403 to automated access | **Unverified** |
| C20 | Lead, 2016: an iOS developer whose app used OpenSSL declared to ANSSI by post; ANSSI said declarations are processed within one month of a complete file; approval came about two months after submission; no fee mentioned. | [Cryptomator blog, 16 Jun 2016](https://cryptomator.org/blog/2016/06/16/indepth-french-app-store/) | L (old, anecdotal) |

### 3.4 Google Play and Android

| ID | Claim | Source | Conf. |
|---|---|---|---|
| C22 | Google: the US government treats a download from US servers by someone outside the US as an export; the app "may be subject to US export laws ... even if you're not located in the US or a US national"; open sourcing does not remove this; "even if your application doesn't contain a crypto library, it may call up crypto functionality in another program"; categories named include publicly available, authentication, digital signature, mass market, ancillary; "it's up to you to determine your compliance requirements". Google blocks downloads in embargoed countries. | [Play Console Help: Export compliance](https://support.google.com/googleplay/android-developer/answer/113770?hl=en) | H |
| C23 | Developer Distribution Agreement, effective 15 Sep 2025, §4.6: use Google Play in accordance with applicable law "including any laws regarding the export of data or software to and from the United States or other relevant countries". | [Google Play Developer Distribution Agreement](https://play.google.com/about/developer-distribution-agreement.html) | H |
| C24 | Android `Signature` algorithm table: **Ed25519 is available from API level 33**; `SHA256withECDSA` from 11. | [Android reference: Signature](https://developer.android.com/reference/java/security/Signature) | H |
| C25 | Android guidance: "Android doesn't guarantee a particular provider for a given algorithm. Specifying a provider without using the Android Keystore system can cause compatibility problems in future releases." Recommended cipher: AES-GCM with 256-bit keys. | [Android: Cryptography](https://developer.android.com/privacy-and-security/cryptography) | H |

No Play Console questionnaire was found in public documentation, and the Console itself was not opened. That is
**absence of evidence**, recorded as such.

### 3.5 Comparables

| ID | Claim | Source | Conf. |
|---|---|---|---|
| C26 | `ITSAppUsesNonExemptEncryption` in public default-branch `Info.plist` files: 2FAS iOS `false`; Bitwarden Authenticator `false`; Bitwarden password manager `true` with a compliance code; mattrubin/Authenticator `false`; Ente Auth `false`; Signal-iOS `false`; Cryptomator `true` with a compliance code. | `raw.githubusercontent.com` paths: `twofas/2fas-ios` `TwoFAS/TwoFAS/Other/Info.plist`; `bitwarden/ios` `Bitwarden/Application/Support/Info.plist` and `Authenticator/Application/Support/Info.plist`; `mattrubin/Authenticator` `Authenticator/Resources/Info.plist`; `ente-io/ente` `mobile/apps/auth/ios/Runner/Info.plist`; `signalapp/Signal-iOS` `Signal/Signal-Info.plist`; `cryptomator/ios` `Cryptomator/Info.plist` | H as to file content; practice only, no compliance inference |

### 3.6 Repository facts (not claims about law)

| ID | Fact | Where |
|---|---|---|
| R1 | iOS app code uses CryptoKit (P-256 signing, Curve25519 verification) and Security; no `sealSecret`/`unsealSecret`; secrets are Keychain items through `react-native-keychain` 11.0.0. | `ezkey_mobile/ios/EzkeyMobile/Crypto/*.swift`, [`IOS_ANDROID_PARITY.md`](../../ezkey_mobile/docs/IOS_ANDROID_PARITY.md) |
| R2 | JS side: `js-sha256` for hashing only (identity hashes); no cipher found by grep of `app/`. | `ezkey_mobile/app/utils/sha256HexUtf8.ts`, `localEnrollmentIdentity.ts` |
| R3 | `Podfile.lock` pods: React Native stack, Hermes, Folly, SocketRocket 0.7.1, RNKeychain, VisionCamera, Nitro, Worklets, AsyncStorage. No OpenSSL, libsodium, Tink or similar name appears. **A name filter, not a binary audit.** | `ezkey_mobile/ios/Podfile.lock` |
| R4 | Android: `org.conscrypt:conscrypt-android:2.10.0` (now 2.10.0, not 2.8.0 as in the issue), `minSdkVersion = 31`. `IntegrationKeyVerifier` runs `Security.insertProviderAt(Conscrypt.newProvider(), 1)` in its `init`, and `verify()` calls `KeyFactory.getInstance("Ed25519")` **without** a provider, so on API 31-32 it relies on that insertion. `newEd25519Signature()` already passes the Conscrypt provider explicitly as a fallback. | `ezkey_mobile/android/app/build.gradle`, `android/build.gradle`, `.../crypto/IntegrationKeyVerifier.kt` |
| R5 | Android seal: `AES/GCM/NoPadding`, 12-byte IV, 128-bit tag, logical key as AAD, one Keystore key per installation scope; ciphertext in AsyncStorage; protects the enrollment proof token and the integration public key. | `.../crypto/SealedSecretEnvelope.kt`, ADR-MOB-0004, ADR-MOB-0006 in [`design-decisions.md`](../../product-docs/components/mobile/design-decisions.md) |
| R6 | iOS `Info.plist` on `origin/main` still contains `ITSAppUsesNonExemptEncryption = false` (added by #1640). PR #1740 (open at this writing) removes it. This analysis assumes #1740 merges and **recommends the key stays absent** until the maintainer decides. | `ezkey_mobile/ios/EzkeyMobile/Info.plist` |
| R7 | `NSAllowsArbitraryLoads = false`, `NSAllowsLocalNetworking = true`. | `Info.plist` |
| R8 | Release tracks: internal and closed (alpha) only; README says not on app stores. Play notes are written for `en-CA` and `fr-CA`. | [`MOBILE_PLAY_PUBLISHING.md`](../../ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md), [`README.md`](../../README.md) |

---

## 4. Hypotheses H1 to H10 and verdicts

| # | Verdict | One-line reason | Counter-evidence considered | Confidence |
|---|---|---|---|---|
| **H1** iOS can answer "no non-exempt encryption" | **Supported for Apple's process.** Not a legal conclusion. | Apple's own table: OS-limited encryption means no documentation ([C13](#3-claims-and-sources)); OS HTTPS is "typically exempt" ([C12](#3-claims-and-sources)). Comparable authenticators answer the same ([C26](#3-claims-and-sources)). | Apple's wording is "typically"; the answer covers "any third-party libraries it links against" and **no binary was inspected**; Apple still warns about a separate year-end report ([C12](#3-claims-and-sources)) | M-H |
| **H2** Cat. 5 Part 2 treats authentication and signature as outside confidentiality | **Confirmed, with two corrections.** | Technical Note 1 carves out authentication, signature, integrity, non-repudiation, key management in support ([C3](#3-claims-and-sources)). Correction 1: "Note 4" no longer exists as a note ([C5](#3-claims-and-sources)). Correction 2: an app whose primary function is information security is a.1, so the carve-out covers the **signature flows only**, not TLS or Android's AES | 5D002.c.1 "performing the functions of" 5A002.a leaves open whether calling OS TLS counts ([C6](#3-claims-and-sources)) | H on the carve-out, L on TLS |
| **H3** French law leaves "exclusively authentication/integrity" means free, declaration otherwise | **Confirmed on the décret text; LCEN art. 30 unread.** | Art. 3 1° of the décret and ANSSI's table ([C17](#3-claims-and-sources), [C18](#3-claims-and-sources)) | Whether the iOS app is a "moyen de cryptologie" at all, and whether OS TLS makes "exclusively" fail, is **not answered** by anything read. On Android "exclusively" fails more plainly (bundled library) | M |
| **H4** OS TLS does not change the iOS answer (US and France) | **Supported for Apple's flow (both countries); open for the statutes.** | Apple's table asks for no French declaration when crypto is OS-limited ([C13](#3-claims-and-sources)) | Not a statement of French law; EAR classification and annual report remain open ([C6](#3-claims-and-sources), Q3) | M |
| **H5** Android seal and Conscrypt call for 5D992 and perhaps the annual report | **Route confirmed; obligation not established; the seal is the weaker trigger, Conscrypt the stronger.** | 5D992.c and (e)(3) are the right route **if** classified ([C1](#3-claims-and-sources), [C2](#3-claims-and-sources), [C7](#3-claims-and-sources)). The seal uses a platform cipher and protects a credential, plausibly inside "authentication" ([C4](#3-claims-and-sources)). Conscrypt ships a general TLS/AES library in the app | Whether an export has happened (testers abroad, [C22](#3-claims-and-sources)) and whether the report is due before public release is unresolved | M |
| **H6** Apple's French path needs a declaration for a standard-crypto app, attachable in ASC | **Refuted for the current iOS app; confirmed as the path if it ships own standard crypto.** | Declaration is demanded for "industry standard algorithm, not provided within the OS" and attachable in ASC; not for OS-limited ([C13](#3-claims-and-sources), [C15](#3-claims-and-sources)) | Delay and cost: ANSSI one month by rule, about two months in 2016, no fee found; online form status unverified ([C17](#3-claims-and-sources), [C20](#3-claims-and-sources)) | M-H |
| **H7** Play has no questionnaire, same publisher duties | **Confirmed for the duties; no form found.** | Export page and DDA §4.6 ([C22](#3-claims-and-sources), [C23](#3-claims-and-sources)) | Play Console not opened; a declaration may exist in the Console flow | M |
| **H8** Publisher jurisdiction adds export rules; EU 2021/821 applies into France | **US reach confirmed; the rest not verified (light depth).** | US reach through store servers regardless of entity ([C12](#3-claims-and-sources), [C22](#3-claims-and-sources)) | EU 2021/821 and Canadian rules were **not read**; publisher jurisdiction answered by the maintainer, Canada ([Q1](#8-open-questions-for-the-maintainer-and-counsel)) | L |
| **H9** Public MIT source is treated apart from store binaries | **Confirmed in part (light depth).** | Public encryption source classified 5D002 is outside the EAR, notification only for non-standard cryptography ([C9](#3-claims-and-sources)). The note under 740.17(b) and the object-code rule mean a **store binary is not covered by the source's status** | Whether Ezkey's own protocol is "non-standard cryptography": the definition excludes published protocols ([C10](#3-claims-and-sources)), but that is a question for counsel; backend AES/HMAC are standard | M |
| **H10** New crypto can change the answer, so a trigger is needed | **Confirmed**, see [§7](#7-re-check-triggers-h10). | A position is conditional on what the app provides ([C3](#3-claims-and-sources), [C13](#3-claims-and-sources)) | None | H |

**Hypotheses this issue missed:**

| # | Statement | Verdict | Source |
|---|---|---|---|
| H11 | A TestFlight upload is already an export, so the question is live before any public release. | Confirmed (Apple's wording) | [C12](#3-claims-and-sources) |
| H12 | Under US law the stake is classification and a possible annual report, **not permission to ship to France or the EU**. | Confirmed for ECCN 5D992 (AT only) and for 5D002 under ENC (b)(1); France is not in E:1/E:2 | [C1](#3-claims-and-sources), [C7](#3-claims-and-sources) |
| H13 | The "Note 4" relief assumed in the issue does not exist any more and would not help anyway. | Confirmed | [C5](#3-claims-and-sources) |
| H14 | A plist answer is a durable declaration embedded in every build; the per-build ASC answer is not. | Confirmed (mechanism); policy call is the maintainer's | [C12](#3-claims-and-sources), [C16](#3-claims-and-sources) |

---

## 5. Position per platform and channel

Decision table, store by jurisdiction. "Position" is the **supported reading**, not a declaration.

| Channel | Jurisdiction | Classification (supported reading) | Obligation | Paperwork | Renewal | Evidence to keep |
|---|---|---|---|---|---|---|
| **TestFlight / App Store (iOS)** | Apple process | Encryption limited to the OS ([C13](#3-claims-and-sources)) | Answer the per-build question | None uploaded | Per build, until a plist value is set | This document, the ADR, the ASC answers |
| iOS | US (EAR) | Probably outside 5D002 (signatures and OS use); fallback reading: 5D992.c mass market | **Q3 (a), 2026-12-14:** no annual 740.17(e)(3) report; rely on the outside-5D002 reading ([§8](#8-open-questions-for-the-maintainer-and-counsel)) | None under that reading | Revisit at a re-check trigger | Product description, algorithm list, this analysis |
| iOS | France | Apple asks no French declaration for OS-limited encryption ([C13](#3-claims-and-sources)); statute unread ([C19](#3-claims-and-sources)) | None per Apple's flow; statutory position open | ANSSI declaration only if counsel disagrees | On functional change | Same; any ANSSI correspondence |
| iOS | Rest of EU | Not analysed beyond ANSSI's intra-EU note ([C18](#3-claims-and-sources)); 2021/821 unread | Open | Open | Open | Open |
| **Google Play** internal and closed tracks | US (EAR) | Android is **not** OS-only: Conscrypt is bundled ([R4](#36-repository-facts-not-claims-about-law)). If classified: 5D992.c mass market | Same duty as Play's own page ([C22](#3-claims-and-sources)); no form | Self-classification, then annual report if exported and classified ([C2](#3-claims-and-sources)) | Yearly | Classification note, Conscrypt version, tester list countries |
| Play | France | The seal is platform crypto protecting a credential; Conscrypt is the sticking point for "exclusively" ([C17](#3-claims-and-sources)) | Open | ANSSI declaration possible | On functional change | As above |
| **Sideload / self-built APK** | any | The community walkthrough builds from MIT source; the builder is the supplier | Theirs | Theirs | Theirs | This document is the starting point |
| **Public source repository** | US | Publicly available, standard crypto: outside the EAR if 5D002 ([C9](#3-claims-and-sources)) | None, notification only for non-standard crypto | None | None | The public URL itself |
| Publisher's home | Canada (confirmed by the maintainer, Q1) | **Not analysed** | Unknown | Unknown | Unknown | Q1 |

**What triggers an "export" while still testing.** Google and Apple both say a download from their US servers by
someone outside the US is an export ([C12](#3-claims-and-sources), [C22](#3-claims-and-sources)). Internal tracks and
TestFlight are not exempt by their name. Testers' countries decide it; the corpus does not record them.

---

## 6. Design questions challenged

### 6.1 Android seal versus platform storage

*Does the AES/GCM seal earn its keep against storing secrets directly in Keystore or via `react-native-keychain`?*

- **What the seal protects.** The enrollment proof token and the integration public key in AsyncStorage
  (ADR-MOB-0004, ADR-MOB-0006, R5). Without it, a copy of app data yields the proof token in clear.
- **Alternatives all end in AES under a Keystore key.** Android Keystore holds keys, not arbitrary values. Storing a
  secret "in Keystore" means wrapping it with an AES key, which is what the seal does. `react-native-keychain` on
  Android does the same inside the library (its exact ciphers were **not verified**, node modules absent; see §9).
  So the export position of "platform AES protecting a credential" is the same whether the code is in the app or in
  a library.
- **Costs of replacing.** Security: none gained, parity with iOS gained only in code shape. Export: none gained. Loss:
  the installation-scoped, AAD-bound design of ADR-MOB-0006.
- **Export reading of the seal alone.** The cipher is the platform's; the data is a credential; the definition of
  "authentication" covers encryption "directly related to the protection of passwords, PINs or similar data"
  ([C4](#3-claims-and-sources)). Plausible, **not certain**.
- **Verdict: keep the seal.** Removing it would weaken a property to save paperwork it does not save (option F).

### 6.2 Conscrypt scope

- **Needed?** Ed25519 `Signature` exists from **API 33** ([C24](#3-claims-and-sources)); `minSdk` is 31 ([R4](#36-repository-facts-not-claims-about-law)).
  So Conscrypt is needed only on API 31 and 32. The project's own coverage table gives about 11 points of devices
  between floors 31 and 33. **Measured later the same day (#1744): this was wrong in practice.** `Signature` exists
  from API 33, but `KeyFactory.getInstance("Ed25519")` is absent on API 33 and 34 (on 35 and 36 the name resolves to the Android Keystore factory, which rejects an ordinary X.509 key; it works from 37),
  and the app's key parsing needs it, so Conscrypt is still needed on 33 and 34.
- **The side effect is real.** `insertProviderAt(..., 1)` runs for the whole process the first time
  `IntegrationKeyVerifier` loads, even on API 33+ where the platform could answer. Android's own guidance says
  specifying a provider without Keystore can cause compatibility problems ([C25](#3-claims-and-sources)). Whether the
  app's TLS (React Native networking) or other JCA lookups then resolve to the bundled copy was **not verified**; it
  is plausible because lookups walk the provider list in order. The bundled copy updates only with the app, while the
  platform copy is updated by the OS.
- **Scoping is small.** `newEd25519Signature()` already passes the provider explicitly. `verify()` and the key parsing
  call `KeyFactory.getInstance("Ed25519")` without one and rely on the insertion; passing the provider there removes
  the need for `insertProviderAt`. (Separate PR with tests; **not done here**.)
- **Two ways to shrink the export surface.** G (scope) keeps the bundled native library; H (minSdk 33) deletes it.
  Only H gives Android the same sentence as iOS.
- **Verdict:** do G for security reasons now; put H in front of the maintainer (Q4).

### 6.3 Parity wording

Keep the at-rest difference. Change the wording: say both apps use **platform cryptography** for at-rest protection
and that the only shipped cryptographic library is Conscrypt on Android. Do not describe the difference as an export
difference until H or G has been decided. The link target for this belongs in
[`MOBILE_CRYPTO_REFERENCE.md`](../../ezkey_mobile/docs/MOBILE_CRYPTO_REFERENCE.md) (done in this PR as a pointer only).

### 6.4 Other points

- `js-sha256` is a hashing library. Hashing is not encryption; it does not change either answer ([R2](#36-repository-facts-not-claims-about-law)).
- Backend at-rest AES and HMAC are standard and public ([C9](#3-claims-and-sources)).
- A future **AES seal on iOS** would move iOS out of the "OS-limited" row only if implemented with an app-provided
  cipher; using CryptoKit AES-GCM is still OS-provided, so the Apple row would arguably not change, but the EAR view
  would then see app-level confidentiality crypto. That is why it is a re-check trigger, not a free change.

---

## 7. Re-check triggers (H10)

Reopen this document when any of these happens. A release-checklist step is proposed below; a CI guard is a possible
follow-up if the step proves skipped (not built here).

| Trigger | Why |
|---|---|
| A new dependency that contains a cipher, TLS stack or crypto library (any new entry in `Podfile.lock`, `build.gradle`, `package.json` whose purpose includes encryption) | Moves the app from "OS-limited" to "ships crypto" ([C13](#3-claims-and-sources)) |
| App-level encryption of user content on **either** platform (an iOS seal, backup or export encryption, file or database encryption) | Leaves the "authentication" carve-out ([C3](#3-claims-and-sources), [C4](#3-claims-and-sources)) |
| A change to Conscrypt: bump, removal, scope change, or a new provider | Android's one asymmetry ([R4](#36-repository-facts-not-claims-about-law)) |
| Custom TLS: certificate pinning with an own stack, a different TLS library, a VPN or proxy mode | Confidentiality performed by app code |
| A new or changed Ezkey protocol primitive, or a primitive not published | "Non-standard cryptography" ([C10](#3-claims-and-sources)) |
| First external TestFlight testers, first Play closed or production track beyond current, or a new country | Changes who receives an export and where supply happens |
| Publisher becomes a legal entity, or the jurisdiction changes (Q1) | Changes who the exporter and supplier are |
| Apple, BIS, ANSSI or Google publish a rule or wording change | Sources dated 2026-12-09 |
| A year passes since the last review, or 1 February arrives while Q3 is "yes" | Annual report date ([C2](#3-claims-and-sources)). Q3 is "no" as of 2026-12-14, so the February date is not an obligation until a trigger reopens it |
| Publishing new compiled artifacts | A built artifact is not the same as public source ([C9](#3-claims-and-sources)). Decided 2026-12-14 (Q7): v0.2.0 publishes four compiled JARs, and GHCR images come later; a further new compiled artifact reopens this position |

**Checklist step (proposal).** Before each store upload: diff `Podfile.lock` and the Android runtime classpath
against the last release; grep for the trigger list; answer "same position?" in the release note. Suggested commands
for the binary inventory that this analysis could not run:

```text
# iOS (Release archive): linked libraries and crypto symbols
otool -L Ezkey.app/Ezkey | sort
nm -u Ezkey.app/Ezkey | grep -Ei "CCCrypt|SecKey|SSL|EVP_|CCCryptor"
# Android (AAB or APK): bundled native libraries and JVM crypto
unzip -l app-release.aab | grep -E "\.so$"
./gradlew :app:dependencies --configuration releaseRuntimeClasspath | grep -Ei "conscrypt|bouncy|tink|okhttp|crypto"
```

---

## 8. Open questions for the maintainer and counsel

Answered 2026-12-14 by the owner
([#1260 comment](https://github.com/mgagp/ezkey/issues/1260#issuecomment-7701461836)). The question
text stays; the answer is in the third column.

| # | Question | Answer | Blocks |
|---|---|---|---|
| Q1 | What is the publisher's legal status and country (natural person, Québec or elsewhere)? Is Canada the home jurisdiction? | **Answered 2026-12-09:** natural person, Canada. | The home-jurisdiction row |
| Q2 | Who receives the first TestFlight build: you alone, internal testers, external testers, which countries? | **Overtaken by events (2026-12-14).** External testers are invited by email (decision of 2026-12-02), and 1 external tester has enrolled on an iPhone. | Timing |
| Q3 | Do you want to file the **annual self-classification report** (740.17(e)(3)) as a precaution, or rely on the "outside 5D002" reading? | **Answered 2026-12-14, (a).** No annual 740.17(e)(3) self-classification report, relying on the "outside 5D002" reading. Revisit at a re-check trigger. | iOS paperwork |
| Q4 | Android floor: scope Conscrypt (G) and keep API 31, or raise `minSdk` to 33 and delete it (H)? | **Answered 2026-12-09 (#1744):** `minSdk` 37 and Conscrypt deleted. The rows above that still describe Conscrypt are the record of the state before that change. | Android position |
| Q5 | Consult counsel? If yes, the bounded questions are in the next block. | **Answered 2026-12-14.** No counsel until a re-check trigger fires. | All "open" rows |
| Q6 | Which countries are enabled on the App Store and Play listings? | **Answered 2026-12-14.** The store-country reference list is Canada, the US, the EU (France included) and the UK, extended case by case and set in the consoles at public listing. Neither listing is public today. Play distribution is the **internal** test track, not a closed test. | Decision table |
| Q7 | Do you publish any compiled artifact besides the apps (Docker images, release binaries)? | **Answered 2026-12-14.** v0.2.0 publishes four compiled JARs (migration, Admin API, Auth API, Integration API) on GitHub Releases, with GHCR images later. They use standard cryptography only, and the source is public (MIT). Publishing new compiled artifacts is a re-check trigger. | H9 |

**Questions for counsel (suggested, bounded).** 2026-12-14: these remaining legal doubts are accepted and deferred until a re-check trigger fires. No counsel until then (#1260).

1. Does an authentication app that performs no confidentiality cryptography itself, but calls OS-provided TLS over
   HTTPS, fall outside ECCN 5D002 under 5D002.c.1 and 5A002.a.1, or is it 5D992.c mass market with an annual report?
2. Does the proof token fall inside the "Authentication" definition of §772.1 ("similar data")?
3. Is an individual outside the US who uploads to TestFlight or Play an "exporter" for the (e)(3) report?
4. Under LCEN art. 29-30 and décret 2007-663 as currently in force, is a mobile authentication app whose only
   confidentiality is OS-provided TLS a "moyen de cryptologie n'assurant pas exclusivement ... authentification ou
   contrôle d'intégrité"? Is Ezkey the "fournisseur" when the app is distributed by Apple?
5. Is Ezkey's open, published protocol "non-standard cryptography" under §772.1?
6. Canadian export rules for software of this kind, and any registration for a Québec-based individual.

---

## 9. What could not be verified

| Item | Why | Effect |
|---|---|---|
| LCEN (loi 2004-575) art. 29-30 text; consolidated décret 2007-663 | Légifrance returned HTTP 403 to automated access | H3 and the French rows rest on the 2007 publication and ANSSI's archived page |
| Live ANSSI pages (cyber.gouv.fr) and the declaration form status (online or postal) | Bot protection; only an archived 2023 copy of the "démarches" page was readable | Procedure, delay and cost are leads (C20), not confirmed |
| EU Regulation 2021/821 (EUR-Lex) | WAF returned a JavaScript challenge | H8 EU half unverified; no statement made about its content |
| Canadian export rules | Not attempted (light depth) | Publisher row blank |
| Apple's questionnaire dialogs | Behind App Store Connect login | The exact wording Marc will see is unknown |
| Google Play Console flow | Console not opened (and out of scope: no live systems) | H7 "no form" is absence of evidence |
| Binary inventory (IPA, AAB, transitive native libraries) | Docs-only mandate, no build | H1 depends on it; commands in [§7](#7-re-check-triggers-h10) |
| `react-native-keychain` 11 Android ciphers; app TLS provider resolution with Conscrypt first | `node_modules` absent; no device run | §6.1 and §6.2 reasoning labelled as such |
| BIS statements on mobile apps calling OS crypto | The 2017 FAQ was read; it does not address the point; BIS's main encryption page exceeded the fetch size limit | C6 remains an interpretation question |
| Current practice of Android comparables | Play listings have no public equivalent of an `Info.plist` | §1.4 is iOS only |

## 10. Document ownership and links

This file owns the **position and its sources**. Others link here and do not restate it:

- [`ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md`](../../ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md) (release prerequisite)
- [`ezkey_mobile/docs/MOBILE_CRYPTO_REFERENCE.md`](../../ezkey_mobile/docs/MOBILE_CRYPTO_REFERENCE.md) (what the app uses)
- [`product-docs/global/backlog/ideas/I-2026-11-03-assurance-ladder.md`](../../product-docs/global/backlog/ideas/I-2026-11-03-assurance-ladder.md) (store obligations row)
- [`docs/SECURITY_POSTURE.md`](../SECURITY_POSTURE.md) (no compliance claim is made in public copy)
- `ezkey_mobile/docs/IOS_TESTFLIGHT.md` Export compliance row: owned by PR #1740; after it merges, that row should link here (one-line follow-up, kept out of this PR to avoid a conflict).
