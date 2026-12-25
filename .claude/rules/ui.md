---
paths:
  - "ezkey_mobile/app/**/*.tsx"
  - "ezkey_mobile/app/i18n/**"
  - "ezkey-admin-ui/src/**/*.tsx"
  - "ezkey-demo-login/src/web/**"
  - "ezkey-demo-device/src/main/resources/templates/**"
---

# Interface craft (Ezkey)

Why: [design principle 21](../../product-docs/global/design-principles.md#21-interface-craft-is-the-agents-job).
Apply the published practice of the platform by default. The task will rarely mention it, and Marc is a
back-end developer: silence about the interface is not approval of it.

| Surface | Reference | In Ezkey |
|---|---|---|
| Web: Admin UI, demo login, Demo Device | [WCAG 2.2](https://www.w3.org/TR/WCAG22/) AA, [ARIA patterns](https://www.w3.org/WAI/ARIA/apg/patterns/) | Admin UI: reuse `src/components/ui/`; look and tokens in `ezkey-admin-ui/AGENTS.md` § *Visual Identity* |
| Android | [Material 3](https://m3.material.io/), [Android accessibility](https://developer.android.com/guide/topics/ui/accessibility) | Reference build; theme tokens in `app/config/theme` |
| iPhone | [Human Interface Guidelines](https://developer.apple.com/design/human-interface-guidelines/) | Same React Native screens: check what differs (back gesture, alerts, safe areas, text size) |

**Before you call a screen done:**

- **An action looks like an action.** A button carries a short verb. Its explanation is text beside it,
  never inside the tap target. A paragraph, a banner or a warning is not a button.
- **Text looks like text.** Nothing that only informs looks clickable. If a message can be dismissed,
  it has a visible control for that.
- **One main action per screen.** The others are visibly quieter, and a destructive one stands apart.
- **What the action authorizes stays visible** next to it; details fold behind a control. Shortening
  never removes a security fact (principle 12).
- **Same meaning, same look:** reuse the existing component before creating a style.
- **Everyone can use it:** 48 dp touch targets on mobile, keyboard and visible focus on the web, a role
  and a label, contrast AA, color never the only signal, French and large text without clipping.
- **Look at it.** Render the screen on each platform you changed, in EN and FR, light and dark where
  both exist. Ask what a person sees in 3 seconds: where to tap, and what that does. Put the captures
  in the PR; if you could not render one, say so.

The craft serves the flow. It is not a reason to add decoration, a component library or a screen
(principles 1 and 10). If platform practice conflicts with an Ezkey rule, name it in the PR.
