@echo off
rem One-click build and install of the LearnLanguage Android app (Windows). Double-click to run.
rem Needs JDK 17 and the Android SDK (both come with Android Studio).
chcp 65001 >nul
setlocal EnableDelayedExpansion
cd /d "%~dp0android" || goto :fail_dir

echo == LearnLanguage：建置並安裝 Android App ==

rem ---- 1. JDK 17 (Gradle 8.11 runs on Java 17-23; Android Studio's own JDK can be newer) ----
if defined JAVA_HOME (
  call :check_java "%JAVA_HOME%"
  if defined JOK goto :java_ok
)
set "JAVA_HOME="
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-17*" "%ProgramFiles%\Microsoft\jdk-17*" "%ProgramFiles%\Java\jdk-17*" "%ProgramFiles%\Zulu\zulu-17*" "%ProgramFiles%\Android\Android Studio\jbr") do (
  if not defined JAVA_HOME if exist "%%~D\bin\java.exe" (
    call :check_java "%%~D"
    if defined JOK set "JAVA_HOME=%%~D"
  )
)
if not defined JAVA_HOME (
  echo.
  echo X 找不到 Java 17～23（太新的版本 Gradle 不支援）。請從 https://adoptium.net 安裝 Temurin 17。
  goto :end
)
:java_ok
echo √ Java：%JAVA_HOME%

rem ---- 2. Android SDK: sdk.dir in android\local.properties, found and written when missing ----
set "SDK="
if exist local.properties for /f "usebackq tokens=1,* delims==" %%A in ("local.properties") do if "%%A"=="sdk.dir" set "SDK=%%B"
if defined SDK set "SDK=!SDK:\:=:!"
if defined SDK set "SDK=!SDK:\\=\!"
if defined SDK set "SDK=!SDK:/=\!"
if defined SDK if exist "!SDK!\platform-tools" goto :sdk_ok
set "SDK="
for %%S in ("%ANDROID_HOME%" "%ANDROID_SDK_ROOT%" "%LOCALAPPDATA%\Android\Sdk") do (
  if not defined SDK if not "%%~S"=="" if exist "%%~S\platform-tools" set "SDK=%%~S"
)
if not defined SDK (
  echo.
  echo X 找不到 Android SDK。請安裝 Android Studio 並開啟一次（會下載 SDK）。
  goto :end
)
set "SDKFWD=!SDK:\=/!"
> local.properties echo sdk.dir=!SDKFWD!
echo √ 已寫入 android\local.properties
:sdk_ok
echo √ Android SDK：!SDK!
set "ADB=!SDK!\platform-tools\adb.exe"

rem ---- 3. connection settings ----
if exist "..\server\.env" (
  echo √ 讀得到 server\.env：App 會內建連線設定
) else (
  echo 提醒：沒有 server\.env：更新安裝會沿用手機上原本的連線設定；全新安裝要在 App 設定裡輸入
)

rem ---- 4. build ----
echo.
echo == 建置中（第一次會下載 Gradle，需要幾分鐘）==
call gradlew.bat assembleDebug
if errorlevel 1 (
  echo.
  echo X 建置失敗，請看上面的錯誤訊息。
  goto :end
)
set "APK=%CD%\app\build\outputs\apk\debug\app-debug.apk"
echo √ 建置完成：!APK!

rem ---- 5. install when a phone is connected ----
if not exist "!ADB!" (
  echo 提醒：找不到 adb，略過安裝。APK 在上面的位置。
  goto :end
)
set "DEVICES=0"
for /f "skip=1 tokens=2" %%A in ('""!ADB!" devices"') do if "%%A"=="device" set /a DEVICES+=1
if "!DEVICES!"=="0" (
  echo 提醒：沒有偵測到手機（要用 USB 接上並允許 USB 偵錯）。只建置、沒有安裝。
  goto :end
)
echo.
echo == 安裝到手機 ==
"!ADB!" install -r "!APK!" > "%TEMP%\learnlang-install.txt" 2>&1
type "%TEMP%\learnlang-install.txt"
findstr /c:"Success" "%TEMP%\learnlang-install.txt" >nul
if not errorlevel 1 (
  "!ADB!" shell monkey -p dev.learnlang.app -c android.intent.category.LAUNCHER 1 >nul 2>&1
  echo √ 已安裝並開啟 App
  goto :end
)
findstr /c:"UPDATE_INCOMPATIBLE" /c:"signatures do not match" "%TEMP%\learnlang-install.txt" >nul
if not errorlevel 1 (
  echo.
  echo X 手機上的 App 是用另一台電腦的簽章裝的，不能直接覆蓋。
  echo   做法一（建議）：把原本那台電腦的 .android\debug.keystore 複製到這台的 %USERPROFILE%\.android\，再執行一次。
  echo   做法二：先在手機上解除安裝 App 再執行。注意：還沒同步到 Mac 的紀錄會不見。
  goto :end
)
echo X 安裝失敗，請看上面的訊息。
goto :end

:fail_dir
echo X 找不到 android 資料夾，請把這個檔案留在 repo 根目錄。

:end
echo.
pause
endlocal
exit /b

rem ---- sets JOK when %1\bin\java.exe is Java 17-23 ----
:check_java
set "JOK="
set "JV="
set "JMAJOR="
rem write the version text to a file: piping inside for /f broke the redirect on Windows
"%~1\bin\java.exe" -version > "%TEMP%\learnlang-java.txt" 2>&1
for /f "usebackq tokens=3" %%V in ("%TEMP%\learnlang-java.txt") do if not defined JV set "JV=%%~V"
if not defined JV exit /b
for /f "delims=." %%M in ("!JV!") do set "JMAJOR=%%M"
if !JMAJOR! GEQ 17 if !JMAJOR! LEQ 23 set "JOK=1"
exit /b
