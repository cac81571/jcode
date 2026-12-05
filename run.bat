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

if not exist "%JAR%" (
  where mvn >nul 2>&1
  if errorlevel 1 (
    echo %JAR% is missing.
    echo Run "mvn -DskipTests package" first, or add Maven to PATH.
    exit /b 1
  )
  echo Building…
  call mvn -q -DskipTests package
  if errorlevel 1 (
    echo Build failed.
    exit /b 1
  )
)

java -jar "%JAR%" %*
exit /b %ERRORLEVEL%
