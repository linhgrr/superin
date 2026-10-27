#!/usr/bin/env bash
# Runs ON the VPS, detached from the launching SSH session (setsid), so the
# remote.io.vn relay dropping the control connection mid-switch can't abort it.
# The workflow rsyncs image.tgz + compose.yaml + this script into /opt/superin,
# launches it, then polls deploy.result for the outcome below.
#   args: $1 = new image tag (git sha)   $2 = previous tag to roll back to
set -u
cd /opt/superin || exit 1
TAG="${1:?tag}"; PREV="${2:?prev}"
result() { printf '%s\n' "$1" > deploy.result; }

# The workflow may launch this twice (a dropped launch connection gets retried),
# so take an exclusive lock -- a second overlapping instance just exits.
exec 9> .deploy.lock
flock -n 9 || { echo "another deploy is already running"; exit 0; }
rm -f deploy.result   # under the lock: the live instance owns the result file

# Load happens here (VPS-local, no relay) rather than streamed over SSH, so a
# drop can't truncate it. image.tgz was rsync'd in (resumable).
if ! gunzip -c image.tgz | docker load; then
  result "FAIL: docker load"; exit 1
fi
rm -f image.tgz

# The privacy policy (section 6) promises database backups are deleted within 30 days.
# Reinstalling the line on every deploy keeps that promise in the repo, not just on the box.
( crontab -l 2>/dev/null | grep -v superin-backup-prune
  echo '17 3 * * * find /opt/superin/backups -type f -mtime +29 -delete # superin-backup-prune' ) | crontab - || true

printf 'API_TAG=%s\n' "$TAG" > .env
if docker compose up -d --wait api && docker tag "superin-api:$TAG" superin-api:prod; then
  docker image prune -f >/dev/null 2>&1 || true   # dangling only
  # Every deploy leaves a ~1.5 GB tagged image. 44 of them filled the disk on 2026-10-27 and Mongo panicked mid-
  # checkpoint, so keep only this tag and the rollback target (prod is this tag's second name).
  for old in $(docker images superin-api --format '{{.Tag}}'); do
    case "$old" in "$TAG" | "$PREV" | prod) ;; *) docker rmi "superin-api:$old" >/dev/null 2>&1 || true ;; esac
  done
  result "OK $TAG"
else
  # Unhealthy on the new image -> put the previous tag back and bring it up.
  printf 'API_TAG=%s\n' "$PREV" > .env
  docker compose up -d --wait api >/dev/null 2>&1 || true
  result "FAIL: $TAG unhealthy, rolled back to $PREV"
  exit 1
fi
