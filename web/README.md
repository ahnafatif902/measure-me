# MeasureMe web UI

A React and Tailwind build of the MeasureMe interface: estimate standing height
from one full-body photo. The layout, type, palette and copy are ported from the
reference design and checked against the screenshots in `../screenshots`.

## Stack

Vite and React 19. Scripts are the usual `npm run dev`, `build` and `preview`.

Tailwind CSS v4 handles styling. Design tokens live in `src/index.css` under
`@theme` (fonts, four colours, radius) and components use utilities such as
`bg-ink`, `text-ink/60`, `bg-primary`, `rounded-3xl` and `font-display`.

Icons come from lucide-react, class merging from clsx and tailwind-merge. Fonts
are self-hosted: Fraunces and Outfit woff2 in `src/assets/fonts/`, wired through
`src/fonts.css`, and `npm run fonts` re-downloads them. Nothing calls Google
Fonts at runtime, so the built app works offline.

## Tokens

| Token | Value | Used for |
| --- | --- | --- |
| `--color-bg` | `#efe8dc` | page background |
| `--color-surface` | `#fbf7f0` | cards, secondary buttons |
| `--color-ink` | `#1c1712` | text, photo frame |
| `--color-primary` | `#b8431f` | actions, markers, meter fill |
| `--font-display` | Fraunces | headings, the big number |
| `--font-sans` | Outfit | everything else |
| `--radius-card` | 1.5rem | cards |

The original brief listed near-identical values (`#f4f1ea`, a `#2b2b2b` hero,
Playfair and Inter). Where they differ the values above win, so this build
matches the screenshots. `src/index.css` keeps the brief's values as a one-line
swap.

## Structure

```
src/
  lib/measure.js                 maths ported from the app
  lib/pose.js                    detection hook (see below)
  lib/cn.js                      class merge helper
  components/measure-studio.jsx  the whole screen
  components/overlay.jsx         MeasureRod and Marker
  components/ui/button.jsx       pill button
  assets/standing.jpg            sample photo
```

## Detection

The states and copy are finished. Detection itself is a stand-in in
`src/lib/pose.js`.

- Loading the sample photo gives the numbers the reference screenshots show:
  167 cm, 5 ft 6 in, 7.3 heads, quality 92, a 1400 px span and a 193 px head,
  from `(1400 / 193) * 23 = 166.9`.
- Any other photo gives the documented weak fallback, capped at 36, unless you
  mark the points by hand, which caps at 70. Both paths exercise the real UI.
- Manual marking works fully. Tap crown, tap feet, drag the chin. Dragging a
  marker updates the estimate live and the warnings explain each cap.

To wire in real detection, replace `detectLandmarks()` with MediaPipe's pose
landmarker. Nothing else in the UI has to change.

## Preview hooks

`?demo=result` and `?demo=manual` preload a state, and `&scroll=N` scrolls. They
exist so screenshots can be compared against the reference pixel by pixel.
