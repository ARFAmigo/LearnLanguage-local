#!/bin/bash
# 一鍵建置並安裝 LearnLanguage Android App（Mac）。在 Finder 裡雙擊即可。
# 需要：JDK 17、Android SDK（裝 Android Studio 就有）。手機用 USB 接上並開啟 USB 偵錯時會順便安裝。
set -u
cd "$(dirname "$0")/android" || exit 1

pause() { echo; read -r -p "按 Enter 關閉視窗…" _; }
fail() { echo; echo "✗ $1"; pause; exit 1; }

echo "== LearnLanguage：建置並安裝 Android App =="

# 1. JDK 17 (Gradle 8.11 runs on Java 17-23; Android Studio's own JDK can be newer)
java_ok() {
  [ -n "$1" ] && [ -x "$1/bin/java" ] || return 1
  local v; v="$("$1/bin/java" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}' | cut -d. -f1)"
  [ -n "$v" ] && [ "$v" -ge 17 ] && [ "$v" -le 23 ]
}
if ! java_ok "${JAVA_HOME:-}"; then
  unset JAVA_HOME
  for c in "$(/usr/libexec/java_home -v 17 2>/dev/null)" \
           /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
           /usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
           "/Applications/Android Studio.app/Contents/jbr/Contents/Home"; do
    if java_ok "$c"; then export JAVA_HOME="$c"; break; fi
  done
fi
java_ok "${JAVA_HOME:-}" || fail "找不到 Java 17～23（太新的版本 Gradle 不支援）。請執行：brew install openjdk@17"
echo "✓ Java：$JAVA_HOME"

# 2. Android SDK（android/local.properties 的 sdk.dir；沒有就自動找並寫入）
SDK=""
[ -f local.properties ] && SDK="$(sed -n 's/^sdk\.dir=//p' local.properties | head -1)"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  for c in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk"; do
    if [ -n "$c" ] && [ -d "$c/platform-tools" ]; then SDK="$c"; break; fi
  done
  [ -n "$SDK" ] || fail "找不到 Android SDK。請安裝 Android Studio 並開啟一次（會下載 SDK）。"
  echo "sdk.dir=$SDK" > local.properties
  echo "✓ 已寫入 android/local.properties"
fi
echo "✓ Android SDK：$SDK"
ADB="$SDK/platform-tools/adb"

# 3. 連線設定：Mac 上有 server/.env 時，App 會內建伺服器網址和 Token；沒有時沿用手機上已存的設定
[ -f ../server/.env ] && echo "✓ 讀得到 server/.env：App 會內建連線設定" \
                     || echo "! 沒有 server/.env：更新安裝會沿用手機上原本的連線設定；全新安裝要在 App 設定裡輸入"

# 4. 建置
echo; echo "== 建置中（第一次會下載 Gradle，需要幾分鐘）=="
./gradlew assembleDebug || fail "建置失敗，請看上面的錯誤訊息。"
APK="$PWD/app/build/outputs/apk/debug/app-debug.apk"
echo "✓ 建置完成：$APK"

# 5. 安裝（有手機才裝）
if [ ! -x "$ADB" ]; then echo "! 找不到 adb，略過安裝。APK 在上面的位置。"; pause; exit 0; fi
DEVICES="$("$ADB" devices | awk 'NR>1 && $2=="device"' | wc -l | tr -d ' ')"
if [ "$DEVICES" = "0" ]; then
  echo "! 沒有偵測到手機（要用 USB 接上並允許 USB 偵錯）。只建置、沒有安裝。"
  pause; exit 0
fi
echo; echo "== 安裝到手機 =="
OUT="$("$ADB" install -r "$APK" 2>&1)"; echo "$OUT"
if echo "$OUT" | grep -q "Success"; then
  "$ADB" shell monkey -p dev.learnlang.app -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  echo "✓ 已安裝並開啟 App"
elif echo "$OUT" | grep -q "UPDATE_INCOMPATIBLE\|signatures do not match"; then
  echo
  echo "✗ 手機上的 App 是用另一台電腦的簽章裝的，不能直接覆蓋。"
  echo "  做法一（建議）：把原本那台電腦的 ~/.android/debug.keystore 複製到這台的同一個位置，再執行一次。"
  echo "  做法二：先在手機上解除安裝 App 再執行。注意：還沒同步到 Mac 的紀錄會不見。"
else
  echo "✗ 安裝失敗，請看上面的訊息。"
fi
pause
