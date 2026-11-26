@echo off
rem Idle Scape launcher: one click, no extra windows (this console closes right away).
setlocal
cd /d "%~dp0"

set "JW=%~dp0jre\bin\javaw.exe"
if not exist "%JW%" set "JW=javaw"

if not exist "Client\client.jar" (
    if exist "Build.ps1" (
        echo First start: building the game. This takes a few minutes ...
        powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0Build.ps1"
        if errorlevel 1 ( echo Build failed. & pause & exit /b 1 )
    ) else (
        echo Client\client.jar is missing - the download looks incomplete.
        pause & exit /b 1
    )
)

start "" /D "%~dp0Client\client" "%JW%" -cp "..\client.jar;..\lib\*" idlescape.Launcher
exit /b 0
