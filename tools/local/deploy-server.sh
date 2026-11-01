#!/usr/bin/env bash
# .github/workflows/deploy-server.yml run from this machine, for when GitHub Actions cannot run: build the api
# image from HEAD, ship it to the VPS, switch to it (deploy/remote-deploy.sh rolls back if it is unhealthy).
# Usage: bash tools/local/deploy-server.sh [--skip-gate]
# The relay drops connections about 30s in when the VPS rotates its route, so every step is short and retried,
# and the image upload resumes from what already arrived (no rsync on Git Bash: tail -c + append, then sha256).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
git diff --quiet HEAD || { echo "uncommitted changes: deploy ships HEAD, commit first"; exit 1; }
[ "${1:-}" = "--skip-gate" ] || bash tools/local/gate.sh backend

TAG=$(git rev-parse HEAD)
KEY="$HOME/.ssh/id_ed25519_rinkuzu_api_vps"
SSH=(ssh -i "$KEY" -p 13086 -o ConnectTimeout=20 -o ServerAliveInterval=10 -o ServerAliveCountMax=3 root@remote.io.vn)
rssh() { local a; for a in 1 2 3 4 5 6 7 8; do "${SSH[@]}" "$1" && return 0; echo "  (ssh retry $a)" >&2; sleep 8; done; return 1; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT

echo "== build superin-api:$TAG"
docker build -t "superin-api:$TAG" .
docker save "superin-api:$TAG" | gzip > "$TMP/image.tgz"
SIZE=$(stat -c %s "$TMP/image.tgz"); SUM=$(sha256sum "$TMP/image.tgz" | cut -d' ' -f1)
echo "   $SIZE bytes"

PREV=$(rssh "sed -n 's/^API_TAG=//p' /opt/superin/.env 2>/dev/null" | tr -d '\r'); PREV=${PREV:-prod}
echo "== rollback target $PREV"

echo "== upload (resumable)"
rssh "rm -f /opt/superin/image.tgz.part"
for a in $(seq 1 40); do
  HAVE=$(rssh "stat -c %s /opt/superin/image.tgz.part 2>/dev/null || echo 0" | tr -d '\r')
  [ "$HAVE" -ge "$SIZE" ] && break
  echo "   $HAVE / $SIZE"
  tail -c +"$((HAVE + 1))" "$TMP/image.tgz" | "${SSH[@]}" "cat >> /opt/superin/image.tgz.part" || sleep 5
done
[ "$(rssh "sha256sum /opt/superin/image.tgz.part | cut -d' ' -f1" | tr -d '\r')" = "$SUM" ] \
  || { echo "uploaded image does not match"; exit 1; }
rssh "mv /opt/superin/image.tgz.part /opt/superin/image.tgz"
for f in deploy/compose.yaml deploy/remote-deploy.sh; do
  for a in 1 2 3 4 5; do "${SSH[@]}" "cat > /opt/superin/$(basename "$f")" < "$f" && break; sleep 5; done
done

echo "== switch (detached on the VPS)"
rssh "cd /opt/superin && rm -f deploy.result && setsid bash remote-deploy.sh '$TAG' '$PREV' >deploy.log 2>&1 </dev/null & echo launched"
for a in $(seq 1 40); do
  R=$(rssh "cat /opt/superin/deploy.result 2>/dev/null" | tr -d '\r') || true
  case "$R" in
    "OK $TAG") echo "$R"; break ;;
    FAIL*) echo "$R"; rssh "tail -n 40 /opt/superin/deploy.log" || true; exit 1 ;;
    *) sleep 10 ;;
  esac
done
[ "${R:-}" = "OK $TAG" ] || { echo "deploy did not report a result in time"; exit 1; }

HEALTHY=
for i in 1 2 3 4 5 6; do curl -fsS https://superin-api.rinkuzu.app/health && { echo; HEALTHY=1; break; }; sleep 5; done
[ -n "$HEALTHY" ] || { echo "public health check failed"; exit 1; }

# Every deploy leaves a ~650 MB image here; keep only this one and the rollback target.
docker images --format '{{.Repository}}:{{.Tag}}' | grep '^superin-api:' \
  | grep -v -e ":$TAG\$" -e ":$PREV\$" | xargs -r docker rmi >/dev/null || true
