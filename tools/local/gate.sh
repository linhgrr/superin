#!/usr/bin/env bash
# The CI gates (.github/workflows/ci.yml + _backend-gates.yml) run on this checkout, for when GitHub Actions
# cannot run. Usage: bash tools/local/gate.sh [auto|backend|android|web|all]   (default: auto)
# auto runs only the parts this branch touches since it left master (see `affected`); all runs everything.
# The backend gate uses a private Mongo container on :27019, never the .env database. Its data lives in RAM
# (tmpfs): every test drops and rebuilds its database and indexes, and on Docker Desktop's disk that write load,
# not the CPU, was most of pytest's 43 minutes. In RAM the suite takes about 11; pytest-xdist on top made it slower.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
UV="${UV:-$HOME/.local/bin/uv.exe}"
step() { printf '\n== %s\n' "$*"; }

backend() {
  # The lints and the codegen drift check read Android and web code too, and take a minute: they always run.
  # pytest is most of the gate; `backend checks` leaves it (and ruff) out when no Python changed.
  local only="${1:-}"
  step "backend${only:+ ($only)}"
  # The codegen check below restores the tree afterwards, which must never touch uncommitted work.
  git diff --quiet || { echo "commit or stash your changes first: the codegen check resets tracked files"; return 1; }
  "$UV" sync --locked
  if [ "$only" != checks ]; then
    "$UV" run ruff check
    "$UV" run ruff format --check
    local started=
    if ! docker ps --format '{{.Names}}' | grep -qx superin-gate-mongo; then
      docker run -d --rm --name superin-gate-mongo -p 27019:27017 --tmpfs /data/db:rw,size=1g mongo:7 >/dev/null
      started=1
    fi
    SUPERIN_MONGODB_URI=mongodb://localhost:27019 "$UV" run pytest -q -p no:cacheprovider \
      || { [ -n "$started" ] && docker stop superin-gate-mongo >/dev/null; return 1; }
    [ -n "$started" ] && docker stop superin-gate-mongo >/dev/null
  fi
  "$UV" run python tools/lint/check_isolation.py
  "$UV" run python tools/lint/check_parity.py
  "$UV" run python tools/lint/check_composable_strings.py
  "$UV" run python tools/lint/check_utc_millis.py
  "$UV" run python tools/codegen/generate.py
  # Content drift only: Windows rewrites line endings on files the generator touches.
  git diff --ignore-cr-at-eol --exit-code || { echo "codegen drift"; return 1; }
  git checkout -- .   # the tree was clean: this only drops the line-ending rewrites
}

android() {
  step "android"
  JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh \
    ktlintCheck :app:assembleDebug :app:assembleDebugAndroidTest testDebugUnitTest lintDebug :app:assembleRelease --console=plain -q
  # The release APK keeps every bundled plugin's AppEntry (ci.yml "Release APK keeps every plugin's service file").
  local services found expected
  services=$(unzip -p app/build/outputs/apk/release/app-release-unsigned.apk META-INF/services/com.superin.platform.sdk.AppEntry)
  for ui in apps/*/ui; do
    [ -f "$ui/build.gradle.kts" ] || continue
    id=$(basename "$(dirname "$ui")")
    printf '%s\n' "$services" | grep -q "^com\.superin\.apps\.$id\." || { echo "plugin '$id' has no AppEntry in the release APK"; return 1; }
  done
  found=$(printf '%s\n' "$services" | grep -c .)
  expected=$(ls -d apps/*/ui/build.gradle.kts | wc -l)
  [ "$found" -eq "$expected" ] || { echo "expected $expected AppEntry lines, got $found"; return 1; }
}

web() {
  step "web"
  (cd web && npm ci --no-audit --no-fund && npm run gen:api && git diff --ignore-cr-at-eol --exit-code src/generated \
    && npm run typecheck && npm run lint && npm test && npm run build)
}

# Which parts the branch's changes since master reach, one word per line: python, android, web. Anything that is
# not clearly one side's (the gate itself, CI, a root file nobody listed) counts as all three, so a new kind of file
# makes the gate run more, never less. Codegen keeps the sides honest: a server or Android-string change that
# should have regenerated web/ or the Kotlin client shows up as codegen drift in the checks that always run.
affected() {
  local base files
  base=$(git merge-base HEAD master)
  files=$(git diff --name-only "$base" HEAD)
  if [ -z "$files" ]; then
    echo python; echo android; echo web
    return
  fi
  echo "$files" | while IFS= read -r f; do
    case "$f" in
      server/*|apps/*/service/*|apps/*/tests/*|apps/*/app.toml|tools/codegen/*|tools/evals/*|tools/lint/*) echo python ;;
      pyproject.toml|uv.lock|conftest.py|Dockerfile|deploy/*) echo python ;;
      app/*|platform/*|apps/*/ui/*|build-logic/*|gradle/*|*.gradle.kts|gradle.properties|gradlew|gradlew.bat) echo android ;;
      web/*) echo web ;;
      docs/*|*.md|design/*) ;;
      *) echo python; echo android; echo web ;;
    esac
  done | sort -u
}

auto() {
  local parts
  parts=" $(affected | tr '\n' ' ')"
  echo "changed since master:${parts}"
  case "$parts" in *" python "*) backend ;; *) backend checks ;; esac
  case "$parts" in *" android "*) android ;; *) step "android: untouched, skipped" ;; esac
  case "$parts" in *" web "*) web ;; *) step "web: untouched, skipped" ;; esac
}

case "${1:-auto}" in
  auto) auto ;;
  backend) backend ;;
  android) android ;;
  web) web ;;
  # Separate commands, never `backend && android && web`: a function called inside an && list runs with
  # set -e switched off, so a failing step neither stops it nor fails the gate.
  all) backend; android; web ;;
  *) echo "usage: $0 [auto|backend|android|web|all]"; exit 2 ;;
esac
step "gate passed: ${1:-auto}"
