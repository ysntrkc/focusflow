#!/usr/bin/env bash
set -euo pipefail

deploy_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=deploy/publish-desktop.sh
source "$deploy_dir/publish-desktop.sh"

fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
mkdir "$fixture/assets"
mac_filename='FocusFlow Universal #1.app.tar.gz'
windows_filename='FocusFlow_1.2.3_x64-setup.exe'
printf 'mac archive' > "$fixture/assets/$mac_filename"
printf 'Windows installer' > "$fixture/assets/$windows_filename"
printf 'mac signature\n' > "$fixture/assets/$mac_filename.sig"
printf 'Windows signature\r\n' > "$fixture/assets/$windows_filename.sig"
printf '%s\n' '{"body":"## Changes\n\nQuotes: \"update\"\n"}' > "$fixture/release.json"

build_latest_json '1.2.3-rc.1+test' "$fixture/assets" "$fixture/release.json" > "$fixture/latest.json"
python3 - "$fixture/latest.json" <<'PY'
import json
import re
import sys
from datetime import datetime

with open(sys.argv[1], encoding="utf-8") as manifest:
    feed = json.load(manifest)
assert feed["version"] == "1.2.3-rc.1+test"
assert feed["notes"] == '## Changes\n\nQuotes: "update"\n'
assert re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z", feed["pub_date"])
datetime.strptime(feed["pub_date"], "%Y-%m-%dT%H:%M:%SZ")
base = "https://focusflow.ysntrkc.dev/desktop/1.2.3-rc.1%2Btest/"
mac = {"signature": "mac signature\n", "url": base + "FocusFlow%20Universal%20%231.app.tar.gz"}
windows = {"signature": "Windows signature\r\n", "url": base + "FocusFlow_1.2.3_x64-setup.exe"}
assert feed["platforms"] == {
    "darwin-aarch64": mac,
    "darwin-x86_64": mac,
    "windows-x86_64": windows,
}
PY

for version in 01.2.3 1.2 1.2.3-01 1.2.3+ '../1.2.3'; do
  if build_latest_json "$version" "$fixture/assets" "$fixture/release.json" > /dev/null 2>&1; then
    echo "Accepted invalid SemVer: $version" >&2
    exit 1
  fi
done

touch "$fixture/assets/Other.exe"
if build_latest_json 1.2.3 "$fixture/assets" "$fixture/release.json" > /dev/null 2>&1; then
  echo "Accepted multiple Windows installers" >&2
  exit 1
fi
rm -- "$fixture/assets/Other.exe" "$fixture/assets/$windows_filename.sig"
if build_latest_json 1.2.3 "$fixture/assets" "$fixture/release.json" > /dev/null 2>&1; then
  echo "Accepted a missing Windows signature" >&2
  exit 1
fi

echo "Desktop publish manifest tests passed"
