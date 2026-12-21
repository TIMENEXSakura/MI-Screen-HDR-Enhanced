set -euo pipefail
mkdir -p build/dexprobe dist
javac --release 17 -d build/dexprobe src/dev/local/miuihdr/{ScreenshotDex,RecorderDex}.java tests/DexProbe.java
javac --release 17 -cp "$ANDROID_HOME/platforms/android-37.0/android.jar" -d build/dexprobe src/dev/local/miuihdr/Lang.java src/dev/local/miuihdr/{MicStereo,MixAlignment,RecorderPower,RecorderModuleBridge,RecorderOptions,PcmFifo,PcmGain,Mp4Timeline,TimelineFile,RecorderRate,AacPriming,TeePatch,TeePatchMath}.java tests/LoopbackProbe.java tests/PcmGainTest.java tests/TimelineProbe.java tests/RecorderBridgeProbe.java tests/RecorderAudioProbe.java tests/RecorderRateProbe.java tests/AacPrimingProbe.java tests/TeePatchProbe.java
java -cp "$ANDROID_HOME/build-tools/37.0.0/lib/d8.jar" com.android.tools.r8.D8 --min-api 34 --lib "$ANDROID_HOME/platforms/android-37.0/android.jar" --output dist/dexprobe.jar build/dexprobe/dev/local/miuihdr/*.class
