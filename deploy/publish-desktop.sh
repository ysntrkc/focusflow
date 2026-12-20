#!/usr/bin/env bash
set -euo pipefail

# SemVer 2.0.0, including prerelease and build identifiers.
semver_number='(0|[1-9][0-9]*)'
semver_prerelease="($semver_number|[0-9]*[A-Za-z-][A-Za-z0-9-]*)"
semver_pattern="^${semver_number}\.${semver_number}\.${semver_number}(-${semver_prerelease}(\.${semver_prerelease})*)?(\+[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*)?$"
desktop_url=https://focusflow.ysntrkc.dev/desktop

require_semver() {
  local LC_ALL=C
  if [[ ! $1 =~ $semver_pattern ]]; then
    echo "Invalid desktop SemVer: $1" >&2
    return 1
  fi
}

build_latest_json() (
  local version=$1 assets=$2 release_json=$3 artifact
  require_semver "$version" || return 1

  shopt -s nullglob
  local mac=("$assets/"*.app.tar.gz) windows=("$assets/"*.exe)
  local mac_signatures=("$assets/"*.app.tar.gz.sig) windows_signatures=("$assets/"*.exe.sig)
  if (( ${#mac[@]} != 1 || ${#windows[@]} != 1 ||
        ${#mac_signatures[@]} != 1 || ${#windows_signatures[@]} != 1 )); then
    echo 'Expected one macOS tarball and one Windows installer, each with a signature.' >&2
    return 1
  fi
  for artifact in "${mac[0]}" "${windows[0]}"; do
    if [[ ! -f $artifact || ! -s $artifact || ! -f $artifact.sig || ! -s $artifact.sig ]]; then
      echo "Missing or empty installer, archive, or signature: $artifact" >&2
      return 1
    fi
  done

  python3 - "$version" "$desktop_url" "$release_json" "${mac[0]}" "${windows[0]}" <<'PY'
import json
import sys
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import quote

version, desktop_url, release_json, mac_archive, windows_installer = sys.argv[1:]
base_url = f'{desktop_url}/{quote(version, safe="")}'


def platform(file):
    artifact = Path(file)
    return {
        "signature": artifact.with_name(artifact.name + ".sig").read_bytes().decode("utf-8"),
        "url": f'{base_url}/{quote(artifact.name, safe="")}',
    }


mac = platform(mac_archive)
release = json.loads(Path(release_json).read_text(encoding="utf-8"))
json.dump({
    "version": version,
    "pub_date": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "notes": release["body"] or "",
    "platforms": {
        "darwin-aarch64": mac,
        "darwin-x86_64": mac,
        "windows-x86_64": platform(windows_installer),
    },
}, sys.stdout, indent=2)
print()
PY
)

publish_to_server() (
  local version=$1 work=$2 host=${FOCUSFLOW_HOST:-ubuntu-server}
  local stage remote_command
  stage=$(ssh "$host" 'mktemp -d /tmp/focusflow-desktop.XXXXXXXX')
  trap 'ssh "$host" "rm -rf -- $stage"' EXIT
  scp -q "$work/assets/"* "$work/latest.json" "$host:$stage/"

  # Quote the arguments locally for the remote shell.
  printf -v remote_command 'sudo bash -s -- %q %q %q %q' "$stage" "$version" "$semver_pattern" "$desktop_url"
  # shellcheck disable=SC2029
  ssh "$host" "$remote_command" <<'REMOTE'
set -euo pipefail
export LC_ALL=C
stage=$1
version=$2
semver_pattern=$3
desktop_url=$4
cd /var/www/focusflow-desktop

# Serialise feed replacement and cleanup across publishers.
exec 9>/var/lock/focusflow-desktop-publish.lock
flock 9

pending=$(mktemp -d .publish.XXXXXXXX)
trap 'rm -rf -- "$pending"' EXIT
artifacts=("$stage/"*.app.tar.gz "$stage/"*.app.tar.gz.sig "$stage/"*.exe "$stage/"*.exe.sig)
if [[ -e $version ]]; then
  # A version URL may already be cached. A retry must use the same artifacts.
  for artifact in "${artifacts[@]}"; do
    if ! cmp -s -- "$artifact" "$version/${artifact##*/}"; then
      echo "Published artifacts differ for $version. Use a new version." >&2
      exit 1
    fi
  done
else
  install -d -m 755 "$pending/artifacts"
  install -m 644 -- "${artifacts[@]}" "$pending/artifacts/"
  mv -T -- "$pending/artifacts" "$version"
fi

install -m 644 -- "$stage/latest.json" "$pending/latest.json"
mv -fT -- "$pending/latest.json" latest.json

published_version=$(curl -fsS "$desktop_url/latest.json" |
  python3 -c 'import json, sys; print(json.load(sys.stdin)["version"])')
if [[ $published_version != "$version" ]]; then
  echo "Expected $version from the public feed, got $published_version." >&2
  exit 1
fi

# Keep the feed's version and the most recently published previous version.
touch -- "$version"
versions_by_date=$(find . -mindepth 1 -maxdepth 1 -type d -printf '%T@ %f\n' | sort -nr)
kept_previous=false
while read -r _ directory; do
  if [[ $directory == "$version" || ! $directory =~ $semver_pattern ]]; then
    continue
  fi
  if $kept_previous; then
    rm -rf -- "$directory"
  else
    kept_previous=true
  fi
done <<< "$versions_by_date"
echo "Published desktop $version"
REMOTE
)

main() (
  if (( $# < 1 || $# > 2 )) || [[ $1 != desktop-v* ]] || { (( $# == 2 )) && [[ $2 != --dry-run ]]; }; then
    echo 'Usage: deploy/publish-desktop.sh <desktop-vVERSION> [--dry-run]' >&2
    return 1
  fi
  local tag=$1 version=${1#desktop-v} work output repo
  require_semver "$version"
  repo=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
  work=$(mktemp -d)
  trap 'rm -rf -- "$work"' EXIT
  mkdir "$work/assets"
  (
    cd "$repo"
    gh release download "$tag" --dir "$work/assets" \
      --pattern '*.app.tar.gz' --pattern '*.app.tar.gz.sig' --pattern '*.exe' --pattern '*.exe.sig'
    gh release view "$tag" --json body > "$work/release.json"
  )
  build_latest_json "$version" "$work/assets" "$work/release.json" > "$work/latest.json"

  if (( $# == 2 )); then
    output="./desktop-publish-$version"
    mkdir -p "$output"
    install -m 644 -- "$work/latest.json" "$output/latest.json"
    echo "Wrote $output/latest.json"
  else
    publish_to_server "$version" "$work"
  fi
)

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
  main "$@"
fi
