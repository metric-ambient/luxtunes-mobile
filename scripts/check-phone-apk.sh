#!/usr/bin/env bash
# Checks that the phone APK has nothing of the TV app: no TV code, no TV home-screen entry,
# and no TV banner. The build stops if it does.
#
#   scripts/check-phone-apk.sh <phone APK> <TV APK>
#
# The TV APK is checked the other way round, so a check that finds nothing because it is
# broken would fail too. Needs Android's build tools ($ANDROID_HOME).
set -eu

PHONE="$1"
TV="$2"
TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
TV_CODE="Lio/github/metricambient/luxtunes/tv/"     # how the TV package is named inside the code

# How many times the TV package appears in an APK's code.
tv_code_in() {
    unzip -p "$1" 'classes*.dex' | grep -a -o -F "$TV_CODE" | wc -l
}

# The TV home screen's entry and the banner, as the APK's manifest lists them.
tv_parts_in() {
    {
        "$TOOLS/aapt2" dump badging "$1" | grep -i "leanback" || true
        "$TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$1" | grep -i -E "LEANBACK_LAUNCHER|android:banner|android.software.leanback" || true
    } | wc -l
}

failed=0
if [ "$(tv_code_in "$PHONE")" -ne 0 ]; then
    echo "::error::The phone APK has TV code in it ($TV_CODE)."
    failed=1
fi
if [ "$(tv_parts_in "$PHONE")" -ne 0 ]; then
    echo "::error::The phone APK's manifest has a TV launcher entry, banner, or leanback feature."
    failed=1
fi
# The other way round: the TV APK must have them, or this check is not working.
if [ "$(tv_code_in "$TV")" -eq 0 ] || [ "$(tv_parts_in "$TV")" -eq 0 ]; then
    echo "::error::The TV APK is missing its TV code or manifest entries, so this check cannot be trusted."
    failed=1
fi
[ "$failed" -eq 0 ] && echo "The phone APK has no TV code, no TV launcher entry, and no banner."
exit "$failed"
