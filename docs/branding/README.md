# GitHub repository presentation

This page owns what the GitHub repository page shows outside the files: the About box, the topics
and the social preview image. They are repository settings, so this page records them; changing a
setting means changing this page in the same PR. The tone follows
[`product-intent.md`](../../product-docs/global/product-intent.md) § *Why it stays discreet*: the
settings help people who already look for self-hosted MFA, and they seek no attention beyond that.

## About box

- **Description:** "Open-source, self-hosted cryptographic MFA platform: backend APIs, a mobile app
  as the secure device, and an Admin UI. Public alpha." It reuses the README's first line and
  settles row R10 of [`POSTURE-984-INVENTORY.md`](../reviews/POSTURE-984-INVENTORY.md).
- **Website:** `https://ezkey.org`.
- **Topics (13 of 20 allowed):** `mfa`, `multi-factor-authentication`, `2fa`,
  `two-factor-authentication`, `2factor`, `authentication`, `self-hosted`, `cryptography`,
  `security`, `java`, `spring-boot`, `react-native`, `postgresql`.
- **Topics left out on purpose:** `webauthn`, `fido2` and `passkeys` (Ezkey implements none of
  them, see the README); `totp` (Ezkey aims higher than TOTP); `identity`, `sso` and `oidc` (no
  identity-provider parity); `passwordless` (not a claim the product intent makes).

Check the live values:

```bash
gh repo view mgagp/ezkey --json description,homepageUrl,repositoryTopics
```

## Social preview

The image shown when someone shares a link to the repository or to ezkey.org. One file serves
both.

- **Image:** [`sites/ezkey-org/social-preview.png`](../../sites/ezkey-org/social-preview.png),
  1280×640 PNG (the size GitHub recommends), under 1 MB. Every ezkey.org page names it in
  `og:image` and `twitter:image` as `https://ezkey.org/social-preview.png`; social networks do not
  render the SVG logo used there before.
- **Source:** [`social-preview.html`](social-preview.html): the ezkey.org gradient, the repository
  logo (`logo.svg`), the README's description, "Open source · MIT" and "Public alpha".
- **Regenerate** (Git Bash, from the repository root; Edge works with the same flags):

  ```bash
  "/c/Program Files/Google/Chrome/Application/chrome.exe" --headless --hide-scrollbars \
    --force-device-scale-factor=1 --window-size=1280,640 --allow-file-access-from-files \
    --screenshot="$(pwd -W)/sites/ezkey-org/social-preview.png" \
    "file:///$(pwd -W)/docs/branding/social-preview.html"
  ```

- **After a change, publish it twice:** GitHub offers no API for the social preview, so the
  maintainer uploads the PNG under **Settings → General → Social preview → Edit → Upload an
  image** (current image uploaded 2026-12-18). ezkey.org serves the new file after its next
  deploy.

## GitHub features not used, by choice

- **Discussions:** one more channel to watch for a single maintainer who already commits to a
  14-day first response on issues ([`CONTRIBUTING.md`](../../CONTRIBUTING.md)).
- **Sponsors and `FUNDING.yml`:** the project seeks no funding (product intent, *Nature and
  ambition*).
- **Profile README and pinned promotion:** the maintainer stays discreet.
