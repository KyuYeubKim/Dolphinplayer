package com.dolphin.mplayer

import android.app.Activity
import android.app.AlertDialog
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * 첫 화면의 차량 버튼 (0.61, 0.96 에서 새 디자인) — DolphinControl 하단바에서 고른 기능을 두 가지로 보여 준다.
 *  · [home] 첫 화면: 사용자가 고른 큰 버튼 [HOME_MAX]개 (설정 → 첫 화면 차량 버튼)
 *  · [full] 차량 전체: 모든 기능을 열선 · 에어컨 · 창문-화면 묶음으로
 * 차량 제어·상태 읽기는 전부 DolphinControl 이 한다 (content://com.dolphin.control.car, 같은 서명 키 앱만 부를 수 있음).
 * D-Player 는 화면만 그리고, 누르면 DolphinControl 에 실행을 부탁한다. 썬쉐이드는 하단바처럼 길게 눌러야 실행
 * (창문은 0.71 부터 한 번 누르면 실행 — 사용자 요청). 첫 화면 버튼 칸을 좌우로 밀면 큰 앨범 이미지로 (onSwipe).
 * 화면에 보이는 동안만 DolphinControl 이 차 상태를 자주 읽도록 watch 를 보낸다 (60초마다 갱신, 끊기면 DC 가 90초 뒤 스스로 해제).
 */
class CarPanel(private val a: Activity, private val onUnavailable: () -> Unit, private val onSwipe: () -> Unit) {

    companion object {
        const val DC_PKG = "com.dolphin.control"
        private const val AUTHORITY = "com.dolphin.control.car"
        private val URI: Uri by lazy { Uri.parse("content://$AUTHORITY/state") }
        private const val PREF = "car_panel"
        private const val PREF_HOME = "car_home"
        /** 첫 화면에 두는 버튼 수 (3칸 × 2줄) */
        const val HOME_MAX = 6
        private val HOME_DEFAULT = listOf("BREEZE", "SEAT_DRIVER", "STEERING", "VENT", "GENTLE_DEFROST", "BRIGHT_LOW")

        /** 첫 화면 버튼: 고른 것 → 모자라면 하단바 순서대로 채움 (고른 적이 있으면 고른 만큼만) */
        fun homeKeys(saved: List<String>?, available: List<String>): List<String> {
            val picked = (saved ?: HOME_DEFAULT).filter { it in available }.distinct().take(HOME_MAX)
            if (saved != null && picked.isNotEmpty()) return picked
            return (picked + available.filter { it !in picked && !it.startsWith("SUNSHADE") }).take(HOME_MAX)
        }

        private fun savedHome(c: Context): List<String>? =
            c.getSharedPreferences("player", Context.MODE_PRIVATE).getString(PREF_HOME, null)?.split(',')?.filter { it.isNotBlank() }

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

    private val homeGrid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val fullList = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    /** 첫 화면의 큰 버튼 칸 (남는 높이를 채우고, 모자라면 세로로 넘김) */
    val home: ScrollView = SwipeScrollView(a, onSwipe).apply { isFillViewport = true; addView(homeGrid) }
    /** 차량 전체 화면 */
    val full: ScrollView = ScrollView(a).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(fullList)
    }

    private var shown = false
    private var structure = ""
    private var items: List<Bundle> = emptyList()
    private val tiles = ArrayList<Tile>()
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

    private fun render(b: Bundle, list: List<Bundle>) {
        items = list
        val columns = b.getStringArray("columns") ?: arrayOf("HEAT", "WINDOW", "AIR")
        val titles = b.getStringArray("columnTitles")
        val colors = b.getIntArray("columnColors")
        val keys = list.map { it.getString("key").orEmpty() }
        val homeKeys = homeKeys(savedHome(a), keys)
        val sig = columns.joinToString(",") + "|" + keys.joinToString(",") + "|" + homeKeys.joinToString(",")
        if (sig != structure) {
            // 고른 기능이 바뀌었을 때만 새로 짓는다 (상태만 바뀌면 그 자리에서 고쳐 길게 누르는 중에도 끊기지 않게)
            structure = sig
            tiles.clear()
            dcContext = runCatching { a.createPackageContext(DC_PKG, 0) }.getOrNull()
            homeGrid.removeAllViews()
            rows(homeGrid, homeKeys.mapNotNull { k -> list.firstOrNull { it.getString("key") == k } }, 3, big = true)
            fullList.removeAllViews()
            // 열선 → 에어컨 → 창문-화면 (창문 · 화면은 한 묶음, 0.94 사용자 요청). 모르는 분류는 뒤에
            fun of(cat: String) = list.filter { it.getString("category") == cat }
            val rest = columns.filter { it !in setOf("HEAT", "AIR", "WINDOW", "DISPLAY") }.map { listOf(it) }
            (listOf(listOf("HEAT"), listOf("AIR"), listOf("WINDOW", "DISPLAY")) + rest).forEach { group ->
                val cats = group.filter { of(it).isNotEmpty() }
                if (cats.isEmpty()) return@forEach
                fullList.addView(TextView(a).apply {
                    text = cats.joinToString("-") { titles?.getOrNull(columns.indexOf(it)) ?: it }
                    setTextColor(colors?.getOrNull(columns.indexOf(cats[0])) ?: 0xFF6FB2FF.toInt())
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    includeFontPadding = false
                    gravity = Gravity.CENTER // 왼쪽 위에 떠 있는 돌핀 아이콘에 가리지 않게
                    setPadding(dp(2), dp(if (fullList.childCount == 0) 0 else 10), 0, dp(6))
                })
                rows(fullList, cats.flatMap { of(it) }, 4, big = false)
            }
        }
        val byKey = list.associateBy { it.getString("key") }
        tiles.forEach { t -> byKey[t.key]?.let { t.update(it) } }
    }

    /** 한 줄에 n 개씩. 줄 높이는 남는 자리를 똑같이 나눠 가짐 */
    private fun rows(parent: LinearLayout, list: List<Bundle>, n: Int, big: Boolean) {
        list.chunked(n).forEachIndexed { r, part ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until n) {
                val v = part.getOrNull(i)?.let { item ->
                    Tile(item.getString("key").orEmpty(), item.getString("category").orEmpty(), big).also { tiles.add(it) }.view
                } ?: View(a)
                row.addView(v, LinearLayout.LayoutParams(0, if (part.size > i) -1 else 0, 1f).apply { marginStart = if (i == 0) 0 else dp(8) }) // 빈칸은 높이 0 (줄을 늘리지 않게)
            }
            row.minimumHeight = dp(if (big) 76 else 60)
            parent.addView(row, LinearLayout.LayoutParams(-1, -2, 1f).apply {
                topMargin = if (r > 0) dp(8) else 0
            })
        }
    }

    /** 설정: 첫 화면에 둘 버튼 고르기 (고른 순서대로, 최대 [HOME_MAX]개). 기능 목록은 DolphinControl 하단바에서 고른 것 */
    fun editHome() {
        io.execute {
            val list = runCatching { call("list", null, null)?.getParcelableArrayList<Bundle>("items") }.getOrNull()
            main.post {
                if (a.isFinishing) return@post
                if (list.isNullOrEmpty()) return@post toast(a.getString(R.string.car_no_dc))
                val keys = list.map { it.getString("key").orEmpty() }
                val names = list.map { SHORT[it.getString("key")] ?: it.getString("label").orEmpty() }
                val chosen = ArrayList(homeKeys(savedHome(a), keys))
                val checked = BooleanArray(keys.size) { keys[it] in chosen }
                lateinit var dlg: AlertDialog
                dlg = AlertDialog.Builder(a)
                    .setTitle(a.getString(R.string.car_home_title, HOME_MAX))
                    .setMultiChoiceItems(names.toTypedArray(), checked) { _, which, on ->
                        if (on && chosen.size >= HOME_MAX) {
                            checked[which] = false
                            dlg.listView.setItemChecked(which, false)
                            toast(a.getString(R.string.car_home_max, HOME_MAX))
                        } else if (on) chosen.add(keys[which]) else chosen.remove(keys[which])
                    }
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        a.getSharedPreferences("player", Context.MODE_PRIVATE).edit().apply {
                            if (chosen.isEmpty()) remove(PREF_HOME) else putString(PREF_HOME, chosen.joinToString(","))
                        }.apply()
                        if (shown) load()
                    }
                    .setNegativeButton(R.string.close, null)
                    .create()
                dlg.show()
            }
        }
    }

    /** 켜졌을 때 버튼을 칠하는 색 (흰 글자가 잘 보이게 DolphinControl 색보다 진하게) */
    private fun fillOf(key: String, category: String, color: Int): Int = when {
        key == "RECIRC" -> 0xFF1E8E55.toInt()
        color == 0xFFFF5A48.toInt() -> 0xFFD13B2A.toInt() // 열선 2단
        category == "HEAT" -> 0xFFC8561B.toInt()
        category == "DISPLAY" -> 0xFFE0AC2B.toInt()
        else -> 0xFF2474CB.toInt()
    }

    /** 아이콘 위 · 이름 아래. 켜지면 버튼 전체를 색으로 칠함 (0.96) */
    private inner class Tile(val key: String, private val category: String, big: Boolean) {
        private val icon = ImageView(a)
        // 항상 한 줄 (0.94) — 넘치면 글자를 조금 줄임
        private val label = TextView(a).apply {
            maxLines = 1
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.DEFAULT_BOLD
            setAutoSizeTextTypeUniformWithConfiguration(sp(9f), sp(if (big) 18f else 15.5f), 1, TypedValue.COMPLEX_UNIT_PX)
        }
        private var iconRes = 0
        private var name = ""
        private var longPress = false

        val view = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(5), dp(5), dp(5))
            val s = dp(if (big) 40 else 30)
            addView(icon, LinearLayout.LayoutParams(s, s))
            addView(label, LinearLayout.LayoutParams(-1, sp(if (big) 25f else 21f)).apply { topMargin = dp(if (big) 4 else 2) })
            foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null,
                GradientDrawable().apply { cornerRadius = dp(13).toFloat(); setColor(0xFFFFFFFF.toInt()) })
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
            // DolphinControl 은 창문 칸 전체를 길게 누르게 하지만, 여기서는 썬쉐이드만 (창문은 한 번 누름, 0.71)
            longPress = b.getBoolean("longPress") && key.startsWith("SUNSHADE")
            val on = b.getBoolean("on")
            val state = b.getString("state").orEmpty()
            val short = SHORT[key] ?: name
            label.text = when {
                key == "RECIRC" -> a.getString(if (on) R.string.car_recirc_in else R.string.car_recirc_out)
                on && key.startsWith("SEAT_") -> "$short $state" // 1단 · 2단
                else -> short
            }
            view.contentDescription = "$name $state"
            val fill = if (on) fillOf(key, category, b.getInt("color")) else a.getColor(R.color.tile)
            view.background = GradientDrawable().apply { cornerRadius = dp(13).toFloat(); setColor(fill) }
            val dark = on && category == "DISPLAY"
            label.setTextColor(if (dark) 0xFF1D1600.toInt() else 0xFFF1F3F6.toInt())
            val res = b.getInt("icon")
            if (res != iconRes) {
                iconRes = res
                icon.setImageDrawable(loadIcon(res))
            }
            icon.imageTintList = when {
                b.getBoolean("colorIcon") && !on -> null
                else -> ColorStateList.valueOf(if (dark) 0xFF1D1600.toInt() else if (on) 0xFFFFFFFF.toInt() else 0xFFC6CED9.toInt())
            }
        }
    }

    private fun loadIcon(res: Int): Drawable =
        runCatching { dcContext?.getDrawable(res)?.mutate() }.getOrNull() ?: ColorDrawable(0)
}
