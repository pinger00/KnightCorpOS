@echo off
rem Knight OS: doble clic para instalar en Windows 10/11 (abre instalar-windows.ps1 de esta carpeta o de windows\)
set "P=%~dp0instalar-windows.ps1"
if not exist "%P%" set "P=%~dp0windows\instalar-windows.ps1"
powershell -NoProfile -ExecutionPolicy Bypass -File "%P%"
pause
