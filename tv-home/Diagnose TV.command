#!/bin/bash
# Read-only. Saves the TV's startup log to diag.txt so Claude can see what restored the old launcher.
cd "$(dirname "$0")"; HERE="$(pwd)"
ADB="$(command -v adb || echo "$HOME/platform-tools/adb")"
read -p "TV IP address: " IP
T="$IP:5555"; "$ADB" connect "$T" >/dev/null
A() { "$ADB" -s "$T" "$@"; }
[ "$(A get-state 2>/dev/null)" = "device" ] || { echo "Can't connect."; read; exit 1; }
O="$HERE/diag.txt"
{
echo "== build"; A shell getprop ro.build.fingerprint; A shell getprop ro.build.version.release
echo "== tvlauncher"; A shell dumpsys package com.google.android.tvlauncher | grep -E "versionName|codePath|pkgFlags|privateFlags|User 0|enabled=|installed=|hidden=|lastUpdateTime|firstInstallTime"
echo "== simeon.home"; A shell dumpsys package com.simeon.home | grep -E "versionName|User 0|enabled=|installed=|SYSTEM_ALERT|BOOT"
echo "== home candidates"; A shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME
echo "== preferred"; A shell dumpsys package preferred-xml 2>/dev/null | head -40
echo "== role"; A shell cmd role get-role-holders android.app.role.HOME 2>&1
echo "== disabled"; A shell pm list packages -d
echo "== top"; A shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|Hist #" | head -15
echo "== guard"; A shell settings get secure enabled_accessibility_services; A shell dumpsys accessibility | grep -E "label=|Bound"
echo "== log"; A logcat -d -b all 2>/dev/null | grep -iE "tvlauncher|simeon|HomeGuard|AdBlocker|install-existing|installExisting|restorecon.*launcher|PackageManager.*(install|enable|restor)|Background activity|BAL|START u0.*HOME|partnercustomizer|setupwraith|DefaultHome|RoleManager|preferred" | tail -600
} > "$O" 2>&1
echo "Saved diag.txt. Tell Claude it's ready."
read -p "Press Return to close."
