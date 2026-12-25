@echo off
rem Knight OS: doble clic para instalar en Windows 10/11 (abre instalar-windows.ps1 de esta carpeta o de windows\)
set "P=%~dp0instalar-windows.ps1"
if not exist "%P%" set "P=%~dp0windows\instalar-windows.ps1"
if not exist "%P%" (
  echo Extrae primero el ZIP entero: clic derecho, "Extraer todo", y abre este fichero desde la carpeta nueva.
  echo Extract the whole ZIP first: right-click, "Extract All", and open this file from the new folder.
  pause
  exit /b 1
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%P%"
pause
