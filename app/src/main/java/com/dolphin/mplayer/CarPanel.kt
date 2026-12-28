package com.dolphin.mplayer

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * 재생 중 차량 제어 패널 (0.61) — 음악이 재생 중일 때 앨범 이미지 자리에 DolphinControl 하단바에서 고른 기능을 보여 준다.
 * 차량 제어·상태 읽기는 전부 DolphinControl 이 한다 (content://com.dolphin.control.car, 같은 서명 키 앱만 부를 수 있음).
 * D-Player 는 화면만 그리고, 누르면 DolphinControl 에 실행을 부탁한다. 썬쉐이드는 하단바처럼 길게 눌러야 실행
 * (창문은 0.71 부터 한 번 누르면 실행 — 사용자 요청). 패널을 좌우로 밀면 앨범 이미지로 (onSwipe).
 * 패널이 보이는 동안만 DolphinControl 이 차 상태를 자주 읽도록 watch 를 보낸다 (60초마다 갱신, 끊기면 DC 가 90초 뒤 스스로 해제).
 */
class CarPanel(private val a: Activity, private val onUnavailable: () -> Unit, private val onSwipe: () -> Unit) {

    companion object {
        const val DC_PKG = "com.dolphin.control"
        private const val AUTHORITY = "com.dolphin.control.car"
        private val URI: Uri = Uri.parse("content://$AUTHORITY/state")
        private const val PREF = "car_panel"

        /** 좁은 칸에서도 모두 한 줄로 보이게 줄인 이름 (0.94, 사용자가 정함). 없는 기능은 DolphinControl 이름 그대로 */
        private val SHORT = mapOf(
            "SEAT_DRIVER" to "운전열선",
            "SEAT_PASSENGER" to "조수열선",
            "STEERING" to "핸들열선",
            "REAR_DEFROST" to "뒷열선",
            "ALL_UP" to "창문올림",
            "ALL_DOWN" to "창문내림",
            "SUNSHADE_OPEN" to "쉐이드열기",
            "SUNSHADE_CLOSE" to "쉐이드닫기",
            "BRIGHT_HIGH" to "화면 90%",
            "BRIGHT_LOW" to "화면 40%",
        )

        fun isEnabled(c: Context) = c.getSharedPreferences("player", Context.MODE_PRIVATE).getBoolean(PREF, false)
        fun setEnabled(c: Context, on: Boolean) =
            c.getSharedPreferences("player", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply()

        /** 설치된 DolphinControl 이 제어 통로를 가지고 있는지 (1.118~) */
        fun supported(c: Context) =
            runCatching { c.packageManager.resolveContentProvider(AUTHORITY, 0) != null }.getOrDefault(false)

        /** 진단 로그 한 줄 (차량은 건드리지 않음) */
        fun describe(c: Context) = "차량 제어 패널: 설정=${if (isEnabled(c)) "켜짐" else "꺼짐"} · " +
            "DolphinControl 통로=${if (supported(c)) "있음" else "없음 (DolphinControl 미설치 또는 예전 버전)"}"
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, a.resources.displayMetrics).let { Math.round(it) }

    private val columnsRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
    val view: ScrollView = SwipeScrollView(a, onSwipe).apply {
        addView(columnsRow)
        addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) post { fitRows() } }
    }

    private var shown = false
    private var structure = ""
    private val tiles = HashMap<String, Tile>()
    private var dcContext: Context? = null

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 150)
        }
    }
    private val reload = Runnable { load() }
    private val renew = object : Runnable {
        override fun run() {
            if (!shown) return
            io.execute { call("watch", null, Bundle().apply { putBoolean("on", true) }) }
            main.postDelayed(this, 60_000)
        }
    }

    fun show() {
        if (shown) return
        shown = true
        runCatching { a.contentResolver.registerContentObserver(URI, false, observer) }
        renew.run()
        load()
    }

    fun hide() {
        if (!shown) return
        shown = false
        main.removeCallbacks(renew)
        main.removeCallbacks(reload)
        runCatching { a.contentResolver.unregisterContentObserver(observer) }
        io.execute { call("watch", null, Bundle().apply { putBoolean("on", false) }) }
    }

    private fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        runCatching { a.contentResolver.call(URI, method, arg, extras) }.getOrNull()

    private fun load() {
        io.execute {
            val b = call("list", null, null)
            main.post {
                if (!shown) return@post
                val items = b?.let { runCatching { it.getParcelableArrayList<Bundle>("items") }.getOrNull() }
                if (b == null || b.getInt("api") < 1 || items.isNullOrEmpty()) onUnavailable() else render(b, items)
            }
        }
    }

    private fun run(key: String, label: String) {
        io.execute {
            val r = call("run", key, null)
            main.post {
                when {
                    r == null -> toast(a.getString(R.string.car_no_dc))
                    !r.getBoolean("ok") -> toast(r.getString("error")?.let { a.getString(R.string.car_failed_why, label, it) }
                        ?: a.getString(R.string.car_failed, label))
                }
                if (shown) load()
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(a, msg, Toast.LENGTH_SHORT).show()

    // ---- 화면 ----

    private fun render(b: Bundle, items: List<Bundle>) {
        val columns = b.getStringArray("columns") ?: arrayOf("HEAT", "WINDOW", "AIR")
        val titles = b.getStringArray("columnTitles")
        val colors = b.getIntArray("columnColors")
        val sig = columns.joinToString(",") + "|" + items.joinToString(",") { it.getString("key").orEmpty() }
        if (sig != structure) {
            // 고른 기능이 바뀌었을 때만 새로 짓는다 (상태만 바뀌면 그 자리에서 고쳐 길게 누르는 중에도 끊기지 않게)
            structure = sig
            tiles.clear()
            columnsRow.removeAllViews()
            dcContext = runCatching { a.createPackageContext(DC_PKG, 0) }.getOrNull()
            fun accentOf(cat: String?) = colors?.getOrNull(columns.indexOf(cat)) ?: 0xFF6FB2FF.toInt()
            fun has(cat: String) = items.any { it.getString("category") == cat }
            // 창문 · 화면은 한 열로 묶음 (0.94, 사용자 요청). 버튼 색은 각자 색 그대로
            columns.filter(::has).filterNot { it == "DISPLAY" && has("WINDOW") && "WINDOW" in columns }.forEach { cat ->
                val cats = if (cat == "WINDOW" && "DISPLAY" in columns && has("DISPLAY")) listOf(cat, "DISPLAY") else listOf(cat)
                val inCat = cats.flatMap { c -> items.filter { it.getString("category") == c } }
                // 에어컨은 4개가 넘으면 두 열로 (0.95, 사용자 요청) — 제목은 첫 열에만
                val parts = if (cat == "AIR") inCat.chunked(4) else listOf(inCat)
                parts.forEachIndexed { n, part ->
                    val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                    col.addView(TextView(a).apply {
                        text = if (n > 0) "" else cats.joinToString("-") { titles?.getOrNull(columns.indexOf(it)) ?: it }
                        setTextColor(accentOf(cat))
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(4), 0, 0, dp(6))
                    })
                    part.forEach { item ->
                        val t = Tile(item.getString("key").orEmpty(), accentOf(item.getString("category")))
                        tiles[t.key] = t
                        col.addView(t.view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    }
                    columnsRow.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginStart = if (columnsRow.childCount == 0) 0 else dp(8)
                    })
                }
            }
        }
        items.forEach { tiles[it.getString("key")]?.update(it) }
        view.post { fitRows() }
    }

    /** 가장 긴 열이 스크롤 없이 다 보이게 간격(8→4dp), 그래도 안 되면 버튼 높이(56→48dp)를 줄인다 (0.95). 모든 열이 같은 값이라 줄이 맞는다 */
    private fun fitRows() {
        val cols = (0 until columnsRow.childCount).map { columnsRow.getChildAt(it) as LinearLayout }
        val rows = cols.maxOfOrNull { it.childCount - 1 } ?: return
        if (rows < 1 || view.height == 0) return
        val avail = view.height - cols.maxOf { it.getChildAt(0).height }
        var gap = dp(8)
        var h = dp(56)
        if (rows > 1 && rows * h + (rows - 1) * gap > avail) {
            gap = ((avail - rows * h) / (rows - 1)).coerceIn(dp(4), dp(8))
            h = ((avail - (rows - 1) * gap) / rows).coerceIn(dp(48), dp(56))
        }
        val padV = ((h - sp(19f) - dp(23)) / 2).coerceIn(0, dp(7))
        cols.forEach { col ->
            for (i in 1 until col.childCount) {
                val v = col.getChildAt(i)
                val m = if (i == col.childCount - 1) 0 else gap
                val lp = v.layoutParams as LinearLayout.LayoutParams
                if (v.minimumHeight != h || v.paddingTop != padV) {
                    v.minimumHeight = h
                    v.setPadding(dp(7), padV, dp(7), padV)
                }
                if (lp.bottomMargin != m) {
                    lp.bottomMargin = m
                    v.layoutParams = lp
                }
            }
        }
    }

    /** 아이콘 상자 + 이름 + 상태 (DolphinControl 펼친 하단바 타일과 같은 모양) */
    private inner class Tile(val key: String, private val columnColor: Int) {
        private val iconBox = FrameLayout(a)
        private val icon = ImageView(a)
        // 항상 한 줄 (0.94) — 칸 높이가 모두 같게. 그래도 넘치면 글자를 조금 줄임
        private val label = TextView(a).apply {
            setTextColor(0xFFDCE4EE.toInt())
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setAutoSizeTextTypeUniformWithConfiguration(sp(8f), sp(11.5f), 1, TypedValue.COMPLEX_UNIT_PX)
        }
        private val state = TextView(a).apply {
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(9, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        private var iconRes = 0
        private var name = ""
        private var longPress = false

        val view = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(7), dp(7), dp(7), dp(7))
            iconBox.addView(icon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            addView(iconBox, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(label, LinearLayout.LayoutParams(-1, sp(19f)))
                addView(state, LinearLayout.LayoutParams(-1, dp(23)))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
            foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null,
                GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xFFFFFFFF.toInt()) })
            isHapticFeedbackEnabled = true
            setOnClickListener {
                if (longPress) toast(a.getString(R.string.car_hold, name))
                else {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    run(key, name)
                }
            }
            setOnLongClickListener {
                if (!longPress) return@setOnLongClickListener false
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                run(key, name)
                true
            }
        }

        fun update(b: Bundle) {
            name = b.getString("label").orEmpty()
            // DolphinControl 은 창문 칸 전체를 길게 누르게 하지만, 패널에서는 썬쉐이드만 (창문은 한 번 누름, 0.71)
            longPress = b.getBoolean("longPress") && key.startsWith("SUNSHADE")
            val on = b.getBoolean("on")
            val momentary = b.getBoolean("momentary")
            val accent = if (on) b.getInt("color", columnColor) else columnColor
            label.text = SHORT[key] ?: name
            state.text = b.getString("state").orEmpty()
            view.contentDescription = name + " " + state.text
            view.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                if (on) {
                    setColor((accent and 0x00FFFFFF) or 0x40000000)
                    setStroke(dp(2), accent)
                } else {
                    setColor(0xFF16233A.toInt())
                    setStroke(dp(1), 0xFF2C4466.toInt())
                }
            }
            iconBox.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (on) (accent and 0x00FFFFFF) or 0x55000000 else 0xFF22324A.toInt())
            }
            val res = b.getInt("icon")
            if (res != iconRes) {
                iconRes = res
                icon.setImageDrawable(loadIcon(res))
            }
            icon.imageTintList = if (b.getBoolean("colorIcon")) null
            else ColorStateList.valueOf(if (on) accent else if (momentary) 0xFF6FB2FF.toInt() else 0xFFDCE4EE.toInt())
            state.setTextColor(if (on) accent else if (momentary) 0xFFEEF3F8.toInt() else 0xFF8E99A8.toInt())
        }
    }

    private fun loadIcon(res: Int): Drawable =
        runCatching { dcContext?.getDrawable(res)?.mutate() }.getOrNull() ?: ColorDrawable(0)
}
