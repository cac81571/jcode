@echo off
rem ファイル横断検索を速くするには、この bat と同じフォルダ（または jar と同じフォルダ）に rg.exe を置いてください。
chcp 65001 > nul
setlocal
cd /d "%~dp0"

set "JAR=target\jcode-0.1.0-SNAPSHOT.jar"

where java >nul 2>&1
if errorlevel 1 (
  echo Java が見つかりません。JDK 21 を PATH に追加してください。
  exit /b 1
)

if exist "%JAR%" (
  del "%JAR%"
  echo 古い JAR を削除しました。 "%JAR%"
)

where mvn >nul 2>&1
if errorlevel 1 (
  echo Maven を PATH に追加してください。
  exit /b 1
)
echo ビルド中…
call mvn -q -DskipTests package
if errorlevel 1 (
  echo ビルドに失敗しました。
  exit /b 1
)

java -jar "%JAR%" %*
exit /b %ERRORLEVEL%
