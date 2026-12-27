@echo off
rem Nesia Kshera - one-click Device Owner activation over USB (fallback for the /activate page)
rem Downloads Google's official ADB (platform-tools) on first run, then activates.
setlocal EnableDelayedExpansion
title Nesia Kshera - Activate device management
set PKG=com.kosherride.filter
set ADMIN=%PKG%/.admin.AdminReceiver
set PT=%LOCALAPPDATA%\NesiaKshera\platform-tools
set ADB="%PT%\adb.exe"

echo.
echo  === Nesia Kshera: activate device management ===
echo.
if not exist %ADB% (
  echo  Downloading Google ADB tools ^(one time^)...
  powershell -NoProfile -ExecutionPolicy Bypass -Command ^
    "$ErrorActionPreference='Stop'; $z=Join-Path $env:TEMP 'pt.zip'; Invoke-WebRequest 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $z; Expand-Archive $z (Join-Path $env:LOCALAPPDATA 'NesiaKshera') -Force; Remove-Item $z"
  if not exist %ADB% (
    echo  [X] Download failed. Check the internet connection and try again.
    goto :end
  )
)

rem Run adb from its own folder without quotes: a quoted path inside for /f with a pipe breaks in cmd
pushd "%PT%"
set ADB=.\adb.exe
%ADB% start-server >nul 2>&1
echo  Connect the phone with a USB cable, with "USB debugging" turned ON.
echo  On the phone: tap "Always allow" and "OK" when asked to allow USB debugging.
echo  Waiting for the phone...
%ADB% wait-for-device
for /f "tokens=*" %%m in ('%ADB% shell getprop ro.product.model') do set MODEL=%%m
echo  Connected: %MODEL%
echo.

%ADB% shell pm path %PKG% | find "package:" >nul
if errorlevel 1 (
  echo  [X] The Nesia Kshera app is not installed on the phone. Install it first.
  goto :end
)
echo  [OK] App installed

set ACC=
for /f %%c in ('%ADB% shell dumpsys account ^| find /c "Account {name="') do set ACC=%%c
if "%ACC%"=="" (
  echo  [X] Could not check the accounts on the phone. Reconnect the cable and try again.
  goto :end
)
if not "%ACC%"=="0" (
  echo  [X] The phone has %ACC% account^(s^). Remove ALL accounts:
  echo      Settings ^> Accounts ^> remove each one. You can add them back afterwards.
  goto :end
)
echo  [OK] No accounts

set USERS=
for /f %%c in ('%ADB% shell pm list users ^| find /c "UserInfo{"') do set USERS=%%c
if "%USERS%"=="" set USERS=1
if %USERS% GTR 1 (
  echo  [X] The phone has %USERS% users/profiles ^(Secure Folder, work profile, Dual Apps, guest^).
  echo      Remove them in Settings and try again.
  goto :end
)
echo  [OK] One user
echo.
echo  Activating...
%ADB% shell dpm set-device-owner %ADMIN%
%ADB% shell "dumpsys device_policy | grep -A4 'Device Owner' | grep %PKG%" >nul
if errorlevel 1 (
  echo.
  echo  [X] Activation did not complete. See the message above.
  echo      Xiaomi/Redmi: in Developer options also turn on "USB debugging ^(Security settings^)".
  goto :end
)
%ADB% shell appops set %PKG% SYSTEM_ALERT_WINDOW allow >nul 2>&1
%ADB% shell am start -n %PKG%/.MainActivity >nul 2>&1
echo.
echo  ===  SUCCESS: the phone is managed by Nesia Kshera  ===
echo  The app opened on the phone - set the admin code there. You can unplug the cable.

:end
echo.
%ADB% kill-server >nul 2>&1
pause
