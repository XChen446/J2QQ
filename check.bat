@echo off
rem ---------------------------------------------------------------------------
rem  J2QQ check: syntax + offline self tests
rem
rem  This is the discipline HANDOVER section 2.2 keeps stressing:
rem  -source 8 only guarantees SYNTAX, not that the API exists on CLDC
rem  (javac links against the JDK's rt, not CLDC). So every new class has to
rem  run its self test on a plain JDK. Covered here: Json / Base64 / WsFrame /
rem  Segment / EventParser / model -- all pure java.lang + java.util.
rem  VoiceSelfTest uses the simulated capture://audio player in tools/stubs.
rem ---------------------------------------------------------------------------
setlocal
cd /d "%~dp0"

if not exist bin mkdir bin

echo [1/5] MIDP stubs into bin\stubs
if exist bin\stubs rmdir /s /q bin\stubs
mkdir bin\stubs
dir /s /b tools\stubs\*.java > bin\stub-sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d bin\stubs @bin\stub-sources.txt
if errorlevel 1 goto syntaxfail

echo [2/5] syntax check (compile src against the stubs)
if exist bin\gen rmdir /s /q bin\gen
powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-version.ps1 -OutDir bin
if errorlevel 1 goto syntaxfail
if exist bin\stubcheck rmdir /s /q bin\stubcheck
mkdir bin\stubcheck
dir /s /b src\*.java > bin\sources.txt
echo bin\gen\com\qq\client\BuildInfo.java>>bin\sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src -implicit:none -cp bin\stubs -d bin\stubcheck @bin\sources.txt
if errorlevel 1 goto syntaxfail

echo [3/5] compile self tests
if exist bin\test rmdir /s /q bin\test
mkdir bin\test
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath test -implicit:none -cp "bin\stubcheck;bin\stubs" -d bin\test test\*.java
if errorlevel 1 goto testfail

echo [4/5] run self tests
set FAILED=0
for %%T in (JsonSelfTest WsFrameSelfTest OneBotSelfTest ApiSelfTest HttpApiSelfTest ConversationSelfTest VoiceSelfTest GifSupportSelfTest QzoneSelfTest UpdateSelfTest) do (
  echo.
  echo === %%T ===
  java -cp "bin\stubcheck;bin\test;bin\stubs" %%T
  if errorlevel 1 set FAILED=1
)
echo.
echo === ConnectionSelfTest (16 MiB heap) ===
java -Xmx16m -cp "bin\stubcheck;bin\test;bin\stubs" ConnectionSelfTest
if errorlevel 1 set FAILED=1
if "%FAILED%"=="1" goto testfail

echo [5/5] TLS handshake self test (needs throwaway RSA + EC keystores)
if not exist bin\tls-test.p12 keytool -genkeypair -alias test -keyalg RSA -keysize 2048 -validity 3650 -dname CN=localhost -keystore bin\tls-test.p12 -storetype PKCS12 -storepass changeit -keypass changeit -noprompt >nul 2>&1
if not exist bin\tls-test-ec.p12 keytool -genkeypair -alias test -keyalg EC -groupname secp256r1 -validity 3650 -dname CN=localhost -keystore bin\tls-test-ec.p12 -storetype PKCS12 -storepass changeit -keypass changeit -noprompt >nul 2>&1
set "OPENSSL="
for /f "delims=" %%O in ('where openssl 2^>nul') do if not defined OPENSSL set "OPENSSL=%%O"
if not defined OPENSSL if exist "D:\Program Files\Git\usr\bin\openssl.exe" set "OPENSSL=D:\Program Files\Git\usr\bin\openssl.exe"
if not defined OPENSSL if exist "C:\Program Files\Git\usr\bin\openssl.exe" set "OPENSSL=C:\Program Files\Git\usr\bin\openssl.exe"
java -cp "bin\stubcheck;bin\test;bin\stubs" TlsSelfTest bin\tls-test.p12 changeit bin\tls-test-ec.p12 "%OPENSSL%"
if errorlevel 1 goto testfail

echo.
echo ==========================================
echo  syntax OK, all self tests passed
echo ==========================================
exit /b 0

:syntaxfail
echo.
echo [SYNTAX CHECK FAILED]
exit /b 1

:testfail
echo.
echo [SELF TEST FAILED]
exit /b 1
