set -euo pipefail

out="$RUNNER_TEMP/android-smoke"
mkdir -p "$out"
image='system-images;android-35;default;x86_64'
sdkmanager 'emulator' 'platform-tools' "$image"
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
sudo chown "$(id -u)" /dev/kvm
avdmanager create avd --force --name radio --package "$image" --device pixel_5 \
  --path "$ANDROID_AVD_HOME/radio.avd" <<< no
test -s "$ANDROID_AVD_HOME/radio.avd/config.ini"
if [[ ! -f "$ANDROID_AVD_HOME/radio.ini" ]]; then
  printf 'avd.ini.encoding=UTF-8\npath=%s/radio.avd\ntarget=android-35\n' "$ANDROID_AVD_HOME" > "$ANDROID_AVD_HOME/radio.ini"
fi
emulator -list-avds | grep -Fx radio
adb start-server
emulator -avd radio -no-window -no-snapshot -no-audio -no-boot-anim -gpu swiftshader -camera-back none > "$out/emulator.log" 2>&1 &
emulator_pid=$!
cleanup() {
  if kill -0 "$emulator_pid" 2>/dev/null; then
    timeout 8 adb logcat -b crash -d > "$out/crashes.txt" || true
    timeout 8 adb emu kill || kill "$emulator_pid" || true
  else
    tail -60 "$out/emulator.log"
  fi
}
trap cleanup EXIT
deadline=$((SECONDS + 240))
until [[ $(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; do
  kill -0 "$emulator_pid" 2>/dev/null && (( SECONDS < deadline )) || exit 1
  sleep 2
done
adb shell input keyevent 82
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
package=com.ourhome.biliradio
tools="$ANDROID_HOME/build-tools/35.0.0"
previous="$RUNNER_TEMP/previous.apk"
curl --fail --location --retry 3 --silent --show-error --max-time 75 \
  'https://github.com/ourhome-macro/Bilibili-radio/releases/download/v0.3.0/Bilibili.Radio_0.3.0_android.apk' -o "$previous"
echo "4c346c7c39b9401daf712452adf3014f93d95c27f0a90497fbb9fc3be91ccf93  $previous" | sha256sum --check
test_key="$RUNNER_TEMP/radio-smoke.p12"
keytool -genkeypair -alias smoke -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Radio Emulator' \
  -keystore "$test_key" -storetype PKCS12 -storepass android -keypass android -noprompt
test_sign() {
  "$tools/apksigner" sign --ks "$test_key" --ks-key-alias smoke --ks-pass pass:android \
    --v4-signing-enabled false --out "$RUNNER_TEMP/$2" "$1"
}
test_sign "$previous" previous-debug.apk
test_sign app/build/outputs/apk/debug/app-debug.apk current-debug.apk
test_sign app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk checks.apk
adb install "$RUNNER_TEMP/previous-debug.apk"
adb shell am start -W -n "$package/.MainActivity"

check_screen() {
  local name=$1 expected=$2
  for attempt in {1..5}; do
    if adb shell uiautomator dump /sdcard/radio.xml && adb exec-out cat /sdcard/radio.xml > "$out/$name.xml"; then
      if grep -Fq "text=\"Quickstep isn't responding\"" "$out/$name.xml" && grep -Fq 'resource-id="android:id/aerr_wait"' "$out/$name.xml"; then
        echo 'Android launcher stalled during emulator boot. Waiting for Quickstep.'
        adb exec-out screencap -p > "$out/launcher-dialog.png"
        tap "$name" 'android:id/aerr_wait'
      elif grep -Fq "package=\"$package\"" "$out/$name.xml" && grep -Fq "$expected" "$out/$name.xml"; then
        adb exec-out screencap -p > "$out/$name.png"
        return 0
      fi
    fi
    sleep 1
  done
  adb exec-out screencap -p > "$out/$name.png"
  return 1
}

tap() {
  python3 - "$out/$1.xml" "$2" <<'PY'
import re, subprocess, sys, xml.etree.ElementTree as xml
target = sys.argv[2]
for node in xml.parse(sys.argv[1]).iter('node'):
    if target in (node.get('text'), node.get('class'), node.get('content-desc'), node.get('resource-id')):
        left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
        subprocess.run(['adb', 'shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2)], check=True)
        break
else:
    sys.exit('Missing control: ' + target)
PY
}

check_screen previous 'Bilibili Radio'
tap previous '歌单'
check_screen oldlists '＋ 导入'
tap oldlists '＋ 导入'
check_screen oldinput '读取并预览'
tap oldinput 'android.widget.EditText'
adb shell input text Artist%s-%sOriginal
if adb shell dumpsys input_method | grep -F 'mInputShown=true' > /dev/null; then
  adb shell input keyevent KEYCODE_BACK
fi
check_screen oldfilled 'Original'
tap oldfilled '读取并预览'
check_screen oldpreview '确认创建本地歌单'
tap oldpreview '确认创建本地歌单'
check_screen olddetail '已匹配 0 / 1'
adb shell am force-stop "$package"
adb install -r "$RUNNER_TEMP/current-debug.apk"
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
adb shell am start -W -n "$package/.MainActivity"
check_screen home 'Bilibili Radio'
tap home '设置'
check_screen settings '检查更新'
grep -Fq '播放控制' "$out/settings.xml"
tap settings '完成'
check_screen launcher 'Bilibili Radio'
tap launcher 'UP 主'
check_screen creators '常用 UP 主'
tap creators '歌单'
check_screen upgraded '已匹配 0 / 1'
adb shell input keyevent KEYCODE_BACK
check_screen back 'Bilibili Radio'
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT BV1Q541167Qg -n "$package/.MainActivity"
check_screen shared 'BV1Q541167Qg'

adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://music.163.com/playlist?id=90123' -n "$package/.MainActivity"
check_screen cloud '导入歌单'
grep -Fq 'playlist?id=90123' "$out/cloud.xml"
adb shell am force-stop "$package"
adb shell am start -W -n "$package/.MainActivity"
check_screen restart 'Bilibili Radio'
tap restart '歌单'
check_screen lists '＋ 导入'
tap lists '＋ 导入'
check_screen input '读取并预览'
tap input 'android.widget.EditText'
adb shell input text Artist%s-%sMorning
adb shell input keyevent KEYCODE_ENTER
adb shell input text Singer%s-%sEvening
if adb shell dumpsys input_method | grep -F 'mInputShown=true' > /dev/null; then
  adb shell input keyevent KEYCODE_BACK
fi
check_screen filled 'Evening'
tap filled '读取并预览'
check_screen preview '确认创建本地歌单'
grep -Fq 'Morning' "$out/preview.xml"
grep -Fq 'Evening' "$out/preview.xml"
grep -Eq 'class="android.widget.CheckBox"[^>]*checked="true"' "$out/preview.xml"
tap preview 'android.widget.CheckBox'
tap preview '确认创建本地歌单'
check_screen detail '已匹配 0 / 2'
grep -Fq '全部匹配' "$out/detail.xml"
adb shell am force-stop "$package"
adb shell am start -W -n "$package/.MainActivity"
check_screen reopened 'Bilibili Radio'
tap reopened '歌单'
check_screen saved '已匹配 0 / 2'
grep -Fq '已匹配 0 / 1' "$out/saved.xml"
adb shell pidof "$package"
adb shell am force-stop "$package"
adb install -r "$RUNNER_TEMP/checks.apk"
timeout 90 adb shell am instrument -w "$package.test/$package.RadioDeviceChecks" | tee "$out/device-checks.txt"
grep -Fq 'RADIO_DEVICE_CHECKS_OK' "$out/device-checks.txt"
