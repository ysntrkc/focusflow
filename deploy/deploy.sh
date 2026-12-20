#!/usr/bin/env bash
# Build and deploy FocusFlow to ubuntu-server: back up the database, ship the jar and the web
# bundle, switch the release, restart, smoke-test, roll back the jar on failure.
# Usage: deploy/deploy.sh [ssh-host]   (default: ubuntu-server)
set -euo pipefail
host=${1:-ubuntu-server}
root=$(cd "$(dirname "$0")/.." && pwd)
release=$(date -u +%Y%m%dT%H%M%SZ)-$(git -C "$root" rev-parse --short HEAD)

(cd "$root/api" && ./mvnw -q -B -DskipTests package)
(cd "$root/web" && npm ci --no-audit --no-fund >/dev/null && npm run build >/dev/null)
jar=$(ls "$root"/api/target/focusflow-api-*.jar | grep -v plain | head -1)

ssh "$host" "mkdir -p /tmp/focusflow-$release"
scp -q "$jar" "$host:/tmp/focusflow-$release/focusflow-api.jar"
tar -C "$root/web/dist" -czf - . | ssh "$host" "mkdir -p /tmp/focusflow-$release/web && tar -C /tmp/focusflow-$release/web -xzf -"

ssh "$host" sudo bash -s -- "$release" <<'REMOTE'
set -euo pipefail
release=$1
stage=/tmp/focusflow-$release
cd /opt/focusflow

# 1. Verified backup before anything changes (skipped on the very first deploy: no schema yet).
if sudo -u postgres psql -tAc "select 1 from pg_tables where tablename='flyway_schema_history'" focusflow | grep -q 1; then
  dump=backups/focusflow-$release.dump
  sudo -u postgres pg_dump -Fc focusflow > "$dump"
  sudo -u postgres pg_restore --list "$dump" > /dev/null
  chown focusflow:focusflow "$dump"
  ls -1t backups/*.dump | tail -n +15 | xargs -r rm --
fi

# 2. Ship the release and switch.
install -d -o focusflow -g focusflow "releases/$release"
install -o focusflow -g focusflow -m 644 "$stage/focusflow-api.jar" "releases/$release/"
previous=$(readlink current || true)
ln -sfn "releases/$release" current
systemctl restart focusflow

# 3. Smoke test (Flyway runs at start-up); roll the jar back if the API does not come up.
for _ in $(seq 1 60); do
  if curl -fsS http://127.0.0.1:8080/api/v1/health > /dev/null 2>&1; then ok=1; break; fi
  sleep 2
done
if [ -z "${ok:-}" ]; then
  echo "health check failed" >&2
  journalctl -u focusflow -n 40 --no-pager >&2
  if [ -n "$previous" ]; then ln -sfn "$previous" current; systemctl restart focusflow; fi
  exit 1
fi

# 4. Web bundle only after the API is healthy.
rsync -a --delete "$stage/web/" /var/www/focusflow/
rm -rf "$stage"
ls -1dt releases/* | tail -n +6 | xargs -r rm -rf --
echo "deployed $release"
REMOTE
