package com.example.budsalert

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.*
import android.widget.*

class MainActivity : Activity() {
    private val binds = mutableListOf<(BudsService?) -> Unit>()
    private lateinit var page: LinearLayout
    private var current = "Home"
    private val prefs by lazy { getSharedPreferences("ui", 0) }
    private val buds get() = BudsService.instance
    private val Int.dp get() = (this * Fx.d).toInt()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Fx.d = resources.displayMetrics.density
        Fx.accent = prefs.getInt("accent", Fx.accent)
        Fx.neighbor = prefs.getBoolean("neighbor", true)
        Fx.contour = prefs.getBoolean("contour", true)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12.dp, 16.dp, 12.dp, 48.dp) }
        scroll = ScrollView(this).apply { addView(page) }
        hint = text("", 13f).apply { gravity = Gravity.CENTER; alpha = 0f }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); fitsSystemWindows = true
            addView(hint, FrameLayout.LayoutParams(-1, 56.dp)); addView(scroll)
        })
        render()
        val perms = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        if (perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(perms, 1)
    }

    // One place sees every touch, so the light follows swipes and scrolling and stops on lift
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        Fx.x = e.rawX; Fx.y = e.rawY
        Fx.a = if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) 0f else 1f
        redraw(page)
        pull(e)
        return super.dispatchTouchEvent(e)
    }
    private lateinit var scroll: ScrollView
    private lateinit var hint: TextView
    private var startY = -1f
    private var startX = 0f
    // Drag down from the top of the home page to refresh, like a web page
    private fun pull(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = if (current == "Home" && scroll.scrollY == 0) e.rawY else -1f
                startX = e.rawX
            }
            MotionEvent.ACTION_MOVE -> if (startY >= 0) {
                val dy = e.rawY - startY
                if (dy > kotlin.math.abs(e.rawX - startX) && scroll.scrollY == 0) {
                    scroll.translationY = minOf(dy / 2, 80.dp.toFloat())
                    hint.alpha = scroll.translationY / 56.dp
                    hint.text = if (dy > 120.dp) "Release to refresh" else "Pull to refresh"
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (scroll.translationY > 0) {
                    if (e.actionMasked == MotionEvent.ACTION_UP && e.rawY - startY > 120.dp) {
                        hint.text = "Refreshing…"; connect(); buds?.refreshNow()
                    }
                    scroll.animate().translationY(0f).setStartDelay(250).setDuration(200).start()
                    hint.animate().alpha(0f).setStartDelay(250).setDuration(200).start()
                }
                startY = -1f
            }
        }
    }
    private fun redraw(v: View) {
        v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) redraw(v.getChildAt(i))
    }

    override fun onResume() { super.onResume(); BudsService.onChange = { refresh() }; connect(); refresh() }
    override fun onPause() { BudsService.onChange = null; super.onPause() }
    override fun onRequestPermissionsResult(code: Int, p: Array<String>, r: IntArray) = connect()
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (current == "Home") finish() else open("Home") }

    private fun connect() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
            startForegroundService(Intent(this, BudsService::class.java))
    }
    private fun refresh() = binds.forEach { it(buds) }
    private fun open(name: String) { current = name; render() }

    private fun text(value: String, size: Float = 14f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(Color.WHITE); setPadding(8.dp, 6.dp, 8.dp, 6.dp)
    }

    private fun card(title: String, fill: (LinearLayout) -> Unit) {
        val c = Panel(this, true).apply { orientation = LinearLayout.VERTICAL; setPadding(10.dp, 12.dp, 10.dp, 12.dp) }
        c.addView(text(title, 15f))
        fill(c)
        page.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14.dp })
    }

    private fun row(parent: LinearLayout, title: String, sub: ((BudsService?) -> String)? = null,
                    end: View = text("›", 20f), tap: () -> Unit) {
        val r = Panel(this, false).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(14.dp, 8.dp, 10.dp, 8.dp); minimumHeight = 56.dp
            setOnClickListener { tap() }
        }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(text(title))
        if (sub != null) {
            val s = text("", 12f).apply { setTextColor(0xFF8D919E.toInt()); setPadding(8.dp, 0, 8.dp, 4.dp) }
            words.addView(s)
            binds += { s.text = sub(it) }
        }
        r.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(end)
        parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp })
    }

    private fun toggle(parent: LinearLayout, title: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val t = Toggle(this)
        t.layoutParams = LinearLayout.LayoutParams(60.dp, 40.dp)
        row(parent, title, null, t) { val v = !t.on; t.on = v; set(v) }
        binds += { t.on = get() }
    }
    private fun feature(parent: LinearLayout, title: String, key: Int) =
        toggle(parent, title, { buds?.state?.get(key) == 1 }) { buds?.set(key, if (it) 1 else 0) }
    private fun setting(parent: LinearLayout, title: String, key: String, after: (Boolean) -> Unit) =
        toggle(parent, title, { prefs.getBoolean(key, true) }) { prefs.edit().putBoolean(key, it).apply(); after(it) }

    private fun choices(options: List<Pair<String, Int>>, get: () -> Int?, set: (Int) -> Unit) = card(current) { c ->
        options.forEach { (name, v) ->
            val tick = text("", 18f)
            row(c, name, null, tick) { set(v); tick.postDelayed({ refresh() }, 100) }
            binds += { tick.text = if (get() == v) "✓" else "" }
        }
    }

    private val levels = listOf("Light" to 4, "Medium" to 16, "Max" to 8)
    private val modes = listOf("Serenade" to 2, "Original sound" to 0, "Clear Bass" to 3, "Deep Bass" to 1)

    private fun render() {
        binds.clear(); page.removeAllViews()
        if (current == "Home") home() else {
            val back = Panel(this, false).apply { setPadding(12.dp, 2.dp, 12.dp, 2.dp); setOnClickListener { open("Home") } }
            back.addView(text("←", 20f))
            page.addView(back, LinearLayout.LayoutParams(-2, -2))
            when (current) {
                "Cancellation level" -> choices(levels, { buds?.noise }) { buds?.setNoise(it) }
                "EQ mode" -> {
                    choices(modes, { buds?.state?.get(100) }) { buds?.set(100, it) }
                    card("Custom equalizer  (+6 to -6 dB)") { c ->
                        val eq = Eq(this) { buds?.setEq(it) }
                        c.addView(eq, LinearLayout.LayoutParams(-1, 240.dp))
                        binds += { s -> eq.show((0..5).map { s?.state?.get(130 + it) ?: 0 }) }
                        row(c, "Reset") { val flat = List(6) { 0 }; eq.show(flat); buds?.setEq(flat) }
                    }
                }
                "Button settings" -> listOf(1 to "Left", 2 to "Right").forEach { (bud, side) ->
                    card("$side earbud") { c ->
                        gesture(c, "Double-tap", bud, 2); gesture(c, "Triple-tap", bud, 3); gesture(c, "Touch and hold", bud, 4)
                    }
                }
                else -> more()
            }
        }
        refresh()
    }

    private fun home() {
        page.addView(text("MyBudss", 20f))
        page.addView(ImageView(this).apply { setImageResource(R.drawable.ic_buds) },
            LinearLayout.LayoutParams(-1, 112.dp).apply { topMargin = 16.dp })
        val battery = text("", 14f).apply { gravity = Gravity.CENTER }
        page.addView(battery)
        binds += { s ->
            fun v(i: Int) = s?.levels?.get(i)?.let { "${it.percent}%" } ?: "--"
            battery.text = "realme Buds T310\n" + (s?.summary() ?: "Not connected")
        }
        card("Noise control") { c ->
            val line = LinearLayout(this)
            listOf(Triple("◉", "Noise\ncancellation", 8), Triple("○", "Off", 1), Triple("◌", "Transparency", 2)).forEach { (icon, name, v) ->
                val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                val dot = Panel(this, false).apply { gravity = Gravity.CENTER; setOnClickListener { buds?.setNoise(v) } }
                dot.addView(text(icon, 20f))
                cell.addView(dot, LinearLayout.LayoutParams(56.dp, 56.dp))
                cell.addView(text(name, 12f).apply { gravity = Gravity.CENTER })
                line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                binds += { s -> dot.selectedFill = s != null && (if (s.noise == 4 || s.noise == 16) 8 else s.noise) == v }
            }
            c.addView(line)
            row(c, "Cancellation level", { s -> levels.firstOrNull { it.second == s?.noise }?.first ?: "--" }) { open("Cancellation level") }
            feature(c, "Wind noise reduction", 0x1A)
        }
        card("Sound effects") { c ->
            feature(c, "Dynamic audio", 0x1D)
            listOf("Low", "Med", "High").forEachIndexed { i, name ->
                val box = Panel(this, false).apply { orientation = LinearLayout.VERTICAL; setPadding(14.dp, 6.dp, 14.dp, 6.dp) }
                val bar = Comet(this) { buds?.set(101 + i, it) }
                box.addView(text("$name freq"))
                box.addView(bar, LinearLayout.LayoutParams(-1, 48.dp))
                c.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp })
                binds += { s -> bar.value = s?.state?.get(101 + i) ?: 0 }
            }
            row(c, "EQ mode", { s -> modes.firstOrNull { it.second == s?.state?.get(100) }?.first ?: "--" }) { open("EQ mode") }
            feature(c, "Spatial audio", 0x1B)
            feature(c, "Volume enhancer", 111)
        }
        card("Other") { c ->
            feature(c, "Dual-device connection", 0x11)
            feature(c, "Game mode", 6)
            row(c, "Earbud fit test", { s ->
                when (s?.state?.get(110)) { 1 -> "Good seal"; 0 -> "Adjust ear tips"; else -> "Wear both, then tap" }
            }) { buds?.fitTest() }
            row(c, "Button settings") { open("Button settings") }
            row(c, "More") { open("More") }
        }
    }

    private fun more() {
        card("More") { c ->
            feature(c, "Find my phone", 0x26)
            setting(c, "Live alert", "live") { buds?.repost() }
        }
        card("Glow effects") { c ->
            setting(c, "Neighbor glow", "neighbor") { Fx.neighbor = it }
            setting(c, "Contour glow", "contour") { Fx.contour = it }
        }
        card("Accent color") { c ->
            val wheel = Wheel(this) { Fx.accent = it; prefs.edit().putInt("accent", it).apply(); redraw(page) }
            c.addView(wheel, LinearLayout.LayoutParams(200.dp, 200.dp).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
    }

    private fun gesture(parent: LinearLayout, title: String, bud: Int, act: Int) {
        val options = if (act == 4) listOf(0 to "None", 8 to "Switch noise control modes", 3 to "Voice assistant", 17 to "Game mode")
            else listOf(0 to "None", 1 to "Play/Pause", 5 to "Previous track", 6 to "Next track",
                11 to "Volume up", 12 to "Volume down", 3 to "Voice assistant")
        row(parent, title, { s ->
            val fn = s?.keys?.firstOrNull { it[0] == bud && it[1] == 1 && it[2] == act }?.get(3)
            options.firstOrNull { it.first == fn }?.second ?: "--"
        }) {
            android.app.AlertDialog.Builder(this).setTitle(title)
                .setItems(options.map { it.second }.toTypedArray()) { _, i -> buds?.setKey(bud, act, options[i].first) }.show()
        }
    }
}
