#!/usr/bin/env bash
# 2.32.43 (owner 2026-12-24): a Maven/network flake must not fail the gate, a failing test must.
# Runs ./gradlew with the given arguments. When it fails AND its output shows a dependency-download/network failure (Maven Central 429/5xx,
# connection reset, timeout) and NO test failure, it waits and runs the same command again (at most 3 attempts in all). Any other failure
# (a compile error, a failing test, a missing artifact that a retry cannot bring) fails at once with the original exit code.
# Gradle's own per-request retry is raised too (org.gradle.internal.repository.max.retries / initial.backoff).
# Usage: ci/gradle_retry.sh <gradle args…>      Self-test: ci/gradle_retry.sh --selftest
set -u
NET='Received status code (429|5[0-9][0-9])|Could not GET |Could not HEAD |Could not download |Connection reset|Connect timed out|Read timed out|connect timed out|Remote host terminated the handshake|Network is unreachable|Temporary failure in name resolution|Could not get resource|SSLHandshakeException|Premature end of Content-Length|Connection refused'
TESTFAIL='tests completed, [0-9]+ failed|There were failing tests|Test.*FAILED$|Compilation error|e: file:|Execution failed for task .*compile'
COMPILE='Compilation error|e: file:|Execution failed for task .*compile'
robo_fetch_only() {  # 2.32.44: every failed test failed in Robolectric's MavenArtifactFetcher (its android-all download), none ran an assertion
  local f m
  f=$(grep -Ec '^[^>].* > .* FAILED$' "$1")
  m=$(grep -E -A1 '^[^>].* > .* FAILED$' "$1" | grep -c 'at MavenArtifactFetcher')
  [ "$f" -gt 0 ] && [ "$f" = "$m" ] && ! grep -Eq "$COMPILE" "$1"
}
is_net_only() {  # $1 = log file; 0 when the failure is a network/dependency flake only
  { grep -Eq "$NET" "$1" && ! grep -Eq "$TESTFAIL" "$1"; } || robo_fetch_only "$1"
}
if [ "${1:-}" = "--selftest" ]; then
  t=$(mktemp)
  ok=1
  printf '> Could not GET https://repo.maven.apache.org/x.jar. Received status code 429 from server: Too Many Requests\n' > "$t"; is_net_only "$t" || { echo "FAIL 429"; ok=0; }
  printf 'Read timed out\n' > "$t"; is_net_only "$t" || { echo "FAIL timeout"; ok=0; }
  printf '1232 tests completed, 1 failed\nCould not GET x\n' > "$t"; is_net_only "$t" && { echo "FAIL test+net must not retry"; ok=0; }
  printf "e: file:///a.kt:3:1 Unresolved reference\n" > "$t"; is_net_only "$t" && { echo "FAIL compile"; ok=0; }
  printf 'BUILD FAILED\n' > "$t"; is_net_only "$t" && { echo "FAIL plain"; ok=0; }
  printf 'ir.x.ClickTargetsTest > a FAILED\n    java.lang.AssertionError at MavenArtifactFetcher.java:129\nir.x.B > b FAILED\n    java.lang.AssertionError at MavenArtifactFetcher.java:129\n2 tests completed, 2 failed\n> Task :app:testReleaseUnitTest FAILED\n' > "$t"; is_net_only "$t" || { echo "FAIL robolectric fetch"; ok=0; }
  printf 'ir.x.A > a FAILED\n    java.lang.AssertionError at MavenArtifactFetcher.java:129\nir.x.B > b FAILED\n    java.lang.AssertionError at BTest.kt:12\n2 tests completed, 2 failed\n' > "$t"; is_net_only "$t" && { echo "FAIL fetch+real test must not retry"; ok=0; }
  rm -f "$t"; [ $ok = 1 ] && echo "gradle_retry selftest OK" && exit 0; exit 1
fi
MAX=3
for i in $(seq 1 $MAX); do
  log=$(mktemp)
  set -o pipefail
  ./gradlew "$@" -Dorg.gradle.internal.repository.max.retries=6 -Dorg.gradle.internal.repository.initial.backoff=2000 2>&1 | tee "$log"
  rc=$?
  set +o pipefail
  [ $rc = 0 ] && { rm -f "$log"; exit 0; }
  if [ $i -lt $MAX ] && is_net_only "$log"; then
    w=$((60 * i))
    echo "::warning title=Gradle network flake::attempt $i of $MAX failed on a dependency download ($(grep -Eom1 "$NET" "$log")); same command again in ${w}s"
    rm -f "$log"; sleep $w; continue
  fi
  rm -f "$log"; exit $rc
done
