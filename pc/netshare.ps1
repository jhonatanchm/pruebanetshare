# Cliente de PC (Windows 11). Uso:
#   .\netshare.ps1                         -> USB (requiere adb)
#   .\netshare.ps1 -Mode wifi -PhoneIp 192.168.43.1
#   .\netshare.ps1 -Browser                -> además abre Edge con SOCKS5 explícito
param(
    [ValidateSet('usb', 'wifi')][string]$Mode = 'usb',
    [string]$PhoneIp,
    [int]$Port = 1080,
    [switch]$Browser
)
$key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
$old = Get-ItemProperty $key

if ($Mode -eq 'usb') {
    if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
        Write-Error 'No se encontró adb. Instala Android Platform Tools y añádelo al PATH.'; exit 1
    }
    adb forward tcp:$Port tcp:$Port | Out-Null
    $target = "127.0.0.1:$Port"
} else {
    if (-not $PhoneIp) { Write-Error 'Indica -PhoneIp con la IP que muestra la app.'; exit 1 }
    $target = "${PhoneIp}:$Port"
}

Set-ItemProperty $key ProxyServer "socks=$target"
Set-ItemProperty $key ProxyEnable 1
Write-Host "Proxy del sistema activo -> $target  (Ctrl+C para detener y restaurar)"

if ($Browser) {
    Start-Process msedge "--proxy-server=socks5://$target", "--user-data-dir=$env:TEMP\netshare-profile"
}

try { while ($true) { Start-Sleep 1 } }
finally {
    Set-ItemProperty $key ProxyEnable ([int]$old.ProxyEnable)
    if ($null -ne $old.ProxyServer) { Set-ItemProperty $key ProxyServer $old.ProxyServer }
    else { Remove-ItemProperty $key ProxyServer -ErrorAction SilentlyContinue }
    if ($Mode -eq 'usb') { adb forward --remove tcp:$Port | Out-Null }
    Write-Host 'Configuración restaurada.'
}
