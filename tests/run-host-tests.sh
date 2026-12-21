#!/bin/bash
set -euo pipefail
HDR_REPO=$(cd "$(dirname "$0")/.." && pwd)
cd "$HDR_REPO"
python3 tests/test_mount_recovery.py
python3 tests/test_recorder_control.py
python3 tests/test_offline_export.py
python3 tests/test_patch_probe.py
python3 tests/test_semantic_patch.py
python3 tests/test_rgb_patch.py
python3 tests/test_patch_migration.py
python3 tests/test_ultra_hdr_property.py
python3 tests/test_module_migration.py
mkdir -p build/host-tests
javac -d build/host-tests src/dev/local/miuihdr/MixAlignment.java tests/MixAlignmentTest.java
java -cp build/host-tests dev.local.miuihdr.MixAlignmentTest
javac -d build/host-tests src/dev/local/miuihdr/Mp4Timeline.java tests/TimelineTest.java
java -cp build/host-tests dev.local.miuihdr.TimelineTest
python3 tests/test_mirror_build.py
cc -O2 tests/mirror_layout_test.c -o build/host-tests/mirror-layout
build/host-tests/mirror-layout
javac -d build/host-tests src/dev/local/miuihdr/RecorderMirror.java tests/RecorderMirrorTest.java
java -cp build/host-tests dev.local.miuihdr.RecorderMirrorTest
javac -d build/host-tests src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/LibraryLocator.java src/dev/local/miuihdr/RootInstaller.java tests/LibraryLocatorTest.java tests/RootInstallerTest.java
java -cp build/host-tests dev.local.miuihdr.LibraryLocatorTest
java -cp build/host-tests dev.local.miuihdr.RootInstallerTest
javac -d build/host-tests src/dev/local/miuihdr/InstallProgress.java tests/InstallProgressTest.java
java -cp build/host-tests dev.local.miuihdr.InstallProgressTest
HDR_API_AAR=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/io.github.libxposed/api/102.0.0" -name '*.aar' -print -quit)
python3 - "$HDR_API_AAR" <<'PY'
from pathlib import Path
from zipfile import ZipFile
import sys
with ZipFile(sys.argv[1]) as archive:
    Path('build/host-tests/libxposed-api.jar').write_bytes(archive.read('classes.jar'))
PY
HDR_TEST_CP="build/host-tests/libxposed-api.jar:${ANDROID_HOME:?}/platforms/android-37.0/android.jar"
javac -cp "$HDR_TEST_CP" -d build/host-tests src/dev/local/miuihdr/HookRuntime.java tests/HookRuntimeTest.java
java -cp "build/host-tests:$HDR_TEST_CP" dev.local.miuihdr.HookRuntimeTest
javac -cp "build/host-tests:$HDR_TEST_CP" -d build/host-tests src/dev/local/miuihdr/{ScreenshotDex,RecorderDex,RecorderExtraFps}.java tests/ExtraFpsTest.java
java -cp "build/host-tests:$HDR_TEST_CP" dev.local.miuihdr.ExtraFpsTest
javac -d build/cold src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/{AudioBufferPolicy,CaptureClock,AutoPhase,PcmFifo,SyncFit,PcmGain}.java $(find tests/recorder-cache-stubs -name '*.java') src/dev/local/miuihdr/Recorder{Communication,Options,Snapshot,Context,Settings}.java tests/RecorderColdStartTest.java tests/GlobalBufferTest.java tests/PcmGainTest.java
java -cp build/cold dev.local.miuihdr.RecorderColdStartTest
java -cp build/cold dev.local.miuihdr.GlobalBufferTest
java -cp build/cold dev.local.miuihdr.PcmGainTest
javac -d build/host-tests src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/PatchChoice.java tests/PatchChoiceTest.java
java -cp build/host-tests dev.local.miuihdr.PatchChoiceTest
javac -d build/host-tests src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/{AudioBufferPolicy,CaptureClock,AutoPhase,PcmFifo,TeePatchMath,SyncFit,SyncTone,SyncFlash}.java tests/CaptureClockTest.java tests/BufferSyncTest.java tests/TeePatchTest.java tests/AutoSyncTest.java
java -cp build/host-tests dev.local.miuihdr.TeePatchTest
java -cp build/host-tests dev.local.miuihdr.AutoSyncTest
c++ -std=c++17 -Wall -Wextra -Werror tests/capture_origin_test.cpp -o build/host-tests/test-origin
build/host-tests/test-origin
java -cp build/host-tests dev.local.miuihdr.CaptureClockTest
java -cp build/host-tests dev.local.miuihdr.BufferSyncTest
javac -cp build/host-tests -d build/host-tests src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/SyncFit.java tests/SyncFitTest.java
java -cp build/host-tests dev.local.miuihdr.SyncFitTest

python3 tests/test_module_query.py
python3 tests/test_locales.py
javac -d build/host-tests src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/ModuleCatalog.java tests/ModuleCatalogTest.java
java -cp build/host-tests dev.local.miuihdr.ModuleCatalogTest dist/unsigned.apk

mkdir -p build/entry
javac -d build/entry src/dev/local/miuihdr/{Lang,ModuleCatalog,ModuleEntry}.java \
  tests/recorder-cache-stubs/android/{content/{Context,ContentResolver,SharedPreferences},os/{Bundle,Looper},net/Uri}.java \
  $(find tests/entry-stubs -name '*.java') tests/ModuleEntryTest.java
java -cp build/entry dev.local.miuihdr.ModuleEntryTest
