<#
Knight OS en Windows 10/11: todo corre dentro de WSL2 (Linux oficial de Microsoft), con el mismo instalador
que en Linux. Desde el USB de Knight OS no hace falta internet. La GPU NVIDIA funciona dentro de WSL con el driver normal de Windows (no hace falta otro).

Uso (PowerShell, no hace falta abrirla como administrador: si algo lo necesita, Windows pide permiso):
  powershell -ExecutionPolicy Bypass -File instalar-windows.ps1 [-Idioma es|en] [-Distro KnightOS]
      [-Disco D] [-Kit "E:\knightos-kit-privado"] [-Papeles prex,llm,voz,compilar] [-RootfsTar debian.tar] [-Prueba]

Si está en la carpeta del USB (junto a «repo»), instala de ahí y abre el asistente en el navegador, como en Linux.

  -Idioma     idioma del instalador y de PREX (si no se da, se pregunta)
  -Distro     nombre de la distribución WSL que se crea (por defecto KnightOS); no toca las que ya tengas
  -Disco      letra del disco donde guardarlo todo (si no se da y hay varios, se pregunta)
  -Kit        carpeta del kit privado en Windows (disco externo); se ve dentro de WSL como /mnt/<letra>/...
  -Papeles    repartir en varios equipos (ver instalar-desde-cero.sh --help); sin esto, todo
  -RootfsTar  crear la distribución desde un .tar de Debian (sin la Microsoft Store)
  -AceptoLicenciasAndroid  aceptas las licencias del SDK de Android (necesario para compilar)
  -Prueba     llega hasta el final pero sin activar servicios ni arranque automático
#>
param(
  [ValidateSet('es','en','')][string]$Idioma = '',
  [string]$Distro = 'KnightOS',
  [string]$Disco = '',
  [string]$Kit = '',
  [string]$Papeles = '',
  [string]$RootfsTar = '',
  [string]$Repo = 'https://github.com/pinger00/KnightCorpOS.git',
  [string]$ReposDesde = '',
  [string]$Release = '',
  [switch]$AceptoLicenciasAndroid,
  [switch]$Prueba
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

if (-not $Idioma) {
  Write-Host "`nIdioma / Language:`n  1) Español`n  2) English"
  $r = Read-Host '[1]'
  $Idioma = if ($r -eq '2' -or $r -eq 'en') { 'en' } else { 'es' }
}
function M($es, $en) { if ($Idioma -eq 'es') { $es } else { $en } }      # esta ventana, en castellano o inglés; el asistente ya sale en su idioma
function Paso($es, $en) { Write-Host "`n== $(M $es $en)" -ForegroundColor White }
function Aviso($es, $en) { Write-Host "  ! $(M $es $en)" -ForegroundColor Yellow; $script:Avisos += (M $es $en) }
$Avisos = @()
$env:WSL_UTF8 = '1'      # si no, wsl.exe escribe con un hueco entre cada letra
if ($Host.Name -match 'ISE') { Aviso 'Estás en PowerShell ISE: aquí no se ve bien lo que pasa. Cierra esto y haz doble clic en «Instalar en Windows.cmd».' 'You are in PowerShell ISE, where the output does not show properly. Close this and double-click "Instalar en Windows.cmd".' }

# Un programa que escribe en su salida de errores NO es un fallo. Con «Stop» y «2>$null», PowerShell 5 corta el script
# entero (así se paró la primera instalación real, por un aviso de loginctl). Lo que se quiere callar o leer, por aquí.
function Nativo([scriptblock]$b) {
  $antes = $ErrorActionPreference; $ErrorActionPreference = 'Continue'; $global:LASTEXITCODE = 0
  try { & $b 2>&1 | ForEach-Object { "$_" -replace "`0", '' } } catch { $global:LASTEXITCODE = 9009; "$_" } finally { $ErrorActionPreference = $antes }
}

# ---------------------------------------------------------------- requisitos de Windows
Paso 'Comprobando Windows' 'Checking Windows'
$v = [System.Environment]::OSVersion.Version
if ($v.Major -lt 10 -or ($v.Major -eq 10 -and $v.Build -lt 19041)) {
  throw (M "Hace falta Windows 10 versión 2004 (compilación 19041) o posterior; este es $v" "Windows 10 version 2004 (build 19041) or later is required; this is $v")
}
if ([Environment]::Is64BitOperatingSystem -ne $true -or $env:PROCESSOR_ARCHITECTURE -ne 'AMD64') {
  throw (M 'Hace falta Windows de 64 bits en un procesador x86-64' 'A 64-bit Windows on an x86-64 processor is required')
}
Write-Host "  Windows $($v.Major).$($v.Build) x64"
$gpu = Nativo { nvidia-smi --query-gpu=name,memory.total --format=csv,noheader }
if ($LASTEXITCODE -eq 0 -and $gpu) { Write-Host "  GPU: $gpu" } else { Aviso 'Sin GPU NVIDIA: este equipo no podrá llevar el LLM ni la voz clonada (usa -Papeles)' 'No NVIDIA GPU: this machine cannot run the LLM or the cloned voice (use -Papeles)' }

# ---------------------------------------------------------------- WSL2
Paso 'WSL2' 'WSL2'
function ReiniciarYSeguir {
  # Al volver a entrar en Windows, esto se abre solo y sigue
  $cmd = Join-Path (Split-Path $PSScriptRoot -Parent) 'Instalar en Windows.cmd'
  if (Test-Path $cmd) { New-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce' -Name 'KnightOS' -Value "cmd.exe /c start `"`" `"$cmd`"" -Force -ErrorAction SilentlyContinue | Out-Null }
  Write-Host (M "`n  Hay que reiniciar Windows. Al volver a entrar, la instalación se abre sola y sigue; si no, haz doble clic otra vez en «Instalar en Windows.cmd»." `
                "`n  Windows needs to restart. When you sign in again the installation opens by itself and goes on; if not, double-click `"Instalar en Windows.cmd`" again.") -ForegroundColor Yellow
  $r = Read-Host (M '  ¿Reinicio ahora? Guarda antes lo que tengas abierto [s/N]' '  Restart now? Save your open work first [y/N]')
  if ($r -match '^[sSyY]') { Restart-Computer }
  exit 0
}

# «wsl --version» solo lo entiende el WSL actual. El que viene de serie en muchos Windows 10 es otro, más antiguo: no conoce
# «--no-distribution» ni sabe importar bien, así que se actualiza aquí en vez de pedir que se escriban órdenes a mano.
Nativo { wsl.exe --version } | Out-Null
if ($LASTEXITCODE -ne 0) {
  $equipo = Get-CimInstance Win32_ComputerSystem; $cpu = Get-CimInstance Win32_Processor | Select-Object -First 1
  if (-not $equipo.HypervisorPresent -and -not $cpu.VirtualizationFirmwareEnabled) {
    Aviso 'La virtualización parece apagada en la BIOS. Si WSL da el error 0x80370102, actívala: se llama Intel VT-x o AMD SVM.' 'Virtualization seems to be off in the BIOS. If WSL gives error 0x80370102, turn it on: it is called Intel VT-x or AMD SVM.'
  }
  Write-Host (M '  WSL no está, o es antiguo. Lo preparo: Windows te pedirá permiso. Tarda varios minutos y necesita internet.' `
                '  WSL is missing or old. Setting it up: Windows will ask for permission. It takes several minutes and needs internet.')
  $tarea = @'
$r = 0
foreach ($c in 'Microsoft-Windows-Subsystem-Linux','VirtualMachinePlatform') { dism.exe /online /enable-feature /featurename:$c /all /norestart; if ($LASTEXITCODE -eq 3010) { $r = 3010 } elseif ($LASTEXITCODE -ne 0) { $r = 1 } }
wsl.exe --update
if ($LASTEXITCODE -ne 0) { wsl.exe --update --web-download }
exit $r
'@
  $codigo = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($tarea)); $hecho = $null
  try { $hecho = Start-Process powershell.exe -Verb RunAs -Wait -PassThru -ArgumentList "-NoProfile -ExecutionPolicy Bypass -EncodedCommand $codigo" } catch { }
  if (-not $hecho) { throw (M 'Sin ese permiso no se puede instalar. Vuelve a lanzarlo y pulsa «Sí» cuando Windows pregunte.' 'It cannot be installed without that permission. Run it again and press "Yes" when Windows asks.') }
  if ($hecho.ExitCode -eq 1) { Aviso 'Windows no ha podido activar alguna de las dos partes de WSL: pasa Windows Update y repite.' 'Windows could not turn on one of the two parts of WSL: run Windows Update and try again.' }
  Nativo { wsl.exe --version } | Out-Null
  if ($hecho.ExitCode -eq 3010 -or $LASTEXITCODE -ne 0) { ReiniciarYSeguir }
}
Write-Host "  $((Nativo { wsl.exe --version } | Select-Object -First 1))"
Nativo { wsl.exe --set-default-version 2 } | Out-Null
$existe = Nativo { wsl.exe -l -q } | Where-Object { $_.Trim() -eq $Distro }
# En el USB: el repositorio firmado y un Debian ya preparado
$Usb = ''
foreach ($c in @($PSScriptRoot, (Split-Path $PSScriptRoot -Parent))) { if ($c -and (Test-Path (Join-Path $c 'repo\InRelease'))) { $Usb = $c; break } }
if ($Usb -and -not $RootfsTar) { $t = Join-Path $Usb 'windows\debian-wsl.tar.gz'; if (Test-Path $t) { $RootfsTar = $t } }
if ($existe) {
  Write-Host (M "  La distribución $Distro ya existe: la reutilizo" "  Distribution $Distro already exists: reusing it")
} else {
  # Todo Knight OS vive en un solo fichero que crece: tiene que estar en un disco con sitio. WSL lo necesita en NTFS y fijo
  $sistema = $env:SystemDrive.Substring(0, 1).ToUpper()
  $discos = @(Get-CimInstance Win32_LogicalDisk -Filter "DriveType=3" | Where-Object { $_.FileSystem -eq 'NTFS' } | Sort-Object DeviceID)
  if (-not $discos.Count) { throw (M 'No encuentro ningún disco NTFS' 'No NTFS drive found') }
  $mayor = ($discos | Sort-Object FreeSpace -Descending | Select-Object -First 1).DeviceID.Substring(0, 1)
  $suyo = $discos | Where-Object { $_.DeviceID.Substring(0, 1) -eq $sistema }
  $propuesto = if ($suyo -and $suyo.FreeSpace -ge 120GB) { $sistema } else { $mayor }
  $letraDisco = if ($Disco) { $Disco.Substring(0, 1).ToUpper() } else { $propuesto }
  if (-not $Disco -and $discos.Count -gt 1) {
    Write-Host (M '  ¿En qué disco lo guardo? Todo ocupa unos 90 GB; sin los modelos de noche ni la Forja, unos 45.' '  Which drive should I use? Everything takes about 90 GB; without the night models and The Forge, about 45.')
    foreach ($x in $discos) { Write-Host ("    {0}  {1} GB {2}  {3}" -f $x.DeviceID, [math]::Floor($x.FreeSpace / 1GB), (M 'libres' 'free'), $x.VolumeName) }
    $r = (Read-Host "[$propuesto]").Trim()
    if ($r) { $letraDisco = $r.Substring(0, 1).ToUpper() }
  }
  $elegido = $discos | Where-Object { $_.DeviceID.Substring(0, 1) -eq $letraDisco }
  if (-not $elegido) { throw (M "El disco $letraDisco no vale: tiene que ser interno y NTFS" "Drive $letraDisco cannot be used: it must be a fixed NTFS drive") }
  $libres = [math]::Floor($elegido.FreeSpace / 1GB)
  if ($libres -lt 20) { throw (M "En el disco $letraDisco solo quedan $libres GB: hacen falta 20 como mínimo" "Drive $letraDisco only has $libres GB free: at least 20 are needed") }
  $dir = if ($letraDisco -eq $sistema) { Join-Path $env:LOCALAPPDATA "KnightOS\$Distro" } else { "${letraDisco}:\KnightOS\$Distro" }
  New-Item -ItemType Directory -Force $dir | Out-Null
  Write-Host (M '  Creando el Linux de Knight OS. Tarda unos minutos y no enseña cuánto falta: no cierres la ventana ni hagas clic dentro (lo pausa; se sigue con Esc).' `
                '  Creating the Knight OS Linux. It takes a few minutes without showing progress: do not close the window or click inside it (that pauses it; Esc resumes).')
  if ($RootfsTar) {
    & wsl.exe --import $Distro $dir $RootfsTar --version 2
    if ($LASTEXITCODE -ne 0) { throw 'wsl --import' }
    Write-Host (M "  creada $Distro desde $RootfsTar" "  created $Distro from $RootfsTar")
  } else {
    # El Debian oficial de Microsoft, con otro nombre para no tocar las distribuciones que ya haya
    & wsl.exe --install -d Debian --name $Distro --location $dir --no-launch
    if ($LASTEXITCODE -ne 0) { Nativo { wsl.exe --update } | Out-Null; & wsl.exe --install -d Debian --name $Distro --location $dir --no-launch }   # los WSL de antes no conocen --name ni --location
    if ($LASTEXITCODE -ne 0) { throw (M 'No se pudo instalar Debian en WSL. Mira si hay internet, pasa Windows Update y repite.' 'Could not install Debian in WSL. Check the internet connection, run Windows Update and try again.') }
  }
}

function EnWSL([string]$cmd, [string]$usuario = 'root') {
  & wsl.exe -d $Distro -u $usuario -- bash -lc "export LC_ALL=C.UTF-8; $cmd"
  if ($LASTEXITCODE -ne 0) { throw "WSL: $cmd" }
}

function Acceso([string]$lnk, [string]$programa, [string]$argumentos, [int]$ventana) {
  $a = (New-Object -ComObject WScript.Shell).CreateShortcut($lnk); $a.TargetPath = $programa; $a.Arguments = $argumentos; $a.WindowStyle = $ventana; $a.Save()
}
function RutaWSL([string]$p) { if (-not $p) { return '' }; $d = $p.Substring(0,1).ToLower(); return '/mnt/' + $d + ($p.Substring(2) -replace '\\', '/') }
# ---------------------------------------------------------------- usuario, systemd y paquetes mínimos
Paso 'Preparando Linux dentro de WSL' 'Preparing Linux inside WSL'
# Linux no admite nombres que empiecen por número, y algunos ya son suyos (backup, mail, games…)
$U = ($env:USERNAME.ToLower() -replace '[^a-z0-9_-]', '' -replace '^[^a-z]+', '')
if ($U.Length -gt 30) { $U = $U.Substring(0, 30) }
if (-not $U -or $U -in 'root','daemon','bin','sys','sync','games','man','lp','mail','news','uucp','proxy','backup','list','irc','nobody','sudo','staff','users','www-data','audio','video','disk','tape','operator','src','shadow','utmp','plugdev','kvm','render','input','adm','tty','dialout','fax','voice','cdrom','floppy','crontab','systemd-network','messagebus') { $U = 'knight' }
EnWSL "chmod 1777 /tmp /var/tmp 2>/dev/null; true"
if (-not $Usb) { EnWSL "export DEBIAN_FRONTEND=noninteractive; command -v git >/dev/null && command -v sudo >/dev/null || (apt-get update -q && apt-get install -y -q git sudo curl ca-certificates)" }
EnWSL "id -u $U >/dev/null 2>&1 || useradd -m -s /bin/bash -G sudo $U; echo '$U ALL=(ALL) NOPASSWD:ALL' > /etc/sudoers.d/knightos; chmod 440 /etc/sudoers.d/knightos"
EnWSL "printf '[boot]\nsystemd=true\n[user]\ndefault=$U\n' > /etc/wsl.conf"
EnWSL "echo LANG=C.UTF-8 > /etc/default/locale"
EnWSL "mkdir -p ~/.config/prex; echo $Idioma > ~/.config/prex/idioma" $U      # el elegido aquí, también en el asistente
# Este servicio carga piezas que el Linux de Windows no trae: siempre sale en rojo sin que falte nada
EnWSL "systemctl mask systemd-modules-load.service >/dev/null 2>&1; true"
# Con systemd, Linux puede olvidar cómo abrir programas de Windows, y entonces no se abre el navegador: se le recuerda
EnWSL "mkdir -p /etc/binfmt.d; echo ':WSLInterop:M::MZ::/init:PF' > /etc/binfmt.d/WSLInterop.conf"
# Dentro de WSL el disco parece de 1 TB: el asistente mira aquí cuánto queda de verdad
$base = Get-ChildItem 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Lxss' -ErrorAction SilentlyContinue | Get-ItemProperty | Where-Object { $_.DistributionName -eq $Distro } | Select-Object -First 1
if ($base -and $base.BasePath -match '^(?:\\\\\?\\)?([A-Za-z]):') { EnWSL "echo /mnt/$($Matches[1].ToLower()) > /etc/knightos-disco" }
& wsl.exe --terminate $Distro | Out-Null   # para que arranque con systemd

# ---------------------------------------------------------------- traer el instalador y lanzarlo
Paso 'Instalador de Knight OS' 'Knight OS installer'
function MontarUSB {
  # Una unidad USB conectada después de arrancar WSL no se ve sola: se monta aquí
  $letra = $Usb.Substring(0,1).ToUpper(); $punto = '/mnt/' + $letra.ToLower()
  EnWSL "mountpoint -q $punto || { mkdir -p $punto && mount -t drvfs ${letra}: $punto; }"
}
if ($Usb) {
  Write-Host (M '  Ahora la base: unos 300 paquetes, varios minutos. Los módulos los eliges después, en el navegador.' '  Now the base: about 300 packages, several minutes. You choose the modules afterwards, in the browser.')
  MontarUSB
  EnWSL "bash '$(RutaWSL $Usb)/instalar.sh' --parte-administrador"
  & wsl.exe --terminate $Distro | Out-Null; MontarUSB      # todo arranca de nuevo con lo recién instalado
}
# La gráfica: Windows la ve; ¿la ve también el Linux de dentro? Sin ella no se ofrecen el cerebro ni la voz
if ($gpu) {
  Nativo { wsl.exe -d $Distro -u root -- bash -c 'test -e /usr/local/bin/nvidia-smi || ln -s /usr/lib/wsl/lib/nvidia-smi /usr/local/bin/nvidia-smi; /usr/lib/wsl/lib/nvidia-smi -L' } | Out-Null
  if ($LASTEXITCODE -ne 0) { Aviso 'Windows ve la gráfica pero Linux no: actualiza el controlador de NVIDIA en Windows, reinicia y repite.' 'Windows sees the graphics card but Linux does not: update the NVIDIA driver in Windows, restart and try again.' }
  else { Write-Host (M '  La gráfica se ve también desde Linux' '  The graphics card is also visible from Linux') }
}
$destino = '~/Documents/KnightOS/instalador'
$DeInternet = -not $Usb -and -not $Papeles -and -not $Prueba -and -not $ReposDesde -and -not $Release -and -not $Kit
if ($Usb -or $DeInternet) { $destino = '/opt/knightos/instalador' }
if ($Usb -or $DeInternet) { } elseif ($ReposDesde) {
  EnWSL "[ -d $destino/.git ] || git clone -q -b main '$(RutaWSL $ReposDesde)/knightos-instalador.bundle' $destino" $U
} else {
  EnWSL "[ -d $destino/.git ] || git clone -q --single-branch '$Repo' $destino" $U
}
# Sin USB: el mismo paquete base, de la página de Knight OS en GitHub, comprobado con su huella. Lo demás se elige en el navegador
if ($DeInternet) {
  Write-Host (M '  Ahora la base: se baja de internet, unos 300 paquetes. Tarda varios minutos. Los módulos los eliges después, en el navegador.' '  Now the base: about 300 packages from the internet. It takes several minutes. You choose the modules afterwards, in the browser.')
  $descarga = ($Repo -replace '\.git$', '') + '/releases/download/v1.0'
  # sin «$» en la orden: wsl.exe la pasa antes por otro bash, que los cambiaría
  EnWSL "mkdir -p /var/cache/knightos && cd /var/cache/knightos && curl -fsSL --retry 3 -O $descarga/SHA256SUMS && curl -fsSL --retry 3 -O $descarga/KnightOS.deb && grep -w KnightOS.deb SHA256SUMS | sha256sum -c --quiet - && apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -y -q ./KnightOS.deb && rm KnightOS.deb"
  & wsl.exe --terminate $Distro | Out-Null
}
$args_ = @("--idioma $Idioma", '--raiz')
if ($Kit)        { $args_ += "--privado '$(RutaWSL $Kit)'" }
if ($Papeles)    { $args_ += "--papeles $Papeles" }
if ($ReposDesde) { $args_ += "--repos-desde '$(RutaWSL $ReposDesde)'" }
if ($Release)    { $args_ += "--release '$(RutaWSL $Release)'" }
if ($Prueba)     { $args_ += '--sin-arrancar' }
if ($AceptoLicenciasAndroid) { $args_ += '--acepto-licencias-android' }
$ConAsistente = $DeInternet -or ($Usb -and -not $Papeles -and -not $Prueba)   # lo normal: elegir en el navegador
if (-not $ConAsistente) {
  # primero «base» (paquetes del sistema), luego el resto
  if (-not $Usb) { EnWSL "$destino/instalar-desde-cero.sh --idioma $Idioma --raiz --modulos base" $U }
  EnWSL "$destino/instalar-desde-cero.sh $($args_ -join ' ')" $U
}

# ---------------------------------------------------------------- arranque con Windows
if (-not $Prueba) {
  Paso 'Arranque automático' 'Automatic start'
  # WSL apaga un Linux sin ventanas abiertas aunque tenga servicios: esta tarea lo mantiene encendido
  # Nada de aquí corta la instalación: sin arranque automático, Knight OS funciona igual al abrirlo
  try {
    $orden = "-NoProfile -WindowStyle Hidden -Command `"wsl.exe -d $Distro --exec sleep infinity`""
    $accion = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $orden
    $ajustes = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 99 -RestartInterval (New-TimeSpan -Minutes 1)
    $disparo = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
    try {
      Register-ScheduledTask -TaskName "KnightOS-$Distro" -Action $accion -Trigger $disparo -Settings $ajustes -Force | Out-Null
      Start-ScheduledTask -TaskName "KnightOS-$Distro"
    } catch {      # sin ser administrador, Windows puede negar la tarea: vale igual un acceso en la carpeta Inicio
      Acceso (Join-Path ([Environment]::GetFolderPath('Startup')) 'Knight OS.lnk') 'powershell.exe' $orden 7
      Start-Process powershell.exe -WindowStyle Hidden -ArgumentList $orden
    }
    Nativo { wsl.exe -d $Distro -u root -- loginctl enable-linger $U } | Out-Null      # como root: el usuario no tiene permiso
    if ($LASTEXITCODE -ne 0) { throw 'enable-linger' }
    Write-Host (M '  WSL (y con él PREX) arranca al iniciar sesión en Windows' '  WSL (and PREX with it) starts when you log in to Windows')
  } catch { Aviso "No he podido dejarlo arrancando solo ($_). Abre «Panel de control» de Knight OS cuando lo quieras usar." "Could not make it start by itself ($_). Open the Knight OS control panel when you want to use it." }

  # Accesos del menú Inicio y del escritorio: con ventana, para que un fallo se lea en vez de no pasar nada
  try {
    $menu = Join-Path ([Environment]::GetFolderPath('Programs')) 'Knight OS'; New-Item -ItemType Directory -Force $menu | Out-Null
    $wsl = Join-Path $env:SystemRoot 'System32\wsl.exe'
    $lista = @(@('knightos-instalar', (M 'Instalar módulos' 'Install modules')), @('knightos-panel', (M 'Panel de control' 'Control panel')), @('knightos-conocer', (M 'Conocer mi coche' 'Know my car')))
    foreach ($x in $lista) { Acceso (Join-Path $menu "$($x[1]).lnk") $wsl "-d $Distro -u $U -- bash -lc $($x[0])" 1 }
    Acceso (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Knight OS.lnk') $wsl "-d $Distro -u $U -- bash -lc knightos-panel" 1
    # En Configuración > Aplicaciones, como cualquier programa
    $sitio = Join-Path $env:LOCALAPPDATA 'KnightOS'; New-Item -ItemType Directory -Force $sitio | Out-Null
    $quitar = Join-Path $PSScriptRoot 'desinstalar-windows.ps1'
    if (Test-Path $quitar) {
      Copy-Item $quitar $sitio -Force
      $orden = "powershell.exe -NoProfile -NoExit -ExecutionPolicy Bypass -File `"$sitio\desinstalar-windows.ps1`" -Distro $Distro"
      $clave = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\KnightOS'; New-Item $clave -Force | Out-Null
      foreach ($x in @(@('DisplayName', 'Knight OS'), @('Publisher', 'KnightCorp'), @('UninstallString', $orden))) { New-ItemProperty $clave -Name $x[0] -Value $x[1] -Force | Out-Null }
      foreach ($x in 'NoModify', 'NoRepair') { New-ItemProperty $clave -Name $x -Value 1 -PropertyType DWord -Force | Out-Null }
    }
    Write-Host (M '  Accesos creados: carpeta «Knight OS» del menú Inicio y «Knight OS» en el escritorio' '  Shortcuts created: the "Knight OS" folder in the Start menu and "Knight OS" on the desktop')
  } catch { Aviso "No he podido crear los accesos ($_)" "Could not create the shortcuts ($_)" }
}

# ---------------------------------------------------------------- el móvil por USB
# Linux dentro de Windows no ve los USB: usa el adb de Windows, que viene en el USB de Knight OS (o se baja de Google)
if ($Usb -or $DeInternet) {
  try {
    if ($Usb) { $zip = Join-Path $Usb 'windows\platform-tools-windows.zip' } else {
      $zip = Join-Path $env:TEMP 'platform-tools-windows.zip'; $antes = $ProgressPreference; $ProgressPreference = 'SilentlyContinue'
      [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
      try { Invoke-WebRequest -UseBasicParsing 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip } finally { $ProgressPreference = $antes }
    }
    if (-not (Test-Path $zip)) { throw 'platform-tools-windows.zip' }
    $sitio = Join-Path $env:LOCALAPPDATA 'KnightOS'; New-Item -ItemType Directory -Force $sitio | Out-Null
    $adb = Join-Path $sitio 'platform-tools\adb.exe'
    if (Test-Path $adb) { Nativo { & $adb kill-server } | Out-Null }      # si está abierto, Windows no deja cambiarlo
    Expand-Archive -Path $zip -DestinationPath $sitio -Force
    EnWSL "echo '$(RutaWSL $adb)' > /etc/knightos-adb; ln -sf /opt/knightos/instalador/lib/adb_windows.py /usr/local/bin/adb"
    Write-Host (M '  Móvil por USB: listo. Conéctalo, activa la depuración USB y acepta el aviso en su pantalla.' '  Phone over USB: ready. Connect it, turn on USB debugging and accept the prompt on its screen.')
  } catch { Aviso "El móvil por USB no se verá desde Knight OS ($_)" "The phone over USB will not be seen by Knight OS ($_)" }
}

Paso 'Notas de Windows' 'Windows notes'
Write-Host (M '  - Si el móvil no aparece: en el Administrador de dispositivos, si sale con un triángulo amarillo, le falta su controlador (en Huawei, HiSuite).' `
              '  - If the phone does not show up: in Device Manager, a yellow triangle means its driver is missing (for Huawei, HiSuite).')
Write-Host (M '  - PREX se abre desde Windows en http://localhost:8443 (WSL reenvía el puerto).' '  - PREX opens from Windows at http://localhost:8443 (WSL forwards the port).')
Write-Host (M '  - Tailscale: instálalo en Windows (tailscale.com) o dentro de WSL; los demás equipos lo verán por su IP de Tailscale.' '  - Tailscale: install it on Windows (tailscale.com) or inside WSL; other machines reach it by its Tailscale IP.')
$SinAsistente = $false
if ($ConAsistente) {
  Paso 'Asistente' 'Wizard'
  Write-Host (M '  Se abre en el navegador: ahí eliges qué módulos instalar. No cierres esta ventana hasta terminar.' '  It opens in the browser: there you choose which modules to install. Do not close this window until it is finished.') -ForegroundColor Green
  # el asistente escribe su dirección (con la clave de un uso); Windows llega a ella por localhost
  & wsl.exe -d $Distro -u $U -- bash -lc 'knightos-instalar --sin-navegador' | ForEach-Object {
    Write-Host $_
    if ($_ -match '(http://127\.0\.0\.1:\d+/\S*)') { Start-Process ($Matches[1] -replace '127\.0\.0\.1', 'localhost') }
  }
  if ($LASTEXITCODE -ne 0) {
    $SinAsistente = $true
    Aviso 'El asistente no ha podido abrirse: los módulos están sin instalar. Ábrelo con «Instalar módulos», en la carpeta «Knight OS» del menú Inicio.' 'The wizard could not open: the modules are not installed. Open it with "Install modules", in the "Knight OS" folder of the Start menu.'
  }
}
# Los modelos están en el LM Studio del Linux de Knight OS, que es el que usa PREX. Quien tenga LM Studio en Windows no los ve ahí
$lm = Join-Path $env:USERPROFILE '.lmstudio'
if (($Usb -or $DeInternet) -and -not $Prueba -and (Test-Path $lm)) {
  $env:MODELOS_WINDOWS = Join-Path $lm 'models'; $env:WSLENV = 'MODELOS_WINDOWS/p'; $guion = '/opt/knightos/instalador/scripts/linux/modelos-a-windows.sh'
  $gb = Nativo { wsl.exe -d $Distro -u $U -- bash $guion --cuanto } | Select-Object -Last 1
  if ($gb -match '^[1-9]\d*$') {
    Write-Host (M "`n  Tienes LM Studio en Windows. PREX usa el suyo, dentro de Linux, así que ahí no verás sus modelos." "`n  You have LM Studio in Windows. PREX uses its own, inside Linux, so you will not see its models there.")
    $r = Read-Host (M "  ¿Los copio también al de Windows? Ocupan otros $gb GB [s/N]" "  Copy them to the Windows one too? They take another $gb GB [y/N]")
    if ($r -match '^[sSyY]') {
      & wsl.exe -d $Distro -u $U -- bash $guion
      if ($LASTEXITCODE -ne 0) { Aviso 'No he podido copiar los modelos al LM Studio de Windows. A PREX no le afecta.' 'Could not copy the models to LM Studio in Windows. PREX is not affected.' }
    }
  }
}
if ($Avisos.Count) { Write-Host "`n== $(M 'Pendiente' 'Pending')"; $Avisos | ForEach-Object { Write-Host "  - $_" } }
if ($SinAsistente) { Write-Host (M "`nLa base está puesta, pero falta elegir los módulos. Está todo en la carpeta «Knight OS» del menú Inicio:" "`nThe base is installed, but you still have to choose the modules. Everything is in the `"Knight OS`" folder of the Start menu:") -ForegroundColor Yellow }
else { Write-Host (M "`nTerminado. Lo tienes en la carpeta «Knight OS» del menú Inicio:" "`nDone. You will find it in the `"Knight OS`" folder of the Start menu:") }
Write-Host (M '  - Instalar módulos: añadir o cambiar piezas cuando quieras' '  - Install modules: add or change parts whenever you want')
Write-Host (M '  - Panel de control: ver qué funciona y abrir PREX' '  - Control panel: see what is running and open PREX')
Write-Host (M '  - Conocer mi coche: tu hardware y si es compatible con PrexPilot' '  - Know my car: your hardware and whether it works with PrexPilot')
Write-Host (M '  Para quitarlo: Configuración > Aplicaciones > Knight OS.' '  To remove it: Settings > Apps > Knight OS.')
