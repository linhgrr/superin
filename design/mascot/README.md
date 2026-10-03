# Mascot — "Pocket bot"

Superin's agent identity (spec: `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md`, decision 7).

- `PROMPTS.md` — the prompts and the generation procedure (ChatGPT image, one thread).
- `source/` — raw generations, untouched (local only, gitignored).
- `process.py` — slices, removes the faint ground shadows, trims and pads:
  `uv run --with pillow python process.py master|poses|fix|think|heads`.
- `clean/` — the processed set the app exports from (WebP into `:platform-sdk`):
  `idle` `listen` `think` `happy` `present` `oops` `rest` `avatar` `avatar_think`.
- `concepts/` — rejected concepts and review sheets (local only, gitignored).

Not generated (free image quota ran out; not needed): a dedicated waving hero (onboarding
page 1 uses `idle`, the home greeting uses `listen`), the skills hero (built in Compose
from the real skill glyphs), head-only renders (cropped from the full-body art).
