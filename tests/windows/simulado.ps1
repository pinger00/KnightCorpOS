# Un Windows de mentira para ejecutar enteros los .ps1 en Linux: discos, registro, wsl.exe, tareas y permisos.
# Lo lanza tests/test_windows.py si hay PowerShell (variable PWSH). No sustituye a probarlo en un Windows de verdad.
param([string]$Guion, [string]$Caso)
$C = $Caso | ConvertFrom-Json -AsHashtable; $global:SimC = $C; $T = $env:SIM; $global:LASTEXITCODE = 0
foreach ($l in 'C', 'D', 'G', 'HKCU') { New-Item -ItemType Directory -Force "$T/$l" | Out-Null; New-PSDrive -Name $l -PSProvider FileSystem -Root "$T/$l" -Scope Global | Out-Null }
$env:SystemDrive = 'C:'; $env:SystemRoot = 'C:\Windows'; $env:LOCALAPPDATA = 'C:\Local'; $env:USERPROFILE = 'C:\Users\Uno'; if ($C.lmstudio) { New-Item -ItemType Directory -Force 'C:\Users\Uno\.lmstudio' | Out-Null }; $env:USERNAME = 'Usuario Uno'; $env:PROCESSOR_ARCHITECTURE = 'AMD64'
function global:Anota($x) { Add-Content "$env:SIM/hecho.txt" $x }
function global:wsl.exe {
  $a = $args -join ' '; Anota "wsl $a"; $global:LASTEXITCODE = 0
  if ($a -eq '--version') { if ($global:SimC.wsl -eq 'viejo') { 'uso'; $global:LASTEXITCODE = -1 } else { 'Versión de WSL: 2.9' }; return }
  if ($a -eq '-l -q') { 'Debian'; if ($global:SimC.existe) { 'KnightOS' }; return }
  foreach ($f in @($global:SimC.fallan)) { if ($f -and $a -match $f) { $global:LASTEXITCODE = 1; Write-Error "Access denied: $f"; return } }
  if ($a -match 'enable-linger' -and $a -notmatch '-u root') { $global:LASTEXITCODE = 1; Write-Error 'Access denied'; return }
  if ($a -match 'modelos-a-windows.sh --cuanto') { '7'; return }
  if ($a -match 'copia-de-datos') { Set-Content $env:KNIGHTOS_COPIA 'x' }
  if ($a -match 'knightos-instalar --sin-navegador') { 'Instalador de Knight OS: http://127.0.0.1:4321/?t=abc' }
}
function global:nvidia-smi { if ($global:SimC.gpu) { $global:LASTEXITCODE = 0; 'NVIDIA GeForce RTX 3060, 12288 MiB' } else { $global:LASTEXITCODE = 9; Write-Error 'no driver' } }
function global:Get-CimInstance($Clase, $Filter) {
  switch ($Clase) {
    'Win32_LogicalDisk' { [pscustomobject]@{DeviceID='C:';FileSystem='NTFS';FreeSpace=30GB;VolumeName='Sistema'}; [pscustomobject]@{DeviceID='D:';FileSystem='NTFS';FreeSpace=211GB;VolumeName='soft'} }
    'Win32_ComputerSystem' { [pscustomobject]@{HypervisorPresent=[bool]$global:SimC.virtual} }
    'Win32_Processor' { [pscustomobject]@{VirtualizationFirmwareEnabled=[bool]$global:SimC.virtual} }
  }
}
$global:SimR = [Collections.Queue]::new(@($C.respuestas))
function global:Read-Host($p) { $x = if ($global:SimR.Count) { $global:SimR.Dequeue() } else { '' }; Write-Host "$p > $x"; $x }
function global:Start-Process { Anota "abre $($args -join ' ')"; if ($args -contains '-Verb') { if ($global:SimC.permiso -eq 'no') { throw 'cancelado' }; [pscustomobject]@{ExitCode=[int]$global:SimC.salida} } }
function global:Restart-Computer { Anota 'REINICIA' }
function global:New-ScheduledTaskAction { 1 }; function global:New-ScheduledTaskSettingsSet { 1 }; function global:New-ScheduledTaskTrigger { 1 }
function global:Register-ScheduledTask { if ($global:SimC.tarea -eq 'no') { throw 'Access is denied' }; Anota 'tarea' }; function global:Start-ScheduledTask { Anota 'tarea en marcha' }
function global:Get-ScheduledTask { }
function global:New-ItemProperty { Anota "registro $($args -join ' ')" }; function global:Remove-ItemProperty { }
function global:Expand-Archive { Anota "descomprime $($args -join ' ')" }
function global:New-Object { $o = [pscustomobject]@{}; $o | Add-Member ScriptMethod CreateShortcut { param($l) $q = [pscustomobject]@{TargetPath='';Arguments='';WindowStyle=0;Ruta=$l}; $q | Add-Member ScriptMethod Save { Anota "acceso $($this.Ruta) -> $($this.TargetPath) $($this.Arguments)" }; $q }; $o }
$s = (Get-Content $Guion -Raw).Replace('[System.Environment]::OSVersion.Version', "[version]'10.0.19045'")
$s = [regex]::Replace($s, "\[Environment\]::GetFolderPath\('(\w+)'\)", { param($m) "'C:\Carpetas\" + $m.Groups[1].Value + "'" }).Replace('$PSScriptRoot', "'G:\KnightOS-1.0\windows'")
foreach ($x in 'Startup', 'Desktop', 'Programs', 'MyDocuments') { New-Item -ItemType Directory -Force "C:\Carpetas\$x" | Out-Null }
New-Item -ItemType Directory -Force 'G:\KnightOS-1.0\windows', 'G:\KnightOS-1.0\repo' | Out-Null; foreach ($x in 'repo\InRelease', 'windows\debian-wsl.tar.gz', 'windows\desinstalar-windows.ps1', 'Instalar en Windows.cmd') { Set-Content "G:\KnightOS-1.0\$x" 'x' }
if ($C.internet) { Remove-Item -Recurse 'G:\KnightOS-1.0\repo', 'G:\KnightOS-1.0\windows\debian-wsl.tar.gz' }; $env:TEMP = 'C:\Local'; New-Item -ItemType Directory -Force 'C:\Local' | Out-Null
function global:Invoke-WebRequest { Anota "baja $($args -join ' ')"; if ($global:SimC.red -eq 'no') { throw 'sin red' }; Set-Content 'C:\Local\platform-tools-windows.zip' 'x' }
if ($C.zip -ne $false -and -not $C.internet) { Set-Content 'G:\KnightOS-1.0\windows\platform-tools-windows.zip' 'x' }
Set-Content "$T/guion.ps1" $s
$p = @{}; foreach ($k in @($C.parametros.Keys)) { $p[$k] = $C.parametros[$k] }
try { & "$T/guion.ps1" @p } catch { Write-Host "CORTADO: $_ $($_.InvocationInfo.ScriptLineNumber)"; exit 9 }
