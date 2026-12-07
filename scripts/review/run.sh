#!/bin/bash
# Approximate Samsung Galaxy S24: 1080 x 2340 px, density 450 (≈384 dp wide).
adb shell wm size 1080x2340
adb shell wm density 450
adb install -r doggyfree.apk
PKG=com.ralsuwaidico.doggyfree
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p 2>/dev/null; done
adb logcat -c
python3 scripts/review/drive.py
mkdir -p review
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime" -A15 > review/crash_log.txt
echo "crash log lines: $(wc -l < review/crash_log.txt)"
exit 0
