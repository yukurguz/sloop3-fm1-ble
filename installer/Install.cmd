@echo off
setlocal DisableDelayedExpansion
pushd "%~dp0" || exit /b 1
if not exist "SLOOP-FM1-BT-Core-1C.exe" goto :incomplete
if not exist "_internal\data\projects.slot" goto :incomplete
if not exist "_internal\data\fw.area" goto :incomplete
if not exist "_internal\data\M-Flasher.exe" goto :incomplete
if "%~1"=="--self-test" goto :test
if not "%~1"=="" exit /b 2
".\SLOOP-FM1-BT-Core-1C.exe"
exit /b %errorlevel%
:test
if exist "self-test.log" exit /b 2
".\SLOOP-FM1-BT-Core-1C.exe" --self-test "self-test.log"
exit /b %errorlevel%
:incomplete
echo Please extract the entire ZIP first, including _internal.
pause
exit /b 1
