#!/usr/bin/env bash
# The app writes nothing to the system log: no android.util.Log, println or printStackTrace in the app's
# own code, so tokens, addresses and what you open can't end up in logcat or a bug report.
# Lines that are meant (a debug-only helper) are listed in .github/logging-allowed.txt as "path:text".
set -euo pipefail
allowed=.github/logging-allowed.txt
found=$(grep -rnE 'android\.util\.Log\b|(^|[^A-Za-z0-9_.])Log\.(v|d|i|w|e|wtf)\(|(^|[^A-Za-z0-9_.])println\(|\.printStackTrace\(|System\.(out|err)\.' app/src/main --include='*.kt' --include='*.java' || true)
fail=0
while IFS= read -r hit; do
  [ -n "$hit" ] || continue
  file=${hit%%:*}
  if [ -f "$allowed" ] && grep -v '^[[:space:]]*#' "$allowed" | grep -qxF "$file"; then
    continue
  fi
  echo "::error title=Logging call::$hit"
  fail=1
done <<< "$found"
if [ "$fail" != 0 ]; then
  echo "The app must not log (see SECURITY.md). Remove the call, or list the file in $allowed if it only exists in debug builds."
  exit 1
fi
echo "No logging calls in app/src/main."
