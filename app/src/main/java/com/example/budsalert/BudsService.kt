package com.example.budsalert

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.DataInputStream
import java.util.UUID
import kotlin.concurrent.thread

@SuppressLint("MissingPermission")
class BudsService : Service() {
    companion object {
        @Volatile var instance: BudsService? = null
        var onChange: (() -> Unit)? = null
    }
    // key = feature id; 100 = EQ, 101..103 = bass bands, 110 = fit result, 111 = volume enhancer
    val state = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    private fun refresh() { android.os.Handler(mainLooper).post { onChange?.invoke() } }
    override fun onCreate() { super.onCreate(); instance = this
        for (i in 1..3) store.getInt("b$i", 0).let { if (it > 0) levels[i] = Level(it, false) }
    }
    private val store get() = getSharedPreferences("last", 0)
    @SuppressLint("MissingPermission")
    private fun linked(d: BluetoothDevice) =
        runCatching { d.javaClass.getMethod("isConnected").invoke(d) as Boolean }.getOrDefault(true)

    fun set(key: Int, value: Int) = thread {
        state[key] = value
        when (key) {
            100 -> send(0x0406, value)
            101, 102, 103 -> send(0x041B, 0xFB, 0x05, value and 0xFF, key - 100)
            111 -> send(0x0407, value)
            else -> send(0x0403, key, value)
        }
        Thread.sleep(700)
        readModes()
        refresh()
    }
    @Volatile var keys: List<List<Int>> = emptyList() // entries: bud, button, gesture, function
    fun setKey(bud: Int, act: Int, fn: Int) = thread {
        val table = keys.map { if (it[0] == bud && it[1] == 1 && it[2] == act) listOf(bud, 1, act, fn) else it }
        if (table != keys) {
            send(0x0401, table.size, *table.flatten().toIntArray())
            Thread.sleep(700)
            send(0x0108)
        }
    }
    private var tone: android.media.Ringtone? = null
    private fun ring(on: Boolean) {
        tone?.stop()
        if (!on) return
        val t = android.media.RingtoneManager.getRingtone(this,
            android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)) ?: return
        tone = t
        t.play()
        android.os.Handler(mainLooper).postDelayed({ t.stop() }, 30_000)
    }
    fun repost() = update(levels.isNotEmpty())
    fun refreshNow() {
        if (socket?.isConnected == true) thread { send(0x0106); readModes(); send(0x0108) }
        else worker?.interrupt()
    }
    private val freqs = listOf(62, 250, 1000, 4000, 8000, 16000)
    @Volatile private var pending: List<Int>? = null
    private fun writeEq(action: Int, id: Int, gains: List<Int>) {
        val name = "MyBudss".map { it.code }
        val bands = freqs.indices.flatMap { listOf(freqs[it] and 0xFF, freqs[it] shr 8, gains[it] and 0xFF) }
        send(0x0418, *(listOf(action, 0xFA, 0x06, id, name.size) + name + freqs.size + bands).toIntArray())
    }
    fun setEq(gains: List<Int>) = thread {
        gains.forEachIndexed { i, g -> state[130 + i] = g }
        val id = state[120]
        if (id == null) { pending = gains; writeEq(1, 0, gains) } else writeEq(2, id, gains)
    }
    private fun readEqList(p: List<Int>) {
        var i = 2
        repeat(p[1]) {
            val id = p[i + 3]; val n = p[i + 4]
            val name = String(p.subList(i + 5, i + 5 + n).map { it.toByte() }.toByteArray())
            var j = i + 5 + n
            val count = p[j++]
            if (name == "MyBudss") {
                state[120] = id
                for (b in 0 until minOf(count, 6)) state[130 + b] = p[j + b * 3 + 2].toByte().toInt()
            }
            i = j + count * 3
        }
    }
    private val wear = java.util.concurrent.ConcurrentHashMap<Int, Int>() // bit 0: out of the case
    private val reported: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Only the buds being used, plus the case while it is reporting. */
    fun summary(): String {
        if (reported.isEmpty()) return listOf(1 to "Left", 2 to "Right", 3 to "Case")
            .mapNotNull { (i, n) -> levels[i]?.let { "$n ${it.percent}%" } }.joinToString("  ·  ").ifEmpty { "Connecting…" }
        fun inUse(i: Int) = wear[i]?.let { it and 1 != 0 } ?: (i in reported && levels[i]?.charging != true)
        val shown = listOf(1 to "Left", 2 to "Right", 3 to "Case").filter { (i, _) -> if (i == 3) 3 in reported else inUse(i) }
        return shown.mapNotNull { (i, n) -> levels[i]?.let { "$n ${it.percent}%" + if (it.charging) " ⚡" else "" } }
            .joinToString("  ·  ").ifEmpty { "Buds in case" }
    }
    fun setNoise(mask: Int) = thread { send(0x0404, 1, 1, mask); Thread.sleep(700); readModes() }
    fun fitTest() = thread { state.remove(110); send(0x0405, 1) }
    private val uuids = listOf("0000079a-d102-11e1-9b23-00025b00a5a5",
        "00001107-d102-11e1-9b23-00025b00a5a5", "00001101-0000-1000-8000-00805f9b34fb")
    @Volatile private var running = false
    @Volatile private var socket: BluetoothSocket? = null
    private var worker: Thread? = null
    val levels = java.util.concurrent.ConcurrentHashMap<Int, Level>()

    @Volatile var noise = 0   // 1 off, 2 transparency, 4/8/16 ANC levels
    @Volatile var game: Boolean? = null
    private var seq = 0

    @Synchronized fun send(command: Int, vararg payload: Int) {
        runCatching { socket?.outputStream?.write(Protocol.frame(command, ++seq, *payload)) }
    }

    private fun readModes() {
        send(0x010C, 1, 1)
        send(0x010D, 6, 0x06, 0x1A, 0x1D, 0x1B, 0x11, 0x26)
        send(0x010F)
        send(0x012C)
        send(0x0122)
    }

    private fun toggle(action: String) = thread {
        if (action == "noise") send(0x0404, 1, 1, when (noise) { 1 -> 8; 2 -> 1; else -> 2 })
        else send(0x0403, 6, if (game == true) 0 else 1)
        Thread.sleep(1500) // the buds apply changes late, so read them back
        readModes()
    }

    private fun handle(f: Frame): Boolean {
        val p = f.payload
        val ok = p.firstOrNull() == 0
        val push = if (f.command == 0x0204) p.firstOrNull() else null
        if (p.size >= 2 && ((f.command == 0x8106 && ok) || push == 1)) {
            // 0% means unknown, so keep the last value
            val fresh = Protocol.battery(p).filterValues { it.percent in 1..100 }
            if (f.command == 0x8106) reported.retainAll(fresh.keys)
            reported.addAll(fresh.keys)
            levels.putAll(fresh)
        } else if (p.size >= 2 && ((f.command == 0x8109 && ok) || push == 2))
            p.drop(2).chunked(2).filter { it.size == 2 }.forEach { wear[it[0]] = it[1] }
        else if (f.command == 0x810C && ok && p.size >= 4) noise = p[3]
        else if (push == 3 && p.size >= 4 && p[1] == 1 && p[2] == 1) noise = p[3]
        else if (f.command == 0x810D && ok && p.size >= 2) {
            p.drop(2).chunked(2).filter { it.size == 2 }.forEach { state[it[0]] = it[1] }
            game = state[6]?.let { it == 1 }
        } else if (push == 5 && p.size >= 2) game = p[1] == 1
        else if (push == 4 && p.size >= 5) state[110] = if (p[2] == 1 && p[4] == 1) 1 else 0
        else if (f.command == 0x810F && ok && p.size >= 2) state[100] = p[1]
        else if (f.command == 0x812C && ok && p.size >= 2)
            p.drop(2).chunked(4).filter { it.size == 4 }.forEach { state[100 + it[3]] = it[2].toByte().toInt() }
        else if (f.command == 0x8108 && ok && p.size >= 2)
            keys = p.drop(2).chunked(4).filter { it.size == 4 }
        else if (f.command == 0x8122 && ok && p.size >= 2) runCatching { readEqList(p) }
        else if (f.command == 0x8418 && ok && p.size >= 2) {
            pending?.let { state[120] = p[1]; writeEq(2, p[1], it); pending = null }
        } else if (f.command == 0x0502 && p.isNotEmpty()) ring(p[0] == 5)
        else return false
        return true
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("buds", "Earbuds battery", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setSound(null, null) })
        startForeground(1, build(levels.isNotEmpty()), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        intent?.action?.let { if (it == "refresh") refreshNow() else toggle(it) }
        if (!running) {
            running = true
            worker = thread { loop() }
        }
        return START_NOT_STICKY
    }

    private fun loop() {
        var fails = 0
        while (running) {
            val adapter = getSystemService(BluetoothManager::class.java).adapter
            val buds = adapter.bondedDevices.firstOrNull { it.name?.contains("T310", true) == true }
            if (buds == null || !linked(buds)) { stopSelf(); return }
            var ok = false
            val last = store.getString("uuid", null)
            for (uuid in uuids.sortedByDescending { it == last }) {
                if (!running) break
                if (session(buds, UUID.fromString(uuid))) {
                    ok = true
                    store.edit().putString("uuid", uuid).apply()
                    break
                }
            }
            fails = if (ok) 0 else fails + 1 // never give up while the buds are linked
            refresh()
            try { Thread.sleep(if (fails < 3) 1_000 else 5_000) } catch (e: InterruptedException) { if (!running) return }
        }
    }

    /** Returns true if this channel delivered battery data. */
    private fun session(device: BluetoothDevice, uuid: UUID): Boolean {
        var got = false
        try {
            device.createRfcommSocketToServiceRecord(uuid).use { s ->
                socket = s
                s.connect()
                thread {
                    try {
                        // Handshake first: the buds may ignore a subscription without it
                        send(0x0100); Thread.sleep(200); send(0x0200); Thread.sleep(200)
                        send(0x0205, 4, 1, 2, 3, 4); Thread.sleep(200)
                        send(0x0201, 1); send(0x0201, 3); Thread.sleep(200)
                        var n = 0
                        while (running && s.isConnected) {
                            if (n % 10 == 0) { send(0x0106); send(0x0109); readModes(); send(0x0108) }
                            else { send(0x010C, 1, 1); send(0x010D, 1, 6) } // game mode is never pushed
                            n++
                            Thread.sleep(700)
                            if (!got && n >= 10) s.close()
                        }
                    } catch (e: Exception) { Log.d("Buds", "poll ended: $e") }
                }
                val input = DataInputStream(s.inputStream)
                while (running) {
                    val frame = Protocol.read(input) ?: continue
                    val before = "$levels$noise$state$game$keys$wear$reported"
                    val first = !got
                    if (frame.command == 0x0500) { // the buds ask for the time and may stall without an answer
                        val now = (System.currentTimeMillis() / 1000).toInt()
                        send(0x8500, 0, now and 255, now shr 8 and 255, now shr 16 and 255, now ushr 24)
                    }
                    if (!handle(frame)) continue
                    if (levels.isNotEmpty()) got = true
                    if (first || before != "$levels$noise$state$game$keys$wear$reported") {
                        levels.forEach { (i, l) -> store.edit().putInt("b$i", l.percent).apply() }
                        update(levels.isNotEmpty()); refresh()
                    }
                }
            }
        } catch (e: Exception) { Log.d("Buds", "$uuid: $e") }
        return got
    }

    private fun label(id: Int) = levels[id]?.let { "${it.percent}%" + if (it.charging) " ⚡" else "" } ?: "--"

    private fun build(connected: Boolean): Notification {
        val text = if (connected) summary() else "Connecting…"
        val builder = NotificationCompat.Builder(this, "buds")
            .setSmallIcon(R.drawable.ic_buds)
            .setContentTitle("Realme Buds T310")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            // Blank braille cell: invisible, but stops OxygenOS showing the title in the pill
            .setShortCriticalText("\u2800")
            .setRequestPromotedOngoing(connected && getSharedPreferences("ui", 0).getBoolean("live", true))
        if (connected) {
            val mode = when (noise) { 1 -> "Off"; 2 -> "Transparency"; 0 -> "--"; else -> "ANC" }
            builder.addAction(0, "Noise: $mode", button("noise", 1))
            builder.addAction(0, "Game: " + when (game) { true -> "On"; false -> "Off"; null -> "--" }, button("game", 2))
        }
        return builder.build()
    }

    private fun button(action: String, code: Int) = PendingIntent.getService(this, code,
        Intent(this, BudsService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private fun update(connected: Boolean) {
        if (running) getSystemService(NotificationManager::class.java).notify(1, build(connected))
    }

    override fun onDestroy() {
        running = false
        instance = null
        refresh()
        worker?.interrupt()
        runCatching { socket?.close() }
        super.onDestroy()
    }
}
