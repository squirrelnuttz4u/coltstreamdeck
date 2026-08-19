@echo off
rem ---------------------------------------------------------------------------
rem Colt Deck host launcher (used by the "Colt Deck Host" Startup shortcut).
rem
rem Why this wrapper exists: powershell.exe is not on PATH on this machine, so
rem the daemon's Windows key-injection backend fails with
rem "spawn powershell.exe ENOENT". The daemon supports an absolute-path
rem override, and setting it here means the daemon does not depend on a User
rem environment variable having propagated to the login session.
rem ---------------------------------------------------------------------------

setlocal

set "COLTDECK_POWERSHELL=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"

set "NODE_EXE=C:\Program Files\nodejs\node.exe"
if not exist "%NODE_EXE%" set "NODE_EXE=node"

set "LOG_DIR=%LOCALAPPDATA%\coltdeck"
if not exist "%LOG_DIR%" mkdir "%LOG_DIR%"

rem Keep one previous run's log so a crash is still diagnosable after a restart.
if exist "%LOG_DIR%\daemon.log" move /y "%LOG_DIR%\daemon.log" "%LOG_DIR%\daemon.prev.log" >nul 2>&1

cd /d "%~dp0"
"%NODE_EXE%" "%~dp0dist\index.js" %* >> "%LOG_DIR%\daemon.log" 2>&1
