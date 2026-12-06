@echo off
rem For faster workspace search, put ripgrep (rg) on PATH or use File → Configure ripgrep Path…
chcp 65001 > nul
setlocal
cd /d "%~dp0"

set "JAR=target\jcode-0.1.0-SNAPSHOT.jar"

where java >nul 2>&1
if errorlevel 1 (
  echo Java not found. Add JDK 21 to PATH.
  exit /b 1
)

if exist "%JAR%" (
  del "%JAR%" >nul 2>&1
  if exist "%JAR%" (
    echo Cannot remove "%JAR%" - close the running jcode window and try again.
    exit /b 1
  )
  echo Removed old JAR: "%JAR%"
)

where mvn >nul 2>&1
if errorlevel 1 (
  echo Add Maven to PATH.
  exit /b 1
)
echo Building…
call mvn -q -DskipTests clean package
if errorlevel 1 (
  echo Build failed. If clean could not delete target\, close jcode and retry.
  exit /b 1
)

java -jar "%JAR%" %*
exit /b %ERRORLEVEL%
