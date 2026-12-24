# FocusFlow design system

The look is taken from stained tissue under a microscope: hematoxylin
violet for focus, eosin rose for breaks, DAB brown for progress, slide glass for the ground in
light mode and dark field in dark mode. Use it calmly: one memorable element per screen, which is
the timer numerals or the next task. Everything else stays quiet.

## Colour tokens

Defined once as CSS custom properties in `web/src/index.css` and exposed to Tailwind 4 through
`@theme`. Dark mode follows `prefers-color-scheme`.

| Token | Light | Dark | Use |
|---|---|---|---|
| `ground` | `#F5F6F9` slide glass | `#10121A` dark field | page background |
| `surface` | `#FFFFFF` | `#191C27` | sheets, inputs, the timer panel |
| `ink` | `#1D1E2C` | `#E7E8EF` | text |
| `ink-soft` | `#5B5E72` | `#A3A6B8` | secondary text (≥ 4.5:1 on ground) |
| `line` | `#DDE0EA` | `#2A2E3D` | dividers, input borders |
| `hema` | `#3D3A8C` | `#9C98F0` | focus phase, primary actions, links |
| `eosin` | `#C2486F` | `#F08DAA` | break phases |
| `dab` | `#8C5A2E` | `#D29A63` | progress: weekly goal fill, done state, focused time |
| `danger` | `#B3261E` | `#F2B8B5` | destructive actions, errors |

Primary buttons: `hema` fill with white text (dark: `hema` fill with `#10121A` text). During a
running focus the timer panel gets a 6 % `hema` wash; during a break a 6 % `eosin` wash. That
wash and the numerals are the only places colour is used for mood.

## Type

One family in two cuts, chosen for legibility (Atkinson Hyperlegible was designed for low-vision
readers; its distinct letterforms help a tired reader too). Both cover Turkish.

- Text: **Atkinson Hyperlegible Next** (`@fontsource-variable/atkinson-hyperlegible-next`),
  weights 400, 600, 700. Body 16 px / 1.5; small 14 px / 1.45. Line length ≤ 70 characters.
- Numerals: **Atkinson Hyperlegible Mono** (`@fontsource-variable/atkinson-hyperlegible-mono`),
  only for the timer and durations. Timer `clamp(5rem, 22vw, 11rem)`, weight 300–400,
  `font-variant-numeric: tabular-nums`, tight letter-spacing (-0.02em).
- Scale: 14 / 16 / 20 / 26 / 34. Headings 600, sentence case. No all-caps labels, no eyebrow
  labels above headings, no italic or coloured single-word accents.

## Layout

```
Phone (< 1024 px)                      Desktop (≥ 1024 px)
┌──────────────────────┐               ┌────┬──────────────────────┬────────────────┐
│ 18:42  Bölüm 3.2   ▮▮ │ timer strip  │ ☰  │ Today / Tasks / …    │ 18:42          │
├──────────────────────┤ (when active)│Bugün│ max-width 44rem     │ Bölüm 3.2      │
│ content, one column  │               │Odak │ left-aligned        │ ▮▮  ✓  +5      │
│                      │               │Görev│                     │ Kaldığın yer:  │
│                      │               │Gelen│                     │ "…"            │
├──────────────────────┤               │Geçmiş                     │                │
│ Bugün Odak + Görev Geçmiş│ bottom nav │ayar │                     │ timer panel    │
└──────────────────────┘               └────┴──────────────────────┴────────────────┘
```

- Content is left-aligned; lists are rows separated by `line` dividers, not cards.
- Radius: 8 px on controls, 16 px on sheets and the timer panel. Shadows only on overlays
  (dialogs, sheets), never on rows.
- Today's hero is the next task in large type (26–34 px) with its "Kaldığın yer" note and one
  primary "Odaklan" button. Not a stats block.
- Quick capture: the `+` in the phone nav, the `n` key on desktop (ignored inside inputs). One
  input, Enter saves to Gelen kutusu, Escape closes. `#` and `@` suggest tags and projects under
  the input; recognised ones show as chips below it.

## Motion

Only in answer to an action: sheets slide in, a finished task's row collapses, the timer panel's
wash cross-fades on a phase change (300 ms). Nothing animates on load. `prefers-reduced-motion`
turns all of it into instant changes.

## Words

Turkish, sentence case, plain verbs. A button says what happens: "Odaklan", "Duraklat",
"Devam et", "Bitir", "+5 dk", "Vazgeç", "Gelen kutusuna ekle", "Bugüne ekle". The same action
keeps the same word everywhere. Empty states say what to do next ("Bugün için görev seç"), and
errors say what went wrong and how to fix it, without apologising.

## Accessibility floor

Visible focus ring (2 px `hema`, offset 2 px) on every interactive element; targets ≥ 44 px on
phone; every input labelled; colour never the only signal (phase also named in text); contrast
≥ 4.5:1 for text.
