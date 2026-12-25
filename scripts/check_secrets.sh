#!/usr/bin/env bash
# Fails if signing keys, private keys or access tokens are committed to the repository.
# Usage: scripts/check_secrets.sh   (run from the repository root; checks files tracked by git)
set -euo pipefail

fail=0

# 1. Files that must never be tracked.
bad_files="$(git ls-files | grep -Ei '(\.jks|\.keystore|\.p12|\.pfx|\.pem|\.key|keystore\.properties|local\.properties|google-services\.json)$' || true)"
if [[ -n "$bad_files" ]]; then
  echo "ERROR: secret-like files are tracked by git:" >&2
  echo "$bad_files" | sed 's/^/  - /' >&2
  fail=1
fi

# 2. Secret patterns inside tracked text files (binary files are skipped by grep -I).
patterns=(
  '-----BEGIN ([A-Z]+ )?PRIVATE KEY-----'
  'AKIA[0-9A-Z]{16}'
  'gh[pousr]_[A-Za-z0-9]{36}'
  'github_pat_[A-Za-z0-9_]{22,}'
  'AIza[0-9A-Za-z_-]{35}'
  'xox[baprs]-[A-Za-z0-9-]{10,}'
  '(storePassword|keyPassword)[[:space:]]*=[[:space:]]*"[^"$]+"'
)
for p in "${patterns[@]}"; do
  hits="$(git grep -I -n -E -e "$p" -- . ':!scripts/check_secrets.sh' || true)"
  if [[ -n "$hits" ]]; then
    echo "ERROR: possible secret matching /$p/:" >&2
    echo "$hits" | cut -c1-200 | sed 's/^/  /' >&2
    fail=1
  fi
done

# 3. Background network-state/Wi-Fi permissions remain forbidden (INTERNET is allowed strictly for manual GitHub updates).
net="$(git grep -n -E 'android\.permission\.(ACCESS_NETWORK_STATE|ACCESS_WIFI_STATE|QUERY_ALL_PACKAGES)' -- '*.xml' | grep -v 'tools:node="remove"' || true)"
if [[ -n "$net" ]]; then
  echo "ERROR: forbidden permission declared in a manifest:" >&2
  echo "$net" | sed 's/^/  /' >&2
  fail=1
fi

if [[ $fail -ne 0 ]]; then
  echo "Secret / permission check FAILED." >&2
  exit 1
fi
echo "Secret / permission check passed ($(git ls-files | wc -l) tracked files)."
