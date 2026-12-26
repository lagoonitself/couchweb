#!/usr/bin/env bash
# Publishes site/ to https://lagoon-movies.pages.dev. Run it from main, with everything committed.
set -euo pipefail
cd "$(dirname "$0")/.."
fail() { echo "$*" >&2; exit 1; }
[ "$(git branch --show-current)" = main ] || fail "Publish from main."
[ -z "$(git status --porcelain -- site)" ] || fail "Commit your changes to site/ first."
# Cloudflare takes down whatever is missing from what goes up.
for need in index.html 404.html _headers _redirects style.css page.js room.js; do [ -f "site/$need" ] || fail "site/$need is missing."; done
npx wrangler pages deploy site --project-name lagoon-movies --branch main
