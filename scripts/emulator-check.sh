#!/bin/bash
# Installs the debug APK on an S24-sized emulator, opens the redesigned screens with clearly-marked
# simulation data, captures screenshots and fails if the app crashes. Run by GitHub Actions.
set -u
PKG=com.ralsuwaidico.doggyfree
mkdir -p shots
# Approximate Samsung Galaxy S24: 1080 x 2340 px, density 450 (≈384 dp wide)
adb shell wm size 1080x2340
adb shell wm density 450
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p 2>/dev/null; done
adb shell settings put system accelerometer_rotation 0
# The emulator's own launcher sometimes shows "isn't responding" dialogs; hide them so they do not cover screenshots.
adb shell settings put global hide_error_dialogs 1
# Android's one-time "Viewing full screen" notice would cover the landscape captures
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am force-stop com.google.android.apps.nexuslauncher
adb logcat -c
fail=0
shot() { # name section extra wait
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es section "$2" $3 >/dev/null
  sleep "$4"
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; sleep 1
  if [ -z "$(adb shell pidof $PKG)" ]; then echo "CRASH on $1"; fail=1; fi
  adb exec-out screencap -p > "shots/$1.png"
}
adb shell settings put system user_rotation 0
shot 00_first_launch_setup SETUP "" 6
shot 01_ride_portrait RIDE "--ez sim true --ez rec true" 40
shot 03_offroad OFFROAD "--ez sim true --ez rec true" 25
shot 04_rally RALLY "--ez sim true" 15
shot 05_graphs GRAPHS "--ez sim true" 30
shot 06_history HISTORY "--ez sim true --ei demoRides 2" 40
shot 07_settings SETTINGS "" 5
shot 08_bluetooth BLUETOOTH "" 5
shot 09_diagnostics_centre LAB "--ez sim true" 8
shot 10_device_diagnosis DEVICE_DIAG "--ez sim true --es diagSlot sensors" 8
shot 11_customize CUSTOMIZE "" 5
adb shell cmd window user-rotation lock 1; sleep 2
shot 02_ride_landscape RIDE "--ez sim true --ez rec true" 40
shot 12_offroad_landscape OFFROAD "--ez sim true" 20
shot 13_rally_landscape RALLY "--ez sim true" 15
adb shell cmd window user-rotation lock 0
adb logcat -d | grep -E "FATAL EXCEPTION" -A20 > shots/crash_log.txt
if [ -s shots/crash_log.txt ]; then echo "Crash log:"; head -60 shots/crash_log.txt; fail=1; fi
ls shots
exit $fail
