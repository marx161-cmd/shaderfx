#!/usr/bin/env bash
# DESC: run one JVM test class of the module offline and print a one-line summary (gradle -q prints nothing on success)
# ARGS: <fully.qualified.TestClass> [more classes...]
set -u
cd "$(dirname "$0")/.."
filters=(); for c in "$@"; do filters+=(--tests "$c"); done
./gradlew --offline -q testDebugUnitTest "${filters[@]}"; rc=$?
for c in "$@"; do
  f="app/build/test-results/testDebugUnitTest/TEST-$c.xml"
  [ -f "$f" ] || { echo "$c: no results"; rc=1; continue; }
  python3 - "$f" <<'PY'
import sys, xml.etree.ElementTree as E
r = E.parse(sys.argv[1]).getroot()
print(f"{r.get('name')}: {r.get('tests')} tests, {r.get('failures')} failures, {r.get('errors')} errors")
PY
done
exit $rc
