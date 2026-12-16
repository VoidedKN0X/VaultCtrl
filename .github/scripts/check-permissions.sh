#!/usr/bin/env bash
# The permissions the release APK asks for must be exactly the ones listed in .github/permissions.txt,
# so a new permission (from our manifest or pulled in by a library) can't slip into a release unnoticed.
# Usage: check-permissions.sh <apk>   (needs $ANDROID_HOME)
# To add or drop a permission on purpose: change .github/permissions.txt in the same push, and the
# permissions section of the README.
set -euo pipefail
apk=$1
list=.github/permissions.txt
aapt2=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -1)
# The app's own "…DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" is AndroidX's internal guard, not a permission anyone grants.
"$aapt2" dump permissions "$apk" | sed -n "s/^uses-permission\(-sdk-[0-9]*\)\{0,1\}: name='\([^']*\)'.*/\2/p" \
  | grep -v 'DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION$' | sort -u > "${RUNNER_TEMP:-/tmp}/perms-apk.txt"
grep -v '^[[:space:]]*#' "$list" | sed 's/[[:space:]]*#.*//; s/[[:space:]]*$//' | grep -v '^$' | sort -u > "${RUNNER_TEMP:-/tmp}/perms-listed.txt"
new=$(comm -23 "${RUNNER_TEMP:-/tmp}/perms-apk.txt" "${RUNNER_TEMP:-/tmp}/perms-listed.txt")
gone=$(comm -13 "${RUNNER_TEMP:-/tmp}/perms-apk.txt" "${RUNNER_TEMP:-/tmp}/perms-listed.txt")
fail=0
for p in $new; do
  echo "::error title=New permission::The APK asks for $p, which is not in $list. If it is wanted, add it there and explain it in the README."
  fail=1
done
for p in $gone; do
  echo "::error title=Permission list out of date::$list lists $p, but the APK no longer asks for it. Remove the line."
  fail=1
done
[ "$fail" = 0 ] || exit 1
echo "The APK's $(wc -l < "${RUNNER_TEMP:-/tmp}/perms-apk.txt") permissions match $list:"
cat "${RUNNER_TEMP:-/tmp}/perms-apk.txt"
