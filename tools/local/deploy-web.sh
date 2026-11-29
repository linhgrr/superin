#!/usr/bin/env bash
# Build the web PWA from HEAD and ship it to Cloudflare as Workers static assets (web/wrangler.jsonc,
# https://superin-web.ngtuanlinh-148.workers.dev). Build-time config (NEXT_PUBLIC_*) comes from
# web/.env.production.local; wrangler must be logged in (`npx wrangler login`).
# Usage: bash tools/local/deploy-web.sh [--skip-gate]
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
git diff --quiet HEAD || { echo "uncommitted changes: deploy ships HEAD, commit first"; exit 1; }
[ -f web/.env.production.local ] || { echo "no web/.env.production.local (NEXT_PUBLIC_* build config)"; exit 1; }
[ "${1:-}" = "--skip-gate" ] || bash tools/local/gate.sh web

SHA=$(git rev-parse HEAD)
cd web
rm -rf out
BUILD_SHA="$SHA" npm run build
# The worker must carry the precache list, or offline serves a stale shell.
grep -q __SW_MANIFEST out/sw.js && { echo "out/sw.js was not injected"; exit 1; }
npx --yes wrangler@4 deploy --message "$(git log -1 --format='%h %s')" < /dev/null
URL=https://superin-web.ngtuanlinh-148.workers.dev
for i in 1 2 3 4 5 6; do
  curl -fsS -o /dev/null "$URL/" && { echo "live: $URL"; exit 0; }
  sleep 5
done
echo "$URL did not answer"; exit 1
