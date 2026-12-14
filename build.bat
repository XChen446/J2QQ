@echo off
rem ---------------------------------------------------------------------------
rem  J2QQ build: stubs -> compile -> jar -> verify -> jad
rem
rem  No WTK on this machine, so: javac -source 8 -target 8 against a local MIDP
rem  stub library. -target 8 is not optional (class files must be v52, J2ME
rem  Loader's dexer rejects newer).
rem
rem  The stubs are SOURCES only, so they are compiled first into bin\stubs and
rem  used as a plain classpath. That keeps them out of bin\classes -- if they
rem  leak into the jar the device throws
rem  'MIDlet cannot be cast to javax.microedition.midlet.MIDlet'. Step 5 checks.
rem ---------------------------------------------------------------------------
setlocal
cd /d "%~dp0"

if not exist bin mkdir bin

echo [1/6] MIDP stubs into bin\stubs
if exist bin\stubs rmdir /s /q bin\stubs
mkdir bin\stubs
dir /s /b tools\stubs\*.java > bin\stub-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d bin\stubs @bin\stub-sources.txt
if errorlevel 1 goto stubfail

echo [2/6] compile client (CLDC 1.1 subset)
if exist bin\classes rmdir /s /q bin\classes
mkdir bin\classes
dir /s /b src\*.java > bin\sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src -implicit:none -cp bin\stubs -d bin\classes @bin\sources.txt
if errorlevel 1 goto compilefail

echo [3/6] resources
copy /y res\icon.png bin\classes\icon.png >nul

echo [4/6] jar
copy /y META-INF\MANIFEST.MF bin\MANIFEST.MF >nul
jar cfm bin\J2QQ.jar bin\MANIFEST.MF -C bin\classes .
if errorlevel 1 goto jarfail

echo [5/6] verify: no javax/microedition inside the jar
set FORBIDDEN=0
jar tf bin\J2QQ.jar | findstr /i /c:"javax/microedition" > bin\forbidden.txt
for %%A in (bin\forbidden.txt) do set FORBIDDEN=%%~zA
if not "%FORBIDDEN%"=="0" goto badjar
del /q bin\forbidden.txt
echo       OK: no javax/microedition

echo [6/6] jad
powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-jad.ps1 -Jar bin\J2QQ.jar -Jad bin\J2QQ.jad
if errorlevel 1 goto jadfail

echo.
echo ==========================================
echo  OK -^> bin\J2QQ.jar  bin\J2QQ.jad
echo ==========================================
exit /b 0

:stubfail
echo [BUILD FAILED] could not compile the MIDP stubs
exit /b 1

:compilefail
echo.
echo [BUILD FAILED] compile errors above
exit /b 1

:jarfail
echo [BUILD FAILED] jar packaging failed
exit /b 1

:badjar
echo [BUILD FAILED] MIDP stub classes leaked into the jar
type bin\forbidden.txt
exit /b 1

:jadfail
echo [BUILD FAILED] jad generation failed
exit /b 1
