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
                append(
                    if (ProxyService.wifiMode) "WiFi: ${localIp() ?: "?"}:${ProxyService.PORT}"
                    else "USB: 127.0.0.1:${ProxyService.PORT} (adb forward)"
                )
                append("\nDatos: %.1f MB".format(ProxyService.bytes.get() / 1048576.0))
            }
            h.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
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

    private fun localIp() = NetworkInterface.getNetworkInterfaces().toList()
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }?.hostAddress
}
