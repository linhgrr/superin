# Mascot — "Pocket bot"

Superin's agent identity (spec: `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md`, decision 7).

- `PROMPTS.md` — the prompts and the generation procedure (ChatGPT image, one thread).
- `source/` — raw generations, untouched (local only, gitignored).
- `process.py` — slices, removes the faint ground shadows, trims and pads:
  `uv run --with pillow python process.py master|poses|fix|think|heads`.
- Export (WebP into `:platform-sdk`, launcher mipmaps into `:app`), from any directory:
  `uv run --with pillow python design/mascot/process.py export`. The committed bytes were
  produced with Pillow 12.3.0.
- `clean/` — the processed set the app exports from (WebP into `:platform-sdk`):
  `idle` `listen` `think` `happy` `present` `oops` `rest` `avatar` `avatar_think`.
- `concepts/` — rejected concepts and review sheets (local only, gitignored).

Not generated (free image quota ran out; not needed): a dedicated waving hero (onboarding
page 1 uses `idle`, the home greeting uses `listen`), the apps hero (built in Compose
from the real app glyphs), head-only renders (cropped from the full-body art).
