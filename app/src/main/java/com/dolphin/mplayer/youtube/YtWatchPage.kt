package com.dolphin.mplayer.youtube

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.dolphin.mplayer.ImageLoader
import com.dolphin.mplayer.R
import com.dolphin.mplayer.VideoThumbView
import org.json.JSONObject

/**
 * YouTube 영상 화면을 YouTube 앱처럼 (0.92).
 * 0.91 까지는 영상만 화면 가득 나오고, 끝나면 멈췄고, 관련 영상이 없었다.
 *  - 위(또는 왼쪽): 영상 → 아래 제목 · 조회수 · 올린 때 · 채널(구독자) · 자동재생 켬/끔
 *  - 옆(넓은 화면) 또는 아래(좁은 화면): '다음 동영상' 목록 (약 60개, YtEngine.related)
 *  - 영상이 끝나면 '5초 뒤 다음 동영상' (취소 · 바로 재생), 자동재생을 끄면 다시 보기만
 *  - 전체 화면 버튼: 영상만 화면 가득 (0.91 까지의 모습)
 */
class YtWatchPage(private val a: Activity, player: View) {

    private val density = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val images = ImageLoader(a)

    val root = FrameLayout(a).apply { setBackgroundColor(BG) }
    private val page = LinearLayout(a)
    private val left = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val playerBox = FrameLayout(a).apply { setBackgroundColor(Color.BLACK) }
    private val info = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(8)) }
    private val title = text(19f, TEXT, 2).apply { typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
    private val meta = text(14f, SUB, 1).apply { setPadding(0, dp(4), 0, 0) }
    private val avatar = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
        }
        clipToOutline = true
        setBackgroundColor(0xFF3F3F3F.toInt())
    }
    private val channel = text(16f, TEXT, 1)
    private val subs = text(13f, SUB, 1)
    private val autoplay = text(15f, TEXT, 1).apply {
        setBackgroundResource(R.drawable.bg_yt_chip)
        gravity = Gravity.CENTER
        setPadding(dp(16), 0, dp(16), 0)
    }
    private val list = ListView(a).apply {
        divider = null
        setSelector(android.R.color.transparent)
        isVerticalScrollBarEnabled = false
    }
    private val listHeader = text(17f, TEXT, 1).apply {
        setPadding(dp(14), dp(12), dp(14), dp(8))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    // 끝났을 때 '다음 동영상' 안내 (영상 위)
    private val upNext = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(0xE6000000.toInt())
        visibility = View.GONE
        isClickable = true
    }
    private val upNextIn = text(15f, SUB, 1).apply { gravity = Gravity.CENTER }
    private val upNextTitle = text(20f, TEXT, 2).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(8), dp(24), dp(16)) }

    var fullscreen = false
        private set

    private val adapter = object : BaseAdapter() {
        override fun getCount() = YtEngine.related.size
        override fun getItem(position: Int): JSONObject = YtEngine.related[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = row(convertView, getItem(position))
    }

    init {
        playerBox.addView(player, FrameLayout.LayoutParams(-1, -1))
        playerBox.addView(upNext, FrameLayout.LayoutParams(-1, -1))
        upNext.addView(upNextIn)
        upNext.addView(upNextTitle)
        upNext.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER
            addView(button(R.string.video_up_next_cancel, false) { cancelUpNext() })
            addView(button(R.string.video_up_next_play, true) { hideUpNext(); YtEngine.playNextVideo() })
        })

        info.addView(title)
        info.addView(meta)
        info.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(4))
            addView(avatar, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                addView(channel)
                addView(subs)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(autoplay, LinearLayout.LayoutParams(-2, dp(48)))
        })
        autoplay.setOnClickListener {
            YtEngine.setAutoplay(a, !YtEngine.isAutoplay(a))
            refresh()
        }

        left.addView(playerBox)
        left.addView(info)
        list.addHeaderView(listHeader, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val r = (pos - list.headerViewsCount).takeIf { it >= 0 }?.let { YtEngine.related.getOrNull(it) } ?: return@setOnItemClickListener
            hideUpNext()
            YtEngine.playVideo(a, r.optString("videoId"), r.optString("title"), r.optString("subtitle"), r.optString("thumb"), open = false)
        }
        page.addView(left)
        page.addView(list)
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> root.post { relayout(r - l, b - t) } }
    }

    fun start() {
        YtEngine.onWatchChanged = { refresh() }
        refresh()
    }

    fun stop() {
        if (YtEngine.onWatchChanged != null) YtEngine.onWatchChanged = null
    }

    fun setFullscreen(on: Boolean) {
        fullscreen = on
        lastKey = ""
        relayout(root.width, root.height)
    }

    // ---------- 배치 ----------

    private var lastKey = ""

    /** 넓으면 옆에 목록, 좁으면 아래에 목록. 전체 화면이면 영상만 */
    private fun relayout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val key = "$w:$h:$fullscreen"
        if (key == lastKey) return
        lastKey = key
        if (fullscreen) {
            info.visibility = View.GONE
            list.visibility = View.GONE
            page.orientation = LinearLayout.VERTICAL
            left.layoutParams = LinearLayout.LayoutParams(-1, -1)
            playerBox.layoutParams = LinearLayout.LayoutParams(-1, -1)
            fitControls(w, h)
            return
        }
        info.visibility = View.VISIBLE
        list.visibility = View.VISIBLE
        if (w > h * 1.2f && w >= dp(600)) {
            page.orientation = LinearLayout.HORIZONTAL
            val listW = (w * 0.36f).toInt().coerceIn(dp(300), dp(480))
            val leftW = w - listW
            val ph = minOf(leftW * 9 / 16, h - dp(150)).coerceAtLeast(dp(160))
            left.layoutParams = LinearLayout.LayoutParams(leftW, -1)
            playerBox.layoutParams = LinearLayout.LayoutParams(-1, ph)
            list.layoutParams = LinearLayout.LayoutParams(listW, -1)
            fitControls(leftW, ph)
        } else {
            page.orientation = LinearLayout.VERTICAL
            val ph = minOf(w * 9 / 16, h * 45 / 100)
            left.layoutParams = LinearLayout.LayoutParams(-1, -2)
            playerBox.layoutParams = LinearLayout.LayoutParams(-1, ph)
            list.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            fitControls(w, ph)
        }
        adapter.notifyDataSetChanged()
    }

    /** 작은 영상 칸에서는 가운데 버튼(재생 · 10초)을 줄임 */
    private fun fitControls(w: Int, h: Int) {
        val center = a.findViewById<View>(R.id.videoPlay)?.parent as? View ?: return
        val s = minOf(1f, w / dp(620).toFloat(), h / dp(420).toFloat()).coerceAtLeast(0.55f)
        center.scaleX = s
        center.scaleY = s
    }

    // ---------- 내용 ----------

    private var shownVideo: String? = null

    fun refresh() {
        val id = YtEngine.currentVideoId
        title.text = YtEngine.videoSource.title()
        val w = YtEngine.watchInfo?.takeIf { it.videoId == id }
        meta.text = when {
            w == null -> ""
            w.views.isNotEmpty() && w.date.isNotEmpty() -> a.getString(R.string.video_info_line, w.views, w.date)
            else -> w.views + w.date
        }
        meta.visibility = if (meta.text.isEmpty()) View.GONE else View.VISIBLE
        channel.text = w?.channel?.ifEmpty { null } ?: YtEngine.videoSource.subtitle()
        subs.text = w?.subs.orEmpty()
        subs.visibility = if (subs.text.isEmpty()) View.GONE else View.VISIBLE
        if (w != null && w.channelThumb.isNotEmpty()) images.load(avatar, null, Uri.parse(w.channelThumb), 0) else avatar.setImageDrawable(null)
        autoplay.text = a.getString(if (YtEngine.isAutoplay(a)) R.string.video_autoplay_on else R.string.video_autoplay_off)
        autoplay.alpha = if (YtEngine.isAutoplay(a)) 1f else 0.6f
        listHeader.text = a.getString(if (YtEngine.related.isEmpty()) R.string.video_related_loading else R.string.video_up_next)
        adapter.notifyDataSetChanged()
        if (shownVideo != id) {
            shownVideo = id
            list.setSelection(0)
        }
    }

    private fun row(convertView: View?, r: JSONObject): View {
        val v = convertView as? LinearLayout ?: LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setBackgroundResource(R.drawable.bg_yt_row)
            val frame = FrameLayout(a).apply {
                setBackgroundResource(R.drawable.bg_video_thumb)
                clipToOutline = true
                addView(VideoThumbView(a, null).apply { id = R.id.cardThumb; scaleType = ImageView.ScaleType.CENTER_CROP })
                addView(TextView(a).apply {
                    id = R.id.cardBadge
                    setBackgroundResource(R.drawable.bg_video_badge)
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    setPadding(dp(4), 0, dp(4), 0)
                }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            }
            addView(frame, LinearLayout.LayoutParams(dp(176), -2))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(text(15f, TEXT, 2).apply { id = R.id.cardTitle })
                addView(text(13f, SUB, 2).apply { id = R.id.cardSub; setPadding(0, dp(4), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        v.findViewById<TextView>(R.id.cardTitle).text = r.optString("title")
        v.findViewById<TextView>(R.id.cardSub).text = r.optString("info").ifEmpty { r.optString("subtitle") }
        v.findViewById<TextView>(R.id.cardBadge).apply {
            text = r.optString("duration")
            visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
        images.load(v.findViewById(R.id.cardThumb), null, r.optString("thumb").takeIf { it.isNotEmpty() }?.let(Uri::parse), 0)
        return v
    }

    // ---------- 끝나면 다음 동영상 ----------

    private var endedAt = 0L
    private var cancelledFor: String? = null

    /** VideoActivity 가 0.5초마다 부름 */
    fun tick(ended: Boolean, live: Boolean) {
        val id = YtEngine.currentVideoId
        if (!ended || live || !YtEngine.isAutoplay(a) || cancelledFor == id) {
            if (!ended) cancelledFor = null
            endedAt = 0
            hideUpNext()
            return
        }
        val next = YtEngine.nextVideo() ?: return hideUpNext()
        val now = SystemClock.elapsedRealtime()
        if (endedAt == 0L) endedAt = now
        val left = UP_NEXT_SEC - ((now - endedAt) / 1000).toInt()
        if (left <= 0) {
            endedAt = 0
            hideUpNext()
            YtEngine.playNextVideo()
            return
        }
        upNextIn.text = a.getString(R.string.video_up_next_in, left)
        upNextTitle.text = next.optString("title")
        upNext.visibility = View.VISIBLE
    }

    private fun cancelUpNext() {
        cancelledFor = YtEngine.currentVideoId
        hideUpNext()
    }

    private fun hideUpNext() {
        upNext.visibility = View.GONE
    }

    val upNextShown get() = upNext.visibility == View.VISIBLE

    // ---------- 작은 도구 ----------

    private fun text(size: Float, color: Int, lines: Int) = TextView(a).apply {
        textSize = size
        setTextColor(color)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun button(textRes: Int, primary: Boolean, onClick: () -> Unit) = TextView(a).apply {
        text = a.getString(textRes)
        textSize = 17f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.BLACK else TEXT)
        setBackgroundResource(R.drawable.bg_yt_chip)
        isActivated = primary // 흰 바탕
        setPadding(dp(24), 0, dp(24), 0)
        layoutParams = LinearLayout.LayoutParams(-2, dp(52)).apply { setMargins(dp(8), 0, dp(8), 0) }
        setOnClickListener { onClick() }
    }

    companion object {
        private const val UP_NEXT_SEC = 5
        private const val BG = 0xFF0F0F0F.toInt()
        private const val TEXT = 0xFFF1F1F1.toInt()
        private const val SUB = 0xFFAAAAAA.toInt()
    }
}
