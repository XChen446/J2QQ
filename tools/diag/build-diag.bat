@echo off
setlocal
cd /d "%~dp0"

rem Builds two Hello jars to test the Symbian MIDlet-1 parsing quirk:
rem   Hello.jar     -> "MIDlet-1: Hello,,HelloMIDlet"      (no spaces around commas)
rem   HelloIcon.jar -> "MIDlet-1: Hello, /icon.png, HelloMIDlet" (real icon, spaced)
rem Both class v47, unverified (J9 verifies on device), CRLF manifests.

set JAVAC=javac
if not "%JAVA8_HOME%"=="" set JAVAC=%JAVA8_HOME%\bin\javac.exe
if "%JAVAC%"=="javac" if not "%JAVA_HOME%"=="" if exist "%JAVA_HOME%\bin\javac.exe" set JAVAC=%JAVA_HOME%\bin\javac.exe
if "%JAVAC%"=="javac" if exist "..\jdk8\bin\javac.exe" set JAVAC=..\jdk8\bin\javac.exe

if exist classes rmdir /s /q classes
if exist dist rmdir /s /q dist
mkdir classes dist

"%JAVAC%" -encoding UTF-8 -source 1.3 -target 1.3 -Xlint:-options -cp ..\stubs -d classes HelloMIDlet.java
if errorlevel 1 exit /b 1

rem ---- generate a 16x16 icon.png with PowerShell ----
if not exist icon.png powershell -NoProfile -Command "Add-Type -AssemblyName System.Drawing; $b=New-Object System.Drawing.Bitmap 16,16; $g=[System.Drawing.Graphics]::FromImage($b); $g.Clear([System.Drawing.Color]::FromArgb(64,180,240)); $b.Save('icon.png',[System.Drawing.Imaging.ImageFormat]::Png)"

rem ---- variant A: no spaces around commas ----
(
echo MIDlet-1: Hello,,HelloMIDlet
echo MIDlet-Name: Hello
echo MIDlet-Vendor: diag
echo MIDlet-Version: 1.0.0
echo MicroEdition-Configuration: CLDC-1.1
echo MicroEdition-Profile: MIDP-2.0
) > dist\MANIFEST-A.MF
copy icon.png dist\ >nul
jar cfm dist\Hello.jar dist\MANIFEST-A.MF -C classes .
if errorlevel 1 exit /b 1

rem ---- variant B: real icon, spaced like before ----
(
echo MIDlet-1: Hello, /icon.png, HelloMIDlet
echo MIDlet-Name: Hello
echo MIDlet-Vendor: diag
echo MIDlet-Version: 1.0.0
echo MicroEdition-Configuration: CLDC-1.1
echo MicroEdition-Profile: MIDP-2.0
) > dist\MANIFEST-B.MF
jar cfm dist\HelloIcon.jar dist\MANIFEST-B.MF -C classes . icon.png
if errorlevel 1 exit /b 1

echo.
echo Built two variants:
echo   dist\Hello.jar      - MIDlet-1: Hello,,HelloMIDlet
echo   dist\HelloIcon.jar  - MIDlet-1: Hello, /icon.png, HelloMIDlet
echo.
echo Jar contents of Hello.jar:
jar tf dist\Hello.jar
