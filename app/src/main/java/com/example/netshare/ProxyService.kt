package com.example.netshare

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import java.io.*
import java.net.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Servidor SOCKS5 (solo CONNECT, sin autenticación) en primer plano. */
class ProxyService : Service() {
    companion object {
        const val PORT = 1080
        val running = AtomicBoolean(false)
        val bytes = AtomicLong(0)
        @Volatile var wifiMode = false
        @Volatile var groupInfo = ""
    }

    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private var p2p: WifiP2pManager? = null
    private var chan: WifiP2pManager.Channel? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val ch = "netshare"
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(ch, "NetShare", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch)
            .setContentTitle("NetShare activo")
            .setContentText("Compartiendo conexión en el puerto $PORT")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        wifiMode = i?.getBooleanExtra("wifi", false) ?: false
        if (!running.getAndSet(true)) {
            bytes.set(0)
            groupInfo = ""
            pool.execute { listen() }
            if (wifiMode) startGroup()
        }
        return START_NOT_STICKY
    }

    // Crea una red WiFi Direct propia (el teléfono hace de punto de acceso local).
    @SuppressLint("MissingPermission")
    private fun startGroup() {
        groupInfo = "Creando red WiFi Direct..."
        val m = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (m == null) { groupInfo = "Este teléfono no admite WiFi Direct."; return }
        val ch = m.initialize(this, mainLooper, null)
        p2p = m
        chan = ch
        val create = object : WifiP2pManager.ActionListener {
            override fun onSuccess() { readGroup(m, ch, 8) }
            override fun onFailure(reason: Int) {
                groupInfo = "No se pudo crear la red (código $reason). Activa WiFi y ubicación y concede los permisos."
            }
        }
        m.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { m.createGroup(ch, create) }
            override fun onFailure(reason: Int) { m.createGroup(ch, create) }
        })
    }

    @SuppressLint("MissingPermission")
    private fun readGroup(m: WifiP2pManager, ch: WifiP2pManager.Channel, tries: Int) {
        m.requestGroupInfo(ch) { g ->
            val pass = g?.passphrase
            if (pass != null) {
                groupInfo = "Red: ${g.networkName}\nContraseña: $pass"
            } else if (tries > 0) {
                Handler(mainLooper).postDelayed({ readGroup(m, ch, tries - 1) }, 1000)
            } else {
                groupInfo = "Red creada. Búscala en el WiFi de la PC: empieza por DIRECT-"
            }
        }
    }

    private fun listen() {
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            // USB: solo localhost (adb forward). WiFi: toda la red local.
            val addr = if (wifiMode) InetAddress.getByName("0.0.0.0") else InetAddress.getLoopbackAddress()
            ss.bind(InetSocketAddress(addr, PORT))
            server = ss
            while (!ss.isClosed) {
                val c = ss.accept()
                // En modo WiFi solo se aceptan clientes de red privada.
                if (wifiMode && !c.inetAddress.isSiteLocalAddress) { c.close(); continue }
                pool.execute { handle(c) }
            }
        } catch (_: Exception) {
        } finally {
            running.set(false)
            stopSelf()
        }
    }

    private fun handle(c: Socket) {
        c.use {
            c.soTimeout = 15000
            val inp = DataInputStream(c.getInputStream())
            val out = c.getOutputStream()

            if (inp.readUnsignedByte() != 5) return
            inp.readFully(ByteArray(inp.readUnsignedByte()))   // métodos ofrecidos
            out.write(byteArrayOf(5, 0)); out.flush()           // sin autenticación

            inp.readUnsignedByte()                              // versión
            val cmd = inp.readUnsignedByte()
            inp.readUnsignedByte()                              // reservado
            val host = when (inp.readUnsignedByte()) {
                1 -> ByteArray(4).also { inp.readFully(it) }
                    .joinToString(".") { (it.toInt() and 0xff).toString() }
                3 -> String(ByteArray(inp.readUnsignedByte()).also { inp.readFully(it) }, Charsets.US_ASCII)
                4 -> InetAddress.getByAddress(ByteArray(16).also { inp.readFully(it) }).hostAddress ?: return
                else -> { reply(out, 8); return }
            }
            val port = inp.readUnsignedShort()
            if (cmd != 1) { reply(out, 7); return }

            val remote = Socket()
            try { remote.connect(InetSocketAddress(host, port), 10000) }
            catch (_: Exception) { reply(out, 5); remote.close(); return }

            reply(out, 0)
            c.soTimeout = 0
            val back = Thread {
                pipe(remote.getInputStream(), out)
                quiet(c); quiet(remote)
            }.also { it.start() }
            pipe(inp, remote.getOutputStream())
            quiet(remote); quiet(c)
            back.join()
        }
    }

    private fun reply(o: OutputStream, code: Int) {
        o.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0)); o.flush()
    }

    private fun pipe(i: InputStream, o: OutputStream) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n); o.flush()
                bytes.addAndGet(n.toLong())
            }
        } catch (_: Exception) {}
    }

    private fun quiet(s: Closeable) { try { s.close() } catch (_: Exception) {} }

    override fun onDestroy() {
        running.set(false)
        try { chan?.let { p2p?.removeGroup(it, null) } } catch (_: Exception) {}
        groupInfo = ""
        server?.let { quiet(it) }
        pool.shutdownNow()
        super.onDestroy()
    }
}
