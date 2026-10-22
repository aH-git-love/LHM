#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
adb logcat -d 2>/dev/null | grep -A 25 "FATAL EXCEPTION\|AndroidRuntime.*Exception\|com.fj.imgextract" | grep -E "imgextract|Exception|at com\.fj" | tail -30