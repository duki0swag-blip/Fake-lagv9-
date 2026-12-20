package com.flpro.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SocketChannel
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

object State {
    @Volatile var vpnOn = false
    @Volatile var lagOn = false
    @Volatile var intensity = 6
    @Volatile var mode = 1
}

object P {
    private fun sp(c: Context) = c.getSharedPreferences("flpro", Context.MODE_PRIVATE)
    fun load(c: Context) {
        State.intensity = sp(c).getInt("i", 6)
        State.mode = sp(c).getInt("m", 1)
    }
    fun save(c: Context) {
        sp(c).edit().putInt("i", State.intensity).putInt("m", State.mode).apply()
    }
}

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var big: Button

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        P.load(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 110, 56, 56)
            setBackgroundColor(Color.parseColor("#05070d"))
        }

        val title = TextView(this).apply {
            text = "FLPRO"
            textSize = 26f
            setTextColor(Color.parseColor("#00e5a0"))
            letterSpacing = 0.3f
        }

        val sub = TextView(this).apply {
            text = "Fake lag por VPN + boton flotante"
            textSize = 12f
            setTextColor(Color.parseColor("#6c8099"))
            setPadding(0, 10, 0, 34)
        }

        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#ffb020"))
            setPadding(0, 0, 0, 30)
        }

        val bVpn = Button(this).apply {
            text = "1 - ACTIVAR VPN"
            setOnClickListener { pedirVpn() }
        }

        val bOver = Button(this).apply {
            text = "2 - PERMITIR SUPERPOSICION"
            setOnClickListener { pedirOverlay() }
        }

        val bOverOn = Button(this).apply {
            text = "3 - MOSTRAR BOTON FLOTANTE"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) pedirOverlay()
                else startService(Intent(this@MainActivity, Overlay::class.java))
            }
        }

        val modo = Button(this).apply {
            text = if (State.mode == 1) "MODO: HOLD" else "MODO: PULSO"
            setOnClickListener {
                State.mode = if (State.mode == 1) 0 else 1
                text = if (State.mode == 1) "MODO: HOLD" else "MODO: PULSO"
                P.save(this@MainActivity)
            }
        }

        val intLbl = TextView(this).apply {
            text = "INTENSIDAD: " + State.intensity
            setTextColor(Color.parseColor("#00b3ff"))
            setPadding(0, 34, 0, 8)
        }

        val seek = SeekBar(this).apply {
            max = 10
            progress = State.intensity
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                    State.intensity = max(1, p)
                    intLbl.text = "INTENSIDAD: " + State.intensity
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { P.save(this@MainActivity) }
            })
        }

        big = Button(this).apply {
            text = "ACTIVAR LAG"
            textSize = 17f
            setOnClickListener { State.lagOn = !State.lagOn }
        }

        val bStop = Button(this).apply {
            text = "DETENER VPN"
            setOnClickListener {
                State.lagOn = false
                stopService(Intent(this@MainActivity, LagVpn::class.java))
                stopService(Intent(this@MainActivity, Overlay::class.java))
            }
        }

        listOf(title, sub, status, bVpn, bOver, bOverOn, modo, intLbl, seek, big, bStop)
            .forEach { root.addView(it) }

        setContentView(ScrollView(this).apply { addView(root) })

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 5)
        }
        refrescar()
    }

    private fun refrescar() {
        val h = Handler(Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                val vpn = State.vpnOn
                val ovr = Settings.canDrawOverlays(this@MainActivity)
                status.text = when {
                    !vpn -> "VPN: desconectada"
                    !ovr -> "VPN: conectada - falta superposicion"
                    else -> "VPN: conectada - overlay: activo"
                }
                status.setTextColor(if (vpn) Color.parseColor("#00e5a0") else Color.parseColor("#ffb020"))
                big.text = if (State.lagOn) "LAG ACTIVO - TOCA PARA PARAR" else "ACTIVAR LAG"
                h.postDelayed(this, 500)
            }
        }
        h.post(r)
    }

    private fun pedirVpn() {
        val i = VpnService.prepare(this)
        if (i != null) startActivityForResult(i, 1) else LagVpn.start(this)
    }

    private fun pedirOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, Overlay::class.java))
            return
        }
        startActivity(Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + packageName)
        ))
    }

    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        super.onActivityResult(req, res, d)
        if (req == 1) {
            if (res == RESULT_OK) LagVpn.start(this)
            else status.text = "Permiso de VPN denegado"
        }
    }
}

class Overlay : Service() {

    private var wm: WindowManager? = null
    private var view: FrameLayout? = null
    private val h = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val dot = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0b1220"))
                setStroke(6, Color.parseColor("#ff3b5c"))
            }
        }
        val core = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#ff3b5c"))
            }
        }
        dot.addView(core, FrameLayout.LayoutParams(56, 56, Gravity.CENTER))

        val lp = WindowManager.LayoutParams(
            150, 150,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 260
        }

        var dx = 0f
        var dy = 0f
        var moved = false
        dot.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dx = e.rawX - lp.x
                        dy = e.rawY - lp.y
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val nx = (e.rawX - dx).toInt()
                        val ny = (e.rawY - dy).toInt()
                        if (Math.abs(nx - lp.x) > 8 || Math.abs(ny - lp.y) > 8) moved = true
                        lp.x = nx
                        lp.y = ny
                        wm?.updateViewLayout(dot, lp)
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            if (State.vpnOn) State.lagOn = !State.lagOn
                        } else {
                            lp.x = if (lp.x < 300) 24 else 620
                            wm?.updateViewLayout(dot, lp)
                        }
                    }
                }
                return true
            }
        })

        wm?.addView(dot, lp)
        view = dot

        val tick = object : Runnable {
            override fun run() {
                val on = State.lagOn && State.vpnOn
                (dot.background as GradientDrawable)
                    .setStroke(6, Color.parseColor(if (on) "#00e5a0" else "#ff3b5c"))
                h.postDelayed(this, 400)
            }
        }
        h.post(tick)
    }

    override fun onDestroy() {
        super.onDestroy()
        view?.let { try { wm?.removeView(it) } catch (e: Exception) {} }
    }
}

class LagVpn : VpnService() {

    companion object {
        fun start(c: Context) {
            val i = Intent(c, LagVpn::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var out: FileOutputStream? = null
    private val alive = AtomicBoolean(false)
    private val wl = Object()
    private val oLock = Object()

    private class Pkt { var due = 0L; var data: ByteArray = ByteArray(0) }
    private val q = PriorityQueue<Pkt>(compareBy { it.due })

    private val udp = ConcurrentHashMap<String, DatagramChannel>()
    private val used = ConcurrentHashMap<String, Long>()
    private val tcp = ConcurrentHashMap<String, Conn>()

    @Volatile private var pulseOn = true

    private inner class Conn(
        val cIp: String, val cPort: Int, val sIp: String, val sPort: Int
    ) {
        var ch: SocketChannel? = null
        var nextToServer = 0L
        var nextToClient = 0L
        var nextFromClient = 0L
        var nextFromServer = 0L
        @Volatile var dead = false
    }

    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        if (alive.get()) return START_STICKY
        notif()
        try { setup() } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onRevoke() { stopSelf() }

    override fun onDestroy() {
        alive.set(false)
        State.vpnOn = false
        State.lagOn = false
        try { tun?.close() } catch (e: Exception) {}
        udp.values.forEach { try { it.close() } catch (e: Exception) {} }
        tcp.values.forEach { try { it.ch?.close() } catch (e: Exception) {} }
        super.onDestroy()
    }

    private fun notif() {
        val ch = "flpro"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(ch) == null) {
                nm.createNotificationChannel(NotificationChannel(ch, "FLPRO", NotificationManager.IMPORTANCE_LOW))
            }
        }
        val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ch) else Notification.Builder(this)
        nb.setContentTitle("FLPRO").setContentText("Tunel de lag activo")
            .setSmallIcon(android.R.drawable.stat_sys_download_done).setOngoing(true)
        startForeground(7, nb.build())
    }

    private fun setup() {
        val b = Builder()
        b.setSession("FLPRO")
        b.setMtu(1500)
        b.addAddress("10.8.0.2", 30)
        b.addRoute("0.0.0.0", 0)
        b.addDnsServer("1.1.1.1")
        b.addDnsServer("8.8.8.8")
        try { b.addDisallowedApplication(packageName) } catch (e: Exception) {}
        val p = b.establish() ?: throw Exception("tun")
        tun = p
        out = FileOutputStream(p.fileDescriptor)
        alive.set(true)
        State.vpnOn = true
        Thread(::reader, "rd").start()
        Thread(::writer, "wr").start()
        Thread(::pulser, "pl").start()
        Thread(::janitor, "jn").start()
    }

    private fun base() = 120 + State.intensity * 110

    private fun delay(): Int = when {
        !State.lagOn -> 0
        State.mode == 1 -> base()
        pulseOn -> base()
        else -> 0
    }

    private fun pulser() {
        while (alive.get()) {
            if (State.mode == 0 && State.lagOn) {
                pulseOn = true
                Thread.sleep(1500L + State.intensity * 150L)
                pulseOn = false
                Thread.sleep(max(400L, 1800L - State.intensity * 100L))
            } else {
                pulseOn = true
                Thread.sleep(200)
            }
        }
    }

    private fun janitor() {
        while (alive.get()) {
            Thread.sleep(15000)
            val now = SystemClock.elapsedRealtime()
            for ((k, t) in used) {
                if (now - t > 60000) {
                    used.remove(k)
                    udp.remove(k)?.let { try { it.close() } catch (e: Exception) {} }
                }
            }
        }
    }

    private fun write(p: ByteArray) {
        synchronized(oLock) { try { out?.write(p) } catch (e: Exception) {} }
    }

    private fun enqueue(p: ByteArray) {
        val d = delay()
        if (d <= 0) { write(p); return }
        val k = Pkt()
        k.due = SystemClock.elapsedRealtime() + d
        k.data = p
        synchronized(wl) { q.add(k); wl.notifyAll() }
    }

    private fun writer() {
        while (alive.get()) {
            var p: ByteArray? = null
            synchronized(wl) {
                val h = q.peek()
                if (h == null) wl.wait(150)
                else {
                    val w = h.due - SystemClock.elapsedRealtime()
                    if (w > 0) wl.wait(w) else p = q.poll().data
                }
            }
            p?.let { write(it) }
        }
    }

    private fun reader() {
        val ins = FileInputStream(tun!!.fileDescriptor)
        val buf = ByteArray(32767)
        while (alive.get()) {
            val n = try { ins.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            try { handle(buf, n) } catch (e: Exception) {}
        }
    }

    private fun ipOf(b: ByteArray, o: Int): String {
        return (b[o].toInt() and 0xff).toString() + "." + (b[o + 1].toInt() and 0xff) + "." +
            (b[o + 2].toInt() and 0xff) + "." + (b[o + 3].toInt() and 0xff)
    }

    private fun handle(b: ByteArray, n: Int) {
        if (n < 20) return
        if (((b[0].toInt() and 0xf0) shr 4) != 4) return
        val ihl = (b[0].toInt() and 0x0f) * 4
        if (n < ihl + 8) return
        val proto = b[9].toInt() and 0xff
        val sIp = ipOf(b, 12)
        val dIp = ipOf(b, 16)
        val sPort = ((b[ihl].toInt() and 0xff) shl 8) or (b[ihl + 1].toInt() and 0xff)
        val dPort = ((b[ihl + 2].toInt() and 0xff) shl 8) or (b[ihl + 3].toInt() and 0xff)
        if (proto == 17) udpIn(sIp, sPort, dIp, dPort, b.copyOfRange(ihl + 8, n))
        else if (proto == 6) tcpIn(sIp, sPort, dIp, dPort, b, ihl, n)
    }

    private fun udpIn(sIp: String, sPort: Int, dIp: String, dPort: Int, pl: ByteArray) {
        val k = sIp + ":" + sPort + ">" + dIp + ":" + dPort
        used[k] = SystemClock.elapsedRealtime()
        var ch = udp[k]
        if (ch == null) {
            try {
                val c = DatagramChannel.open()
                c.bind(null)
                protect(c.socket())
                c.connect(InetSocketAddress(InetAddress.getByName(dIp), dPort))
                udp[k] = c
                Thread { udpOut(k, c, sIp, sPort, dIp, dPort) }.start()
                ch = c
            } catch (e: Exception) { return }
        }
        try { ch.write(ByteBuffer.wrap(pl)) } catch (e: Exception) {}
    }

    private fun udpOut(k: String, ch: DatagramChannel, sIp: String, sPort: Int, dIp: String, dPort: Int) {
        val buf = ByteBuffer.allocate(65535)
        while (alive.get()) {
            try {
                buf.clear()
                val r = ch.read(buf)
                if (r <= 0) continue
                used[k] = SystemClock.elapsedRealtime()
                enqueue(buildUdp(dIp, dPort, sIp, sPort, buf.array().copyOf(r)))
            } catch (e: Exception) { break }
        }
        udp.remove(k)
        try { ch.close() } catch (e: Exception) {}
    }

    private fun tcpIn(cIp: String, cPort: Int, sIp: String, sPort: Int, b: ByteArray, ihl: Int, n: Int) {
        val flags = b[ihl + 13].toInt() and 0xff
        val seq = u32(b, ihl + 4)
        val k = cIp + ":" + cPort + ">" + sIp + ":" + sPort

        if (flags and 0x02 != 0) {
            val c = Conn(cIp, cPort, sIp, sPort)
            c.nextFromClient = (seq + 1) and 0xffffffffL
            c.nextToServer = (System.nanoTime() and 0x3fffffff) + 1
            c.nextToClient = c.nextFromClient
            c.nextFromServer = c.nextToServer
            tcp[k] = c
            Thread { tcpConnect(c, k) }.start()
            return
        }

        val c = tcp[k] ?: return
        val sc = c.ch ?: return
        val doff = ((b[ihl + 12].toInt() and 0xf0) shr 4) * 4
        val len = n - ihl - doff
        if (len > 0) {
            try {
                sc.write(ByteBuffer.wrap(b.copyOfRange(ihl + doff, n)))
                c.nextFromClient = (c.nextFromClient + len) and 0xffffffffL
                c.nextToServer = (c.nextToServer + len) and 0xffffffffL
            } catch (e: Exception) { closeTcp(c, k) }
        }
        if (flags and 0x01 != 0) closeTcp(c, k)
    }

    private fun tcpConnect(c: Conn, k: String) {
        try {
            val ch = SocketChannel.open()
            ch.configureBlocking(false)
            protect(ch.socket())
            ch.connect(InetSocketAddress(InetAddress.getByName(c.sIp), c.sPort))
            var ok = false
            for (i in 0 until 300) {
                if (ch.finishConnect()) { ok = true; break }
                Thread.sleep(8)
            }
            if (!ok) { ch.close(); synAck(c, false); return }
            c.ch = ch
            synAck(c, true)

            val buf = ByteBuffer.allocate(16384)
            while (alive.get() && !c.dead) {
                buf.clear()
                val r = try { ch.read(buf) } catch (e: Exception) { -1 }
                if (r < 0) break
                if (r == 0) { Thread.sleep(4); continue }
                val data = buf.array().copyOf(r)
                enqueue(buildTcp(c.sIp, c.sPort, c.cIp, c.cPort, c.nextToClient, c.nextToServer, 0x18, data))
                c.nextToClient = (c.nextToClient + r) and 0xffffffffL
                c.nextFromServer = (c.nextFromServer + r) and 0xffffffffL
            }
            enqueue(buildTcp(c.sIp, c.sPort, c.cIp, c.cPort, c.nextToClient, c.nextToServer, 0x11, ByteArray(0)))
            c.nextToClient = (c.nextToClient + 1) and 0xffffffffL
        } catch (e: Exception) {
        } finally { closeTcp(c, k) }
    }

    private fun synAck(c: Conn, ok: Boolean) {
        val f = if (ok) 0x12 else 0x14
        enqueue(buildTcp(c.sIp, c.sPort, c.cIp, c.cPort, c.nextToClient - 1, c.nextFromClient, f, ByteArray(0)))
    }

    private fun closeTcp(c: Conn, k: String) {
        if (c.dead) return
        c.dead = true
        tcp.remove(k)
        try { c.ch?.close() } catch (e: Exception) {}
    }

    private fun u32(b: ByteArray, o: Int): Long {
        return ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
            ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)
    }

    private fun put32(b: ByteArray, o: Int, v: Long) {
        b[o] = ((v shr 24) and 0xff).toByte()
        b[o + 1] = ((v shr 16) and 0xff).toByte()
        b[o + 2] = ((v shr 8) and 0xff).toByte()
        b[o + 3] = (v and 0xff).toByte()
    }

    private fun csum(b: ByteArray, off: Int, len: Int): Int {
        var s = 0L
        var i = off
        val e = off + len
        while (i + 1 < e) { s += ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff); i += 2 }
        if (i < e) s += (b[i].toInt() and 0xff) shl 8
        while ((s shr 16) != 0L) s = (s and 0xffff) + (s shr 16)
        return (s.inv() and 0xffff).toInt()
    }

    private fun ipHeader(src: ByteArray, dst: ByteArray, proto: Int, total: Int): ByteArray {
        val h = ByteArray(20)
        h[0] = 0x45
        h[2] = ((total shr 8) and 0xff).toByte()
        h[3] = (total and 0xff).toByte()
        h[6] = 0x40
        h[8] = 64
        h[9] = proto.toByte()
        System.arraycopy(src, 0, h, 12, 4)
        System.arraycopy(dst, 0, h, 16, 4)
        val c = csum(h, 0, 20)
        h[10] = ((c shr 8) and 0xff).toByte()
        h[11] = (c and 0xff).toByte()
        return h
    }

    private fun buildUdp(sIp: String, sPort: Int, dIp: String, dPort: Int, pl: ByteArray): ByteArray {
        val sb = InetAddress.getByName(sIp).address
        val db = InetAddress.getByName(dIp).address
        val u = ByteArray(8 + pl.size)
        u[0] = ((sPort shr 8) and 0xff).toByte()
        u[1] = (sPort and 0xff).toByte()
        u[2] = ((dPort shr 8) and 0xff).toByte()
        u[3] = (dPort and 0xff).toByte()
        val l = 8 + pl.size
        u[4] = ((l shr 8) and 0xff).toByte()
        u[5] = (l and 0xff).toByte()
        System.arraycopy(pl, 0, u, 8, pl.size)
        return ipHeader(sb, db, 17, 20 + l) + u
    }

    private fun buildTcp(
        sIp: String, sPort: Int, dIp: String, dPort: Int,
        seq: Long, ack: Long, flags: Int, pl: ByteArray
    ): ByteArray {
        val sb = InetAddress.getByName(sIp).address
        val db = InetAddress.getByName(dIp).address
        val tl = 20 + pl.size
        val t = ByteArray(tl)
        t[0] = ((sPort shr 8) and 0xff).toByte()
        t[1] = (sPort and 0xff).toByte()
        t[2] = ((dPort shr 8) and 0xff).toByte()
        t[3] = (dPort and 0xff).toByte()
        put32(t, 4, seq)
        put32(t, 8, ack)
        t[12] = 0x50
        t[13] = flags.toByte()
        t[14] = 0xff
        t[15] = 0xff
        System.arraycopy(pl, 0, t, 20, pl.size)

        val ps = ByteArray(12 + tl)
        System.arraycopy(sb, 0, ps, 0, 4)
        System.arraycopy(db, 0, ps, 4, 4)
        ps[9] = 6
        ps[10] = ((tl shr 8) and 0xff).toByte()
        ps[11] = (tl and 0xff).toByte()
        System.arraycopy(t, 0, ps, 12, tl)
        val c = csum(ps, 0, ps.size)
        t[16] = ((c shr 8) and 0xff).toByte()
        t[17] = (c and 0xff).toByte()

        return ipHeader(sb, db, 6, 20 + tl) + t
    }
}
