#!/bin/bash
# Usage: ui_dump.sh <device_serial> [filter_regex]
export MSYS_NO_PATHCONV=1
ADB="C:/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/adb.exe"
SER="${1:-ed2ec207}"
FILTER="${2:-.}"
"$ADB" -s "$SER" shell uiautomator dump /sdcard/ui_dump.xml >/dev/null 2>&1
"$ADB" -s "$SER" shell cat /sdcard/ui_dump.xml 2>/dev/null | sed 's/></>\n</g' | grep -E 'text="[^"]+"|content-desc="[^"]+"' | sed -E 's/.*text="([^"]*)".*bounds="\[([-0-9]+),([-0-9]+)\]\[([-0-9]+),([-0-9]+)\]".*/T: \1 @(\2,\3,\4,\5)/; s/.*content-desc="([^"]*)".*bounds="\[([-0-9]+),([-0-9]+)\]\[([-0-9]+),([-0-9]+)\]".*/D: \1 @(\2,\3,\4,\5)/' | grep -E "$FILTER"
