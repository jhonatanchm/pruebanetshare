package com.example.netshare

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.*
import android.view.Gravity
import android.widget.*
import java.net.NetworkInterface

class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var btn: Button
    private lateinit var wifi: Switch
    private lateinit var info: TextView

    private val tick = object : Runnable {
        override fun run() {
            val on = ProxyService.running.get()
            btn.text = if (on) "Detener" else "Iniciar"
            wifi.isEnabled = !on
            info.text = if (!on) "Detenido" else buildString {
                append("Activo en el puerto ${ProxyService.PORT}\n")
                if (ProxyService.wifiMode) {
                    append(ProxyService.groupInfo).append("\n")
                    append("IP para la PC: ${localIp() ?: "192.168.49.1"}")
                } else {
                    append("USB: 127.0.0.1:${ProxyService.PORT} (adb forward)")
                }
                append("\nDatos: %.1f MB".format(ProxyService.bytes.get() / 1048576.0))
            }
            h.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
            perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        requestPermissions(perms.toTypedArray(), 1)

        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply { text = "NetShare"; textSize = 28f })
        wifi = Switch(this).apply { text = "Modo WiFi (apagado = USB)" }
        btn = Button(this)
        info = TextView(this).apply { textSize = 16f }
        root.addView(wifi); root.addView(btn); root.addView(info)
        setContentView(root)

        btn.setOnClickListener {
            val i = Intent(this, ProxyService::class.java)
            if (ProxyService.running.get()) stopService(i)
            else startForegroundService(i.putExtra("wifi", wifi.isChecked))
        }
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }

    // Prefiere la red WiFi Direct o el hotspot; ignora los datos móviles.
    private fun localIp(): String? {
        fun rank(n: String) = when {
            n.startsWith("p2p") -> 0
            n.startsWith("ap") || n.startsWith("swlan") -> 1
            n.startsWith("wlan") -> 2
            n.startsWith("rmnet") || n.startsWith("ccmni") -> 9
            else -> 5
        }
        return NetworkInterface.getNetworkInterfaces().toList()
            .filter { rank(it.name) < 9 }
            .sortedBy { rank(it.name) }
            .flatMap { i -> i.inetAddresses.toList().filter { it.isSiteLocalAddress && !it.isLoopbackAddress } }
            .firstOrNull()?.hostAddress
    }
}
