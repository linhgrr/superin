# Superin mascot — generation guide

Prompts are English (image models follow English best). Generate in ONE chat thread
(e.g. ChatGPT image) so the character stays consistent. Deliver every final PNG to
`design/mascot/source/` with the exact file name listed; trimming, padding, WebP export,
dark-mode check and wiring into the app are done afterwards in the repo.

## Style block (paste at the end of every prompt)

```
STYLE: Character for "Superin", a personal AI agent app for teens and young adults —
friendly but a serious productivity product, NOT childish, NOT a kids' cartoon.
Clean modern flat vector illustration with soft subtle shading (one gentle tonal shadow
side, one soft highlight), smooth rounded geometry, confident simple silhouette,
polish level of Duolingo / Headspace / Notion characters but calmer and more mature.
Strict palette: Iris blue #3D5AFE (main body), deep blue #183CE6 (shadow side, pupils),
pale periwinkle #DEE0FF (highlights, face area), white, and a tiny accent of fresh green
#4ADE80 used only on the small sparkle. No other colours. No text, no letters, no logos,
no outlines or strokes, no gradients beyond a gentle tonal shift, no ground shadow, no
background elements. Centered, full body visible, about 12% empty padding on every side,
square 1:1, at least 1024x1024, TRUE transparent background (PNG with alpha — not a
white or checkerboard background). Must stay recognisable when shrunk to 32x32 px:
big readable eyes, no tiny details.
```

## Step 1 — Concepts (generate 2 variations each, pick ONE)

**A · Orb**
```
Design a mascot: a soft, rounded droplet/orb-shaped companion creature that floats
slightly. Iris blue body with a pale periwinkle face/belly highlight, two large simple
friendly oval eyes (white with deep-blue pupils and a small shine), a tiny calm smile,
and a four-point sparkle star floating just above its head like a little antenna light
(pale periwinkle, with one tiny green secondary sparkle). Small stubby arms, one raised
in a relaxed wave. Calm, clever, approachable — a capable assistant, not a baby.
[STYLE BLOCK]
```

**B · Pocket bot**
```
Design a mascot: a compact friendly robot companion with a rounded-square head, a deep
navy glass face-screen showing two glowing pale-periwinkle rounded eyes and a small
curved smile, an Iris blue body that floats (no legs), small rounded ear pods, and a
tiny four-point sparkle as its antenna tip (one tiny green sparkle next to it). Simple
mitten hands, one giving a small wave. Smart, reliable, warm — a capable assistant,
not a toy. [STYLE BLOCK]
```

**C · Spark**
```
Design a mascot where the brand's four-point sparkle star itself becomes the character:
a chunky, soft-cornered four-point star body in Iris blue with a pale periwinkle face
area in the centre, two large friendly oval eyes and a small smile, plus one tiny green
satellite sparkle floating near its top-right point. Tiny nub arms at most. Iconic and
geometric — it must work as a logo AND as a character. [STYLE BLOCK]
```

Pick by shrinking each candidate to thumbnail size: the winner is the one whose face
still reads at 32 px and whose silhouette is recognisable in solid black.

## Step 2 — Master reference (`mascot-master.png`)

Attach the chosen concept image, then:
```
Using the attached image as the exact character reference, redraw the SAME character —
identical proportions, colours, eye shape, face and sparkle; do not redesign anything —
in a clean front-facing neutral idle pose: relaxed arms, gentle closed-mouth smile,
looking at the viewer. This is the master reference image for every future pose.
[STYLE BLOCK]
```

## Step 3 — Poses (attach `mascot-master.png` EVERY time)

Every prompt starts with this sentence:
```
Using the attached master image as the exact character reference (identical proportions,
colours, eye shape and sparkle; do not redesign), draw the character ...
```
then the pose, then `[STYLE BLOCK]`.

| File | Pose text (after "draw the character …") | Used for |
|---|---|---|
| `mascot-wave.png` | `waving hello with one hand, warm open smile, leaning slightly toward the viewer` | onboarding 1, greeting |
| `mascot-listen.png` | `listening attentively: leaning forward a little, eyes wide and interested, one hand raised near the side of its head as if catching a sound` | onboarding 2 |
| `mascot-think.png` | `thinking: eyes looking up and to the right, one hand touching its chin, the sparkle above its head glowing a little brighter with two tiny periwinkle dots orbiting it` | "thinking" state, loading |
| `mascot-happy.png` | `celebrating: eyes closed in happy arcs, both arms raised, a small burst of three sparkles around it (one Iris blue, one periwinkle, one green)` | success, new skill learned |
| `mascot-present.png` | `presenting: one arm extended to its right side with the palm up, as if introducing something beside it; keep that side of the canvas empty` | skill discovery, home |
| `mascot-oops.png` | `apologetic and slightly confused: head tilted, sheepish smile, one hand behind its head, a single small periwinkle sweat drop` | error states |
| `mascot-rest.png` | `resting calmly: eyes peacefully closed, floating relaxed, three small periwinkle dots drifting up from it (no letters)` | empty states (no activity, no history) |
| `mascot-skills.png` | `in the centre, smiling, with five small rounded-square tiles floating in a gentle arc around it; each tile holds one simple white glyph: a checkmark, a bell, a notepad, a calendar, a wallet; tiles alternate Iris blue, teal #94F0DF, green #4ADE80 and pale periwinkle; no text` | onboarding 3 |

## Step 4 — Avatar (small sizes, 24–40 dp)

`mascot-avatar.png`:
```
Using the attached master image as the exact character reference, draw ONLY the head
and top of the body, front-facing, filling about 80% of a square canvas, centred.
Simplify slightly for tiny sizes: a little larger eyes, fewer details, keep the sparkle
small and close to the head. [STYLE BLOCK]
```
`mascot-avatar-think.png`: same prompt, plus `eyes looking up and to the right, thinking`.

## Step 5 — App icon

`icon-foreground.png`:
```
Using the attached master image as the exact character reference, draw ONLY the face
and head, front-facing, simplified for an app icon, centred inside the MIDDLE 60% of a
1024x1024 transparent canvas (everything outside that middle area must be empty —
Android adaptive-icon safe zone). The icon background colour is added separately, so do
not draw one. [STYLE BLOCK]
```
`icon-monochrome.png`:
```
The same head silhouette as a single flat white shape with the eyes cut out as
transparent holes; no shading, no other colours, same position and size, transparent
background — for Android themed icons.
```

## Delivery checklist (`design/mascot/source/`)

- [ ] `mascot-master.png`
- [ ] `mascot-wave.png`, `mascot-listen.png`, `mascot-think.png`, `mascot-happy.png`
- [ ] `mascot-present.png`, `mascot-oops.png`, `mascot-rest.png`, `mascot-skills.png`
- [ ] `mascot-avatar.png`, `mascot-avatar-think.png`
- [ ] `icon-foreground.png`, `icon-monochrome.png`

If a result comes back with a white or fake checkerboard background, ask the same thread
to "regenerate with a true transparent background"; failing that, deliver it anyway —
the background is removed during processing.
