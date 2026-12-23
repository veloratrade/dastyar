#!/usr/bin/env bash
# 2.32.40 §131: end-to-end check of the automatic problem-report path, run by the release job AFTER the tested APK artifact is uploaded
# (the step is continue-on-error: it never holds the APK back). With the same token the APK carries (DASTYAR_REPORTS_TOKEN, fine-grained,
# Contents read/write on veloratrade/hamzad-reports only) it does what the app does with the Contents API:
#   1. PUT a new file  reports/dastyar/_ci-selftest/<ver>_<sha7>_<run>/report.md   (the app's report write)
#   2. GET it back and compare the text                                            (the app's summary read)
#   3. PUT it again with its sha                                                   (the app's summary update)
#   4. DELETE it with its sha                                                      (cleanup; the app never deletes)
# Usage: selftest.sh <versionName> <sha>   env: DASTYAR_REPORTS_TOKEN [REPORTS_API] [REPORTS_REPO]
# Exit 0 = PASS or skipped (no token); 1 = FAIL (error annotation + job summary). A 401/403/404 names the token permission to fix.
set -u
VER=${1:?versionName}; SHA=${2:?sha}
API=${REPORTS_API:-https://api.github.com}
REPO=${REPORTS_REPO:-veloratrade/hamzad-reports}
RUN=${GITHUB_RUN_ID:-local}
SUMMARY=${GITHUB_STEP_SUMMARY:-/dev/null}
P="reports/dastyar/_ci-selftest/${VER}_${SHA:0:7}_${RUN}/report.md"
T=$(mktemp -d)
FAILED=""

echo "## Problem-report self-test ($REPO)" >> "$SUMMARY"
if [ -z "${DASTYAR_REPORTS_TOKEN:-}" ]; then
  echo "problem-report self-test: skipped: no token (DASTYAR_REPORTS_TOKEN is not set for this build)"
  echo "- skipped: no token (DASTYAR_REPORTS_TOKEN not set for this build)" >> "$SUMMARY"
  exit 0
fi

# gh <method> <body or empty> : HTTP code in $CODE, answer in $T/out.json
gh() {
  local args=(-sS -o "$T/out.json" -w '%{http_code}' -X "$1" -H "Authorization: Bearer $DASTYAR_REPORTS_TOKEN"
    -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28" -H "User-Agent: Velora-CI-selftest/$VER")
  if [ -n "${2:-}" ]; then args+=(-H "Content-Type: application/json" --data-binary "$2"); fi
  CODE=$(curl "${args[@]}" "$API/repos/$REPO/contents/$P" 2>"$T/err.txt") || CODE=000
}
msg() { jq -r '.message // empty' "$T/out.json" 2>/dev/null | head -c 200; }
step() { echo "  $*"; echo "- $*" >> "$SUMMARY"; }
why() {
  case "$1" in
    401) echo "token invalid or expired (401)";;
    403) echo "token lacks Contents: Read and write on $REPO (403) — fix the fine-grained token's repository access/permissions";;
    404) echo "repository not visible to the token (404) — the fine-grained token must include $REPO";;
    *) echo "HTTP $1 $(msg) $(head -c 200 "$T/err.txt")";;
  esac
}
fail() { FAILED="$FAILED; $*"; echo "::error title=problem-report self-test::$*"; step "FAIL: $*"; }

TEXT="# _ci-selftest
- type: ci-selftest
- app: $VER
- commit: $SHA
- run: $RUN
Written and deleted by CI (release job); not a problem report."
B64=$(printf '%s' "$TEXT" | base64 -w0)
echo "problem-report self-test: $P"

gh PUT "$(jq -n --arg m "ci-selftest $VER" --arg c "$B64" '{message:$m, content:$c}')"
if [ "$CODE" = 201 ]; then
  FSHA=$(jq -r .content.sha "$T/out.json"); step "write: OK (201, $P)"
else
  fail "write: $(why "$CODE")"
fi

if [ -n "${FSHA:-}" ]; then
  gh GET
  if [ "$CODE" = 200 ] && [ "$(jq -r .content "$T/out.json" | base64 -d 2>/dev/null)" = "$TEXT" ]; then step "read back: OK (same text)"
  else fail "read back: $(why "$CODE")"; fi
  gh PUT "$(jq -n --arg m "ci-selftest $VER update" --arg c "$(printf '%s\nupdated' "$TEXT" | base64 -w0)" --arg s "$FSHA" '{message:$m, content:$c, sha:$s}')"
  if [ "$CODE" = 200 ]; then FSHA=$(jq -r .content.sha "$T/out.json"); step "update with sha: OK (200)"
  else fail "update with sha: $(why "$CODE")"; fi
  gh DELETE "$(jq -n --arg m "ci-selftest $VER cleanup" --arg s "$FSHA" '{message:$m, sha:$s}')"
  if [ "$CODE" = 200 ]; then step "delete: OK (200)"
  else fail "delete: $(why "$CODE") — delete $P by hand"; fi
  gh GET
  [ "$CODE" = 404 ] && step "gone: OK (404 after delete)" || fail "file still there after delete (HTTP $CODE)"
fi

rm -rf "$T"
if [ -n "$FAILED" ]; then
  echo "problem-report self-test: FAIL${FAILED}"
  echo "**Result: FAIL** (the APK artifact is not affected)" >> "$SUMMARY"
  exit 1
fi
echo "problem-report self-test: PASS"
echo "**Result: PASS**" >> "$SUMMARY"
exit 0
