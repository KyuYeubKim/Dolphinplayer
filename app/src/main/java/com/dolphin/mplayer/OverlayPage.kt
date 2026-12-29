package com.dolphin.mplayer

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 첫 화면 위에 덮어 여는 두 화면 (0.96): 앱 고르기 · 차량 전체. 맨 윗줄(재생 앱 · 시각 · 설정)은 그대로 보이고,
 * 아래에는 늘 작은 플레이어(곡 이름 · 재생 · 다음)가 있어 닫지 않고도 음악을 멈추거나 넘길 수 있다.
 */
class OverlayPage(private val a: Activity, private val onPlay: () -> Unit, private val onNext: () -> Unit) {

    enum class Page { NONE, SOURCES, CAR }

    /** 앱 고르기의 버튼 하나 */
    class Entry(val label: String, val icon: Drawable?, val active: Boolean, val click: () -> Unit, val hold: () -> Unit)

    val pane: LinearLayout = a.findViewById(R.id.pagePane)
    var page = Page.NONE
        private set

    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    val miniCover = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundResource(R.drawable.bg_cover_big)
        clipToOutline = true
        setImageResource(R.drawable.ic_music)
    }
    private val miniTitle = text(19f, R.color.text, bold = true)
    private val miniArtist = text(14.5f, R.color.text_dim)
    private val miniPlay = button(R.drawable.ic_play, R.string.cd_play, R.drawable.bg_play) { onPlay() }
        .apply { imageTintList = android.content.res.ColorStateList.valueOf(0xFF06240F.toInt()) }
    private val mini = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(miniCover, LinearLayout.LayoutParams(dp(58), dp(58)))
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(miniTitle)
            addView(miniArtist)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10); marginEnd = dp(8) })
        addView(miniPlay, LinearLayout.LayoutParams(dp(68), dp(58)))
        addView(button(R.drawable.ic_next, R.string.cd_next, R.drawable.bg_ctrl_button) { onNext() },
            LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginStart = dp(8) })
    }

    fun setSong(title: CharSequence, artist: CharSequence) {
        miniTitle.text = title
        miniArtist.text = artist
        miniArtist.visibility = if (artist.isBlank()) View.GONE else View.VISIBLE
    }

    fun setPlaying(on: Boolean) = miniPlay.setImageResource(if (on) R.drawable.ic_pause else R.drawable.ic_play)

    fun close() {
        page = Page.NONE
        pane.visibility = View.GONE
        pane.removeAllViews()
    }

    private fun open(p: Page) {
        pane.removeAllViews()
        page = p
        pane.visibility = View.VISIBLE
    }

    fun showCar(full: View, onEdit: () -> Unit, onClose: () -> Unit) {
        open(Page.CAR)
        (full.parent as? LinearLayout)?.removeView(full)
        pane.addView(full, LinearLayout.LayoutParams(-1, 0, 1f))
        addMini()
        pane.addView(LinearLayout(a).apply {
            addView(wide(a.getString(R.string.car_home_edit)) { onEdit() }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(wide(a.getString(R.string.close)) { onClose() }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
    }

    fun showSources(sources: List<Entry>, shortcuts: List<Entry>, onOther: () -> Unit, onClose: () -> Unit) {
        open(Page.SOURCES)
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        body.addView(heading(R.string.page_sources))
        grid(body, sources, 3, 88, 44, 16.5f, weight = 1f)
        if (shortcuts.isNotEmpty()) {
            body.addView(heading(R.string.page_shortcuts).apply { setPadding(dp(2), dp(12), 0, dp(6)) })
            grid(body, shortcuts, 4, 72, 34, 13f, weight = 0f)
        }
        pane.addView(ScrollView(a).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        addMini()
        pane.addView(LinearLayout(a).apply {
            addView(wide(a.getString(R.string.page_sources_other)) { onOther() }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(wide(a.getString(R.string.close)) { onClose() }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
    }

    private fun addMini() {
        (mini.parent as? LinearLayout)?.removeView(mini)
        pane.addView(mini, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(10) })
    }

    private fun grid(parent: LinearLayout, list: List<Entry>, n: Int, minH: Int, iconDp: Int, size: Float, weight: Float) {
        list.chunked(n).forEachIndexed { r, part ->
            val row = LinearLayout(a).apply { minimumHeight = dp(minH) }
            for (i in 0 until n) {
                row.addView(part.getOrNull(i)?.let { tile(it, iconDp, size) } ?: View(a),
                    LinearLayout.LayoutParams(0, if (part.size > i) -1 else 0, 1f).apply { marginStart = if (i == 0) 0 else dp(8) })
            }
            parent.addView(row, LinearLayout.LayoutParams(-1, -2, weight).apply { topMargin = if (r > 0) dp(8) else 0 })
        }
    }

    private fun tile(e: Entry, iconDp: Int, size: Float) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(6), dp(4), dp(6))
        setBackgroundResource(if (e.active) R.drawable.bg_source_on else R.drawable.bg_ctrl_button)
        addView(ImageView(a).apply { setImageDrawable(e.icon); scaleType = ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)))
        addView(text(size, R.color.text).apply { text = e.label; gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        contentDescription = e.label
        setOnClickListener { e.click() }
        setOnLongClickListener { e.hold(); true }
    }

    private fun heading(res: Int) = text(15f, R.color.text, bold = true).apply { setText(res); gravity = Gravity.CENTER; setPadding(dp(2), 0, 0, dp(6)) }

    private fun wide(label: String, click: () -> Unit) = text(16f, R.color.text, bold = true).apply {
        text = label
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_home_button)
        setOnClickListener { click() }
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        textSize = size
        setTextColor(a.getColor(color))
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun button(icon: Int, desc: Int, bg: Int, click: () -> Unit) = ImageButton(a).apply {
        setImageResource(icon)
        setBackgroundResource(bg)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        contentDescription = a.getString(desc)
        setOnClickListener { click() }
    }
}
