@echo off
rem ---------------------------------------------------------------------------
rem  J2QQ build: stubs -> compile -> jar -> class fix -> verify -> jad
rem
rem  No WTK on this machine, so: javac -source 8 -target 8 against a local MIDP
rem  stub library compiled first into bin\stubs (the stubs ship as sources only).
rem
rem  Two post-processing steps are mandatory, not cosmetic (see tools/ClassFixer.java):
rem    1) javac 25 always emits the MethodParameters attribute on the synthetic
rem       constructors of anonymous inner classes. KEmulator's ASM-based class
rem       loader does not implement visitParameter and dies with a bare
rem       RuntimeException, which surfaces as NoClassDefFoundError much later.
rem    2) Class-file major version must be <= 48: KEmulator's CustomClassAdapter
rem       rejects anything >= 49 (Opcodes.V1_5). 48 is also what real handsets
rem       expect. J2ME Loader accepts it too, so this is the safe artifact.
rem ---------------------------------------------------------------------------
setlocal
cd /d "%~dp0"

if not exist bin mkdir bin

echo [1/7] MIDP stubs into bin\stubs
if exist bin\stubs rmdir /s /q bin\stubs
mkdir bin\stubs
dir /s /b tools\stubs\*.java > bin\stub-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d bin\stubs @bin\stub-sources.txt
if errorlevel 1 goto stubfail

echo [2/7] compile client (CLDC 1.1 subset)
if exist bin\gen rmdir /s /q bin\gen
powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-version.ps1 -OutDir bin
if errorlevel 1 goto versionfail
if exist bin\classes rmdir /s /q bin\classes
mkdir bin\classes
dir /s /b src\*.java > bin\sources.txt
echo bin\gen\com\qq\client\BuildInfo.java>>bin\sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src -implicit:none -cp bin\stubs -d bin\classes @bin\sources.txt
if errorlevel 1 goto compilefail

echo [3/7] resources
copy /y res\icon.png bin\classes\icon.png >nul
if not exist "bin\classes\META-INF" mkdir "bin\classes\META-INF"
copy /y LICENSE "bin\classes\META-INF\LICENSE" >nul
copy /y LICENSE-LGPL-3.0 "bin\classes\META-INF\LICENSE-LGPL-3.0" >nul
copy /y THIRD_PARTY_NOTICES.md "bin\classes\META-INF\THIRD_PARTY_NOTICES.md" >nul
copy /y README.md "bin\classes\META-INF\README.md" >nul
copy /y "src\com\qq\client\tls\LICENSE" "bin\classes\META-INF\LICENSE-TLS" >nul
copy /y "src\com\qq\client\net\LICENSE" "bin\classes\META-INF\LICENSE-NET" >nul

echo [4/7] build the class fixer and checker
if exist tools\build rmdir /s /q tools\build
mkdir tools\build
javac -encoding UTF-8 -d tools\build tools\ClassFixer.java tools\ClassCheck.java
if errorlevel 1 goto fixerfail

echo [5/7] jar + class fix
rem bin\MANIFEST.MF was written by make-version.ps1 with MIDlet-Version injected
jar cfm bin\J2QQ-raw.jar bin\MANIFEST.MF -C bin\classes .
if errorlevel 1 goto jarfail
java -cp tools\build ClassFixer bin\J2QQ-raw.jar bin\J2QQ.jar 48
if errorlevel 1 goto fixerfail
del /q bin\J2QQ-raw.jar

echo [6/7] verify
set FORBIDDEN=0
jar tf bin\J2QQ.jar | findstr /i /c:"javax/microedition" > bin\forbidden.txt
for %%A in (bin\forbidden.txt) do set FORBIDDEN=%%~zA
if not "%FORBIDDEN%"=="0" goto badjar
del /q bin\forbidden.txt
echo       OK: no javax/microedition
java -cp tools\build ClassCheck bin\J2QQ.jar
if errorlevel 1 goto badclasses

echo [7/7] jad
powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-jad.ps1 -Jar bin\J2QQ.jar -Jad bin\J2QQ.jad
if errorlevel 1 goto jadfail
rem the injected version must be the one that actually landed in jar and jad
powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-version.ps1 -OutDir bin -Verify
if errorlevel 1 goto versionfail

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

:fixerfail
echo [BUILD FAILED] tools class fixer/checker failed
exit /b 1

:jarfail
echo [BUILD FAILED] jar packaging failed
exit /b 1

:badjar
echo [BUILD FAILED] MIDP stub classes leaked into the jar
type bin\forbidden.txt
exit /b 1

:badclasses
echo [BUILD FAILED] class files are not device-compatible
exit /b 1

:jadfail
echo [BUILD FAILED] jad generation failed
exit /b 1

:versionfail
echo [BUILD FAILED] version injection failed (VERSION / manifest / jad)
exit /b 1
