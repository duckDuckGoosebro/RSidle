@echo off
rem Idle Scape TEST SERVER: boosted XP (see TestServer\worldprops\default.conf), its own data. Your normal game is untouched.
rem Log in as  rune  /  rune  to see the Dragon-Slayer-test bots.
setlocal
cd /d "%~dp0"

powershell -NoProfile -Command "if (Get-NetTCPConnection -LocalPort 43594 -State Listen -ErrorAction SilentlyContinue) { exit 1 } else { exit 0 }"
if errorlevel 1 (
    echo A game server is already running on this PC. Close the game first ^(or run "Stop Servers.bat"^), then start this again.
    pause & exit /b 1
)

set "JW=%~dp0jre\bin\javaw.exe"
if not exist "%JW%" set "JW=javaw"

start "" /D "%~dp0TestServer" "%JW%" -XX:MaxRAMPercentage=60 -Xms256m -jar server.jar
echo Starting the test server, the game opens in a few seconds ...
timeout /t 25 /nobreak >nul
start "" /D "%~dp0Client\client" "%JW%" -cp "..\client.jar;..\lib\*" idlescape.Launcher
exit /b 0
