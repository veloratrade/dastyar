#!/usr/bin/env bash
# 2.32.40 §131: app end-to-end check of the problem-report path on the emulator (run by ci/emulator/run.sh after smoke.py, API 34 only).
# The reporter is off on emulators; this turns it on for one start (adb setprop debug.velora.reports 1) and asks the app for one synthetic
# non-fatal (debug.velora.reports.selftest 1, emulator only). The app then does the real thing: Reporter.problem → redacted local file →
# WorkManager (network constraint) → Contents API PUT with the token compiled into this release APK. This script then looks the file up in
# veloratrade/hamzad-reports with the same token (DASTYAR_REPORTS_TOKEN), checks its fields and redaction, and deletes it.
# Never fails the emulator job: result in <out>/reports-e2e.txt, an annotation and the job summary.
# Usage: app_e2e.sh <out dir> <versionName>   env: DASTYAR_REPORTS_TOKEN [REPORTS_REPO]
set -u
OUT=${1:?out}; VER=${2:?ver}
REPO=${REPORTS_REPO:-veloratrade/hamzad-reports}
API=https://api.github.com
PKG=ir.dastyar.agent
LOG="$OUT/reports-e2e.txt"
SUMMARY=${GITHUB_STEP_SUMMARY:-/dev/null}
mkdir -p "$OUT"; : > "$LOG"
say() { echo "$*" | tee -a "$LOG"; }
result() {
  say "app e2e: $1"
  echo "## Problem reports — app end-to-end (emulator)" >> "$SUMMARY"; echo "- $1" >> "$SUMMARY"
  case "$1" in PASS*|skipped*) ;; *) echo "::warning title=problem-report app e2e::$1";; esac
  adb shell setprop debug.velora.reports 0 >/dev/null 2>&1; adb shell setprop debug.velora.reports.selftest 0 >/dev/null 2>&1
  exit 0
}
[ -n "${DASTYAR_REPORTS_TOKEN:-}" ] || result "skipped: no token for this build"
gh() { curl -sS -H "Authorization: Bearer $DASTYAR_REPORTS_TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28" "$@"; }

T0=$(date -u +%Y-%m-%dT%H%M%SZ)
adb shell setprop debug.velora.reports 1
adb shell setprop debug.velora.reports.selftest 1
adb shell am force-stop $PKG
sleep 1
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || adb shell am start -n $PKG/.MainActivity >/dev/null 2>&1
say "app started at $T0 with debug.velora.reports=1, selftest=1"

FOUND=""; FSHA=""
for i in $(seq 1 24); do
  sleep 10
  gh "$API/repos/$REPO/contents/reports/dastyar/nonfatal" -o /tmp/e2e_sigs.json -w '%{http_code}' > /tmp/e2e_code 2>/dev/null || true
  [ "$(cat /tmp/e2e_code)" = 200 ] || continue
  for sig in $(jq -r '.[] | select(.type=="dir") | .name' /tmp/e2e_sigs.json); do
    for d in $(gh "$API/repos/$REPO/contents/reports/dastyar/nonfatal/$sig" | jq -r '.[]? | select(.type=="dir") | .name'); do
      P="reports/dastyar/nonfatal/$sig/$d/report.md"
      gh "$API/repos/$REPO/contents/$P" -o /tmp/e2e_file.json 2>/dev/null || continue
      TXT=$(jq -r .content /tmp/e2e_file.json | base64 -d 2>/dev/null)
      if echo "$TXT" | grep -q "ReportedProblem: ci-selftest" && echo "$TXT" | grep -qF -- "- app: $VER "; then FOUND="$P"; FSHA=$(jq -r .sha /tmp/e2e_file.json); break 3; fi
    done
  done
done
[ -n "$FOUND" ] || { adb logcat -d -s WM-WorkerWrapper WM-Processor 2>/dev/null | tail -20 >> "$LOG"; result "FAIL: no report from the app reached $REPO within 4 min (WorkManager/network/token; see reports-e2e.txt)"; }
say "found: $FOUND"
echo "$TXT" > "$OUT/reports-e2e-report.md"
MISS=""
for f in "- type: nonfatal" "- time: " "- process: $PKG" "- device: " "- android: " "- app: $VER " "## stack trace" "## app log"; do
  echo "$TXT" | grep -qF -- "$f" || MISS="$MISS [$f]"
done
if echo "$TXT" | grep -qP '[\x{0600}-\x{065F}\x{066E}-\x{06EF}\x{06FA}-\x{06FF}]'; then MISS="$MISS [Persian text left in the report]"; fi
CODE=$(gh -X DELETE "$API/repos/$REPO/contents/$FOUND" -o /dev/null -w '%{http_code}' -H "Content-Type: application/json" \
  --data-binary "$(jq -n --arg s "$FSHA" '{message:"ci app e2e cleanup", sha:$s}')")
say "cleanup DELETE: HTTP $CODE"
[ -z "$MISS" ] || result "FAIL: report written ($FOUND) but missing/unsafe:$MISS"
result "PASS: the app wrote $FOUND (fields + redaction checked), deleted again (HTTP $CODE)"
