@echo off
setlocal
set "PRISM=%LOCALAPPDATA%\Programs\PrismLauncher\prismlauncher.exe"
if not exist "%PRISM%" goto fail
if not exist "%APPDATA%\PrismLauncher\instances\OneClient-Desktop-FPS\instance.cfg" goto fail
start "" "%PRISM%" --launch OneClient-Desktop-FPS
exit /b %errorlevel%
:fail
echo Could not find Prism Launcher or the OneClient-Desktop-FPS link.
pause
exit /b 1

