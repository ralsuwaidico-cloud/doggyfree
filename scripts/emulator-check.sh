#!/bin/bash
# Installs the debug APK on an emulator, opens every section with clearly-marked simulation data,
# captures screenshots and fails if the app crashes. Run by GitHub Actions.
set -u
PKG=com.ralsuwaidico.doggyfree
mkdir -p shots
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p 2>/dev/null; done
adb logcat -c
fail=0
# First launch exactly as a new user sees it (setup wizard, no simulation)
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 8
adb exec-out screencap -p > shots/00_first_launch.png
i=1
for s in HOME DASH ROAD OFFROAD RALLY PERFORMANCE COMMS MEDIA RIDES GARAGE MAINTENANCE BLUETOOTH SENSORS EDITOR SETTINGS WARNINGS LAB; do
  adb shell am force-stop $PKG
  # Editing screens lock while moving, so they are captured parked (no simulated speed).
  case $s in EDITOR|GARAGE|MAINTENANCE) extra="";; *) extra="--ez sim true --ez rec true";; esac
  adb shell am start -W -n $PKG/.MainActivity --es section $s $extra >/dev/null
  sleep 7
  if [ -z "$(adb shell pidof $PKG)" ]; then echo "CRASH on $s"; fail=1; fi
  adb exec-out screencap -p > "shots/$(printf %02d $i)_$s.png"
  i=$((i+1))
done
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime" -A15 > shots/crash_log.txt
if [ -s shots/crash_log.txt ]; then echo "Crash log:"; head -60 shots/crash_log.txt; fail=1; fi
ls shots
exit $fail
