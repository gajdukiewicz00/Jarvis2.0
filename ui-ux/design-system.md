# Jarvis Desktop — Design System (foundation)

`apps/desktop-javafx/src/main/resources/css/jarvis-design.css`, loaded LAST in `DesktopShellHost`
so it overrides the legacy `shell.css` / `stark-lab.css` HUD look across every screen that uses the
shared `shell-*` classes.

## Direction
Calm, professional, dark-first. Depth from surface layering + hairline borders, **not** glowing
shadows. One restrained accent. The neon-cyan game-HUD aesthetic (glow dropshadows, gradient
surfaces, per-module random colors) is removed.

## Tokens (CSS looked-up colors on `.root`/`.shell-root`)
| Group | Token | Value |
|---|---|---|
| Background | `-j-bg` | `#0B0D10` |
| Surfaces | `-j-surface` / `-j-surface-2` / `-j-surface-3` | `#12151A` / `#171B22` / `#1E232B` |
| Borders | `-j-border` / `-j-border-strong` | `#262B33` / `#333A44` |
| Accent | `-j-accent` (+ weak/text) | `#6E8BFF` |
| Status | `-j-success` / `-j-warning` / `-j-danger` / `-j-info` | `#4ED08A` / `#E5B567` / `#E5677E` / `#6EC0E5` (+ `-weak` tints) |
| Text | `-j-text` / `-j-text-2` / `-j-text-3` | `#E8EBF0` / `#A2AAB8` / `#6B7280` |
| Shape | `-j-radius` / `-j-radius-sm` / `-j-radius-pill` | `10px` / `7px` / `999px` |

## Components restyled centrally (shared classes)
- **Cards**: `shell-section-card` — flat surface, hairline border, no glow; `:hover` lifts a step.
- **Buttons**: ONE system — `shell-action-button` (neutral), `.primary` (accent-filled),
  `shell-action-button-danger`. Same on every screen (replaces per-page/per-module button colors).
- **Status pills**: `shell-status-pill` + semantic `shell-status-tone-*` (ready/warning/error/info/muted)
  — consistent status color instead of per-module random accents.
- **Titles**: `shell-page-title` / `shell-page-subtitle` / `shell-section-title` / `shell-section-subtitle`.
- **Inputs**: `text-field` / `password-field` / `text-area` (incl. the `.content` fix so TextArea is
  not white on dark), `combo-box` — one style, visible focus ring (`-j-focus`).
- **Tables / lists / scrollbars**: quiet rows, hairline separators, slim unobtrusive scrollbars.
- **Focus**: global visible focus ring for keyboard navigation.

## What a re-theme does NOT fix (structural, still per-screen work)
The core UX problems are baked into the **Kotlin view structure** as inline styles, not CSS —
proven by the baseline vs after render of Control Center: a CSS layer alone barely changed it
because every tile hardcoded `-fx-background-color` + a per-feature `accent`. The real redesign
requires converting each view's inline styles to the shared classes and rebuilding hierarchy /
states / IA. Control Center was done as the first vertical slice (see `final-review.md`); the
remaining 13 feature views are staged.
