<#
Quita Knight OS de Windows: su Linux (WSL), el arranque automático y los accesos. No toca WSL ni otras distribuciones.
Uso: doble clic en «Desinstalar de Windows.cmd», o Configuración > Aplicaciones > Knight OS.
#>
param([string]$Distro = 'KnightOS')
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$env:WSL_UTF8 = '1'
$es = (Get-Culture).TwoLetterISOLanguageName -in 'es','ca','gl','eu'
function M($a, $b) { if ($es) { $a } else { $b } }
# Un aviso de un programa no es un fallo: ver instalar-windows.ps1
function Nativo([scriptblock]$b) {
  $antes = $ErrorActionPreference; $ErrorActionPreference = 'Continue'; $global:LASTEXITCODE = 0
  try { & $b 2>&1 | ForEach-Object { "$_" -replace "`0", '' } } catch { $global:LASTEXITCODE = 9009; "$_" } finally { $ErrorActionPreference = $antes }
}

$existe = @(Nativo { wsl.exe -l -q } | Where-Object { $_.Trim() -eq $Distro }).Count -gt 0
Write-Host (M "`n== Quitar Knight OS" "`n== Remove Knight OS")
if ($existe) {
  Write-Host (M "  Se borra el Linux «$Distro» entero: programas, modelos, recuerdos de PREX, claves y mapas. No hay vuelta atrás." "  The whole `"$Distro`" Linux is deleted: programs, models, PREX memories, keys and maps. There is no way back.") -ForegroundColor Yellow
  $r = Read-Host (M '  ¿Guardo antes una copia de recuerdos, ajustes y claves en Documentos? [S/n]' '  Save a copy of memories, settings and keys in Documents first? [Y/n]')
  if ($r -notmatch '^[nN]') {
    $copia = Join-Path ([Environment]::GetFolderPath('MyDocuments')) "KnightOS-copia-$(Get-Date -Format yyyyMMdd-HHmm).tgz"
    # PREX se para para que la base de datos se copie entera
    $env:KNIGHTOS_COPIA = $copia; $env:WSLENV = 'KNIGHTOS_COPIA/p'
    Nativo { wsl.exe -d $Distro -- bash /opt/knightos/instalador/scripts/linux/copia-de-datos.sh } | ForEach-Object { Write-Host "  $_" }
    if ($LASTEXITCODE -eq 3) { Write-Host (M '  No había nada tuyo que guardar.' '  There was nothing of yours to save.') }
    elseif ($LASTEXITCODE -ne 0 -or -not (Test-Path $copia)) { throw (M 'La copia ha fallado: no borro nada.' 'The copy failed: nothing is deleted.') }
    else { Write-Host (M "  Copia en $copia. Lleva tus claves: no la compartas." "  Copy in $copia. It holds your keys: do not share it.") }
  }
}
$r = Read-Host (M "  Escribe $Distro para quitarlo" "  Type $Distro to remove it")
if ($r -cne $Distro) { Write-Host (M '  No he quitado nada.' '  Nothing was removed.'); exit 1 }

$tarea = Get-ScheduledTask -TaskName "KnightOS-$Distro" -ErrorAction SilentlyContinue
if ($tarea) { try { $tarea | Stop-ScheduledTask; $tarea | Unregister-ScheduledTask -Confirm:$false } catch { Write-Host "  ! $_" -ForegroundColor Yellow } }
if ($existe) {
  Nativo { wsl.exe --terminate $Distro } | Out-Null
  Nativo { wsl.exe --unregister $Distro } | ForEach-Object { Write-Host "  $_" }
  if ($LASTEXITCODE -ne 0) { throw 'wsl --unregister' }
}
# Accesos, uno a uno y por su nombre; las carpetas, solo si han quedado vacías
$menu = Join-Path ([Environment]::GetFolderPath('Programs')) 'Knight OS'
$accesos = @((Join-Path ([Environment]::GetFolderPath('Startup')) 'Knight OS.lnk'), (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Knight OS.lnk'))
if (Test-Path $menu) { $accesos += @(Get-ChildItem $menu -Filter *.lnk | ForEach-Object { $_.FullName }) }
foreach ($a in $accesos) { if (Test-Path $a) { [IO.File]::Delete($a) } }
if ((Test-Path $menu) -and -not (Get-ChildItem $menu -Force)) { [IO.Directory]::Delete($menu) }
Remove-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name 'KnightOS' -ErrorAction SilentlyContinue
$apps = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\KnightOS'
if (Test-Path $apps) { Remove-Item $apps }
$adb = Join-Path $env:LOCALAPPDATA 'KnightOS\platform-tools\adb.exe'
if (Test-Path $adb) { Nativo { & $adb kill-server } | Out-Null }
Write-Host (M "`nKnight OS ya no está en este equipo. WSL se queda, por si lo usas para otra cosa." "`nKnight OS is no longer on this computer. WSL stays, in case you use it for something else.")
Write-Host (M "Puedes borrar a mano la carpeta $env:LOCALAPPDATA\KnightOS: son unos 20 MB." "You can delete the folder $env:LOCALAPPDATA\KnightOS by hand: it is about 20 MB.")
