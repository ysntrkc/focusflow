#!/usr/bin/env bash
# Puts the Firebase files for phone messages on the server and restarts the api (design §3.15).
# Usage: deploy/push-credentials.sh <google-services.json> <service-account.json> [ssh-host]
# Needs only ssh here, so it runs on a plain Mac too. Safe to repeat.
set -euo pipefail
[ $# -ge 2 ] || { sed -n '2,3s/^# //p' "$0" >&2; exit 2; }
services=$1
account=$2
host=${3:-ubuntu-server}
case $host in
  *.json) echo "More than two .json files were given; name the newest key only." >&2; exit 2 ;;
esac
for file in "$services" "$account"; do
  [ -s "$file" ] || { echo "Not found or empty: $file" >&2; exit 2; }
done

# The files travel inside the script on ssh's standard input: never as arguments or in /tmp.
{
  printf 'services=%s\naccount=%s\n' "$(base64 < "$services" | tr -d '\n')" "$(base64 < "$account" | tr -d '\n')"
  cat <<'REMOTE'
set -euo pipefail
umask 077
dir=/etc/focusflow/fcm
stage=$(mktemp -d /etc/focusflow/fcm.XXXXXX)
trap 'rm -rf "$stage"' EXIT
base64 -d <<<"$services" > "$stage/google-services.json"
base64 -d <<<"$account" > "$stage/service-account.json"

# Checked before anything is replaced. Prints nothing from the key.
python3 - "$stage" <<'PY'
import json, sys

try:
    services = json.load(open(sys.argv[1] + "/google-services.json"))
    account = json.load(open(sys.argv[1] + "/service-account.json"))
    project = services["project_info"]["project_id"]
    packages = [c["client_info"]["android_client_info"]["package_name"] for c in services["client"]]
    owner = account["project_id"]
    complete = account["type"] == "service_account" and account["private_key"] and account["client_email"]
except (OSError, ValueError, KeyError, TypeError) as error:
    sys.exit(f"Not the expected files ({type(error).__name__}). Give google-services.json first, then the key.")
if not complete:
    sys.exit("The second file is not a service-account key.")
if "dev.ysntrkc.focusflow" not in packages:
    sys.exit("google-services.json has no Android app dev.ysntrkc.focusflow.")
if owner != project:
    sys.exit(f"The files belong to different projects: {project} and {owner}.")
print(f"Firebase project: {project}")
PY

install -d -o root -g focusflow -m 750 "$dir"
install -o root -g focusflow -m 640 "$stage/google-services.json" "$stage/service-account.json" "$dir/"

since=$(date '+%Y-%m-%d %H:%M:%S')
systemctl restart focusflow
for _ in $(seq 1 60); do
  if curl -fsS http://127.0.0.1:8080/api/v1/health > /dev/null 2>&1; then ok=1; break; fi
  sleep 2
done
[ -n "${ok:-}" ] || { echo "The api did not come back; see journalctl -u focusflow" >&2; exit 1; }
log=$(journalctl -u focusflow --since "$since" --no-pager)
if grep -q 'Phone messages are on' <<<"$log"; then
  echo "Phone messages are on."
elif grep 'Phone messages are off' <<<"$log" >&2; then
  exit 1
else
  echo "The files are in place. Phone messages start with the next release of the api."
fi
REMOTE
} | ssh "$host" sudo bash -s
echo "Done. Delete the downloaded key now: $account"
