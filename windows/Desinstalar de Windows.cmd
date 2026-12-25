@echo off
rem Knight OS: quitarlo de Windows (abre desinstalar-windows.ps1)
set "P=%~dp0desinstalar-windows.ps1"
if not exist "%P%" set "P=%~dp0windows\desinstalar-windows.ps1"
powershell -NoProfile -ExecutionPolicy Bypass -File "%P%"
pause
