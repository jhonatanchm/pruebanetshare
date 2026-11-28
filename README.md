# NetShare

Comparte la conexión de tu teléfono Android con tu PC mediante un proxy SOCKS5 local.
Código propio, sin relación con otras apps.

## Cómo funciona
- **Android:** servicio en primer plano con servidor SOCKS5 (puerto 1080).
- **Windows:** `pc/netshare.ps1` configura el proxy del sistema hacia el teléfono.

## Uso (USB)
1. Activa la depuración USB en el teléfono e inicia la app.
2. En la PC (con `adb` en el PATH): `.\pc\netshare.ps1`
3. Ctrl+C para detener; el script restaura tu configuración.

## Uso (WiFi)
Activa el modo WiFi en la app y ejecuta:
`.\pc\netshare.ps1 -Mode wifi -PhoneIp <IP mostrada en la app>`

Si el navegador no usa el proxy del sistema: `.\pc\netshare.ps1 -Browser`.

## Compilar
Descarga el APK desde **Actions → Build APK → Artifacts**, o abre el proyecto en Android Studio.

## Limitaciones
- Solo apps que respetan el proxy; sin autenticación (no usar en redes públicas).
- Respeta los términos de tu plan: algunas operadoras limitan o cobran el tethering.
