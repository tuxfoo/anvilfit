#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Builds the documentation site with the image GitHub Pages uses (offline), then checks it.
# Look at it: python3 -m http.server 8000 -d build/docs-site   then http://localhost:8000/anvilfit/
set -euo pipefail
cd "$(dirname "$0")/.."
# Under /anvilfit, like a GitHub project site, so links that forget the sub-path are caught.
base=/anvilfit
src=build/docs-src out=build/docs-site
rm -rf "$src" "$out" && mkdir -p "$out$base" && cp -r docs "$src"
printf '\nurl: http://localhost\nbaseurl: %s\n' "$base" >> "$src/_config.yml"
docker run --rm --network none --user "$(id -u):$(id -g)" -e HOME=/tmp \
  -e GITHUB_WORKSPACE=/work -e GITHUB_REPOSITORY=local/anvilfit -e JEKYLL_DISABLE_DISK_CACHE=true \
  -e INPUT_SOURCE=docs -e INPUT_DESTINATION=site -e INPUT_BUILD_REVISION=local \
  -v "$PWD/$src:/work/docs:ro" -v "$PWD/$out$base:/work/site" \
  ghcr.io/actions/jekyll-build-pages:v1.0.13
python3 scripts/check-docs-site.py "$out$base" "$base"
