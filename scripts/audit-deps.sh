#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Checks the server's and the Android app's resolved dependencies, and the website's, against
# published advisories (OSV.dev; only public package names and versions are sent). Exits 1 if any.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
./gradlew -q :server:dependencies --configuration runtimeClasspath > "$tmp/server.txt"
if [ -d mobile ] && [ "${SKIP_ANDROID:-}" != 1 ]; then
  (cd mobile && ./gradlew -q :androidApp:dependencies --configuration releaseRuntimeClasspath) > "$tmp/android.txt"
fi
python3 -I scripts/osv_check.py "$tmp"/*.txt
(cd web && npm audit --omit=dev --audit-level=low)
