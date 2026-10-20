#!/usr/bin/env bash
# .github/workflows/deploy-store.yml run from this machine, for when GitHub Actions cannot run: gate, build the
# signed AAB from HEAD and ship it to the Play internal track. Signing comes from local.properties
# (SUPERIN_UPLOAD_*), the Play key from server/secrets/play-billing-sa.json (or SUPERIN_PLAY_SA).
# Usage: bash tools/local/deploy-store.sh <versionName, e.g. 0.4.2> [--skip-gate]
# Do not push a v* tag for a build shipped this way: once Actions runs again, that push would ship it a second time.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
VN="${1:?usage: $0 <versionName> [--skip-gate]}"
UV="${UV:-$HOME/.local/bin/uv.exe}"
git diff --quiet HEAD || { echo "uncommitted changes: the build ships HEAD, commit first"; exit 1; }
[ -f "${SUPERIN_PLAY_SA:-server/secrets/play-billing-sa.json}" ] || { echo "no Play service account key"; exit 1; }
[ "${2:-}" = "--skip-gate" ] || { bash tools/local/gate.sh backend && bash tools/local/gate.sh android && bash tools/local/gate.sh web; }

VC=$("$UV" run python tools/local/play_upload.py next-code)
echo "== bundle $VN ($VC)"
JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh \
  :app:bundleRelease -PversionCode="$VC" -PversionName="$VN" --console=plain -q
OUT=app/build/outputs
mkdir -p .superpowers/releases
cp "$OUT/bundle/release/app-release.aab" ".superpowers/releases/superin-$VN-$VC.aab"
cp "$OUT/mapping/release/mapping.txt" ".superpowers/releases/superin-$VN-$VC-mapping.txt"
"$UV" run python tools/local/play_upload.py upload "$VC" "$VN" "$OUT/bundle/release/app-release.aab" "$OUT/mapping/release/mapping.txt"
