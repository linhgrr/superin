# Superin web

The Superin PWA for iPhone: a Next.js static export (`output: "export"`, React 19, Tailwind v4,
motion) that talks to the same FastAPI server as the Android app. Deployed on Vercel from `master`.

```bash
cp .env.example .env.local   # API base URL and Google client id
npm run dev                  # http://localhost:3000
npm run typecheck && npm run lint && npm test && npm run build   # the gates
```

Generated files are never hand-edited:

- `src/generated/strings/*.json`, `src/generated/icons.ts`, `openapi.json`, `public/fonts/` and
  `public/mascot/` come from `uv run python tools/codegen/generate.py` (run from the repo root).
- `src/generated/api.d.ts` comes from `npm run gen:api`, which reads that `openapi.json`.
