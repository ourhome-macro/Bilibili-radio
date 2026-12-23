set -euo pipefail

out="$RUNNER_TEMP/android-smoke"
mkdir -p "$out"
image='system-images;android-35;default;x86_64'
sdkmanager 'emulator' 'platform-tools' "$image"
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
sudo chown "$(id -u)" /dev/kvm
echo no | avdmanager create avd --force --name radio --package "$image" --device pixel_5
emulator -avd radio -no-window -no-snapshot -noaudio -no-boot-anim -gpu swiftshader_indirect -camera-back none > "$out/emulator.log" 2>&1 &
emulator_pid=$!
cleanup() {
  timeout 8 adb logcat -b crash -d > "$out/crashes.txt" || true
  timeout 8 adb emu kill || kill "$emulator_pid" || true
}
trap cleanup EXIT
timeout 150 adb wait-for-device
timeout 180 bash -c 'until [[ $(adb shell getprop sys.boot_completed | tr -d "\r") == 1 ]]; do sleep 2; done'
adb shell input keyevent 82
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb install -r app/build/outputs/apk/debug/app-debug.apk
package=com.ourhome.biliradio
adb shell am start -W -n "$package/.MainActivity"

check_screen() {
  local name=$1 expected=$2
  for attempt in {1..5}; do
    if adb shell uiautomator dump /sdcard/radio.xml && adb exec-out cat /sdcard/radio.xml > "$out/$name.xml" &&
      grep -Fq "package=\"$package\"" "$out/$name.xml" && grep -Fq "$expected" "$out/$name.xml"; then
      adb exec-out screencap -p > "$out/$name.png"
      return 0
    fi
    sleep 1
  done
  adb exec-out screencap -p > "$out/$name.png"
  return 1
}

check_screen home 'Bilibili Radio'
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT BV1Q541167Qg -n "$package/.MainActivity"
check_screen shared 'BV1Q541167Qg'
adb shell pidof "$package"
