@echo off
REM Builds (first run, or after deleting the "out" folder) and starts the game client with plain javac - no Gradle needed.
setlocal enabledelayedexpansion
cd /d "%~dp0"
set LIB=
for %%f in (lib\*.jar) do set LIB=!LIB!%%f;

if not exist out\client\rt4\client.class (
    echo Building client...
    if exist out rmdir /s /q out
    mkdir out\ann out\sign out\client
    call :list deob-annotations out\ann.txt
    call :list signlink\src\main\java out\sign.txt
    call :list client\src\main\java out\client.txt
    javac -nowarn -encoding UTF-8 --release 8 -d out\ann @out\ann.txt || exit /b 1
    javac -nowarn -encoding UTF-8 --release 8 -cp "out\ann;!LIB!" -d out\sign @out\sign.txt || exit /b 1
    javac -nowarn -encoding UTF-8 --release 8 -cp "out\ann;out\sign;!LIB!" -d out\client @out\client.txt || exit /b 1
    xcopy /E /I /Y client\src\main\resources out\client >nul
)
REM config.json (server address) is read from client\ working dir
cd client
java -cp "..\out\ann;..\out\sign;..\out\client;!LIB:lib\=..\lib\!" rt4.client 1 live english game0
goto :eof

:list
REM write every .java file under %1 into %2 as quoted forward-slash paths (safe for folders with spaces)
if exist "%~2" del "%~2"
for /r "%~1" %%f in (*.java) do (
    set "p=%%f"
    set "p=!p:\=/!"
    echo "!p!">>"%~2"
)
goto :eof
