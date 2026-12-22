#!/usr/bin/env bash
# Copies the runner's Gradle dependency cache into a directory the image build can read.
#
# usage: export-gradle-dep-cache.sh DIRECTORY
#
# Creates DIRECTORY/modules-2, the layout Gradle expects behind GRADLE_RO_DEP_CACHE, without the
# lock files and gc.properties. Pass it on as `--build-context gradle-dep-cache=DIRECTORY`.
# Exits 2 on wrong arguments, and 1 if there is no cache to copy (run a Gradle build first) or
# DIRECTORY already holds one.
set -euo pipefail

if [[ $# -ne 1 || -z "$1" ]]; then
  echo "usage: export-gradle-dep-cache.sh DIRECTORY" >&2
  exit 2
fi

caches="${GRADLE_USER_HOME:-${HOME}/.gradle}/caches"
destination="$1"

if [[ ! -d "${caches}/modules-2" ]]; then
  echo "::error::No Gradle dependency cache at ${caches}/modules-2; run a Gradle task that resolves the dependencies first." >&2
  exit 1
fi
if [[ -e "${destination}/modules-2" ]]; then
  echo "::error::${destination}/modules-2 already exists." >&2
  exit 1
fi

mkdir -p "${destination}"
tar -C "${caches}" --exclude='*.lock' --exclude=gc.properties -cf - modules-2 | tar -C "${destination}" -xf -
du -sh "${destination}/modules-2"
