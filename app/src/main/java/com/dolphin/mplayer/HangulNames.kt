package com.dolphin.mplayer

import android.content.Context
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import com.dolphin.mplayer.iradio.IRadioEngine
import com.dolphin.mplayer.local.LocalEngine
import com.dolphin.mplayer.youtube.YtApi
import com.dolphin.mplayer.youtube.YtAuth
import com.dolphin.mplayer.youtube.YtEngine
import com.dolphin.mplayer.youtube.YtLog
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 노래 제목 · 가수를 한글로 (0.93, 기본 켬): Spotify · YouTube Music 이 'Through the Night / IU' 로 주면 '밤편지 / 아이유' 로 보여 준다.
 * 두 서비스 모두 곡 정보에 한글 이름을 따로 주지 않는다. 일반 YouTube 검색(로그인 없이)의 영상 제목에는
 * 'Through the Night (밤편지)' · 'IU(아이유)' 처럼 영어와 한글이 나란히 적혀 있어 그 짝을 찾는다.
 * 짝이 두 번 이상 똑같이 나올 때만 쓰고, 아니면 원래 이름 그대로 (2026-12-24 PC 시험 28곡: 틀린 이름 0).
 * 번역이 아니라서 외국 노래 · 원래 영어 제목인 노래는 대개 그대로다. 표시만 바꾸고 재생 · 검색에는 원래 이름을 쓴다.
 */
object HangulNames {

    data class Names(val title: String, val artist: String)

    private const val PREF = "hangul_names"
    private const val KEEP_DAYS = 90
    private const val RETRY_DAYS = 14
    private const val MAX_ENTRIES = 1500
    private const val SPOTIFY = "com.spotify.music"
    private const val SPOTIFY_BYD = "com.vivid.music.byd"

    private val pool = Executors.newSingleThreadExecutor()
    private val main by lazy { Handler(Looper.getMainLooper()) } // 안드로이드 없는 시험에서도 짝 찾기를 쓰게 늦게 만듦
    /** 이름을 찾으면 다시 그릴 곳 (재생 화면 · 재생 정보 띠). main 스레드에서만 */
    private val listeners = LinkedHashSet<() -> Unit>()
    private val pending = HashSet<String>()
    /** 인터넷이 없어 실패한 곡은 잠시 뒤 다시 */
    private val failedAt = HashMap<String, Long>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun isEnabled(c: Context) = c.getSharedPreferences("player", Context.MODE_PRIVATE).getBoolean(PREF, true)
    fun setEnabled(c: Context, on: Boolean) {
        c.getSharedPreferences("player", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply()
        YtLog.e("한글 이름 ${if (on) "켬" else "끔"}")
        listeners.toList().forEach { it() }
    }

    /** Spotify · YouTube Music 의 곡만 (라디오 · USB · YouTube 영상 제목은 그대로) */
    private fun applies(c: Context, mc: MediaController): Boolean = when (mc.packageName) {
        SPOTIFY, SPOTIFY_BYD -> true
        c.packageName -> YtEngine.site == YtEngine.Site.MUSIC && runCatching { mc.extras }.getOrNull().let {
            it?.getBoolean(IRadioEngine.EXTRA_IRADIO) != true && it?.getBoolean(LocalEngine.EXTRA_LOCAL) != true
        }
        else -> false
    }

    /** 보여 줄 이름. 아직 모르면 원래 이름을 돌려주고 뒤에서 찾은 뒤 listeners 를 부른다. main 스레드에서 */
    fun of(c: Context, mc: MediaController, title: String, artist: String): Names {
        val same = Names(title, artist)
        if (title.isBlank() || artist.isBlank() || !isEnabled(c) || !applies(c, mc)) return same
        if (!needsHangul(title) && !needsHangul(artist)) return same
        val app = c.applicationContext
        val key = "$title\n$artist"
        val p = app.getSharedPreferences("hangul_names", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        p.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o ->
            val t = o.optString("t")
            val a = o.optString("a")
            val days = if (t.isEmpty() && a.isEmpty()) RETRY_DAYS else KEEP_DAYS
            if (now - o.optLong("at") < days * 24 * 3600_000L) return Names(t.ifEmpty { title }, a.ifEmpty { artist })
        }
        if (key in pending || now - (failedAt[key] ?: 0) < 60_000) return same
        pending.add(key)
        pool.execute {
            val r = runCatching { find(title, artist, search("${core(title)} ${firstArtist(artist)}")) }
            main.post {
                pending.remove(key)
                r.onSuccess { n ->
                    failedAt.remove(key)
                    val e = p.edit()
                    if (p.all.size >= MAX_ENTRIES) e.clear()
                    e.putString(key, JSONObject().put("t", n.title.takeIf { it != title }.orEmpty())
                        .put("a", n.artist.takeIf { it != artist }.orEmpty()).put("at", now).toString()).apply()
                    YtLog.e("한글 이름: '$title / $artist' → ${if (n == same) "못 찾음 (그대로)" else "'${n.title} / ${n.artist}'"}")
                    if (n != same) listeners.toList().forEach { it() }
                }.onFailure {
                    if (failedAt.size > 200) failedAt.clear()
                    failedAt[key] = System.currentTimeMillis()
                    YtLog.e("한글 이름 찾기 실패: ${it.javaClass.simpleName}: ${it.message}")
                }
            }
        }
        return same
    }

    /** 일반 YouTube 검색, 로그인 정보 없이 → (영상 제목, 채널) */
    private fun search(q: String): List<Pair<String, String>> {
        val body = JSONObject().put("query", q).put("context", JSONObject().put("client", JSONObject()
            .put("clientName", "WEB").put("clientVersion", YtApi.WEB_VERSION).put("hl", "ko").put("gl", "KR")))
        val r = YtAuth.post("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", body,
            mapOf("User-Agent" to YtApi.WEB_UA, "Origin" to "https://www.youtube.com"))
        if (r.has("error")) throw IllegalStateException(r.optString("error").take(120))
        return YtApi.find(r, "videoRenderer").take(20).map { YtApi.text(it.opt("title")) to YtApi.text(it.opt("ownerText")) }
    }

    // ---------- 짝 찾기 (안드로이드 없이 시험: HangulNamesTest) ----------

    private val HANGUL = Regex("[가-힣]")
    private val LATIN = Regex("[A-Za-z]")
    private const val KO = "([가-힣][가-힣0-9\\s,.!?~’'·]*)"
    /** 이름이 아니라 영상 설명인 글자 */
    private val NOISE = Regex("가사|자막|커버|발음|해석|번역|뮤직|비디오|라이브|한글|노래|듣기|버전|공식|직캠|무대|교차|시간|반복|응원|피아노|기타|안무|영상|음원|채널|드라마|피처링")
    /** 제목 뒤 꼬리표 중 남길 것 (다른 녹음이라는 뜻) */
    private val VERSION = Regex("ver\\b|version|remix|live|acoustic|inst|remaster|edit", RegexOption.IGNORE_CASE)
    private val TAIL = Regex("\\s*[(\\[].*?[)\\]]|\\s+-\\s+.*$")

    internal fun needsHangul(s: String) = LATIN.containsMatchIn(s) && !HANGUL.containsMatchIn(s)
    internal fun core(title: String) = title.replace(TAIL, "").trim().ifEmpty { title }
    internal fun firstArtist(artist: String) =
        artist.split(Regex("\\s*(?:,|&|;|·|•|\\sfeat\\.?\\s|\\sx\\s)\\s*", RegexOption.IGNORE_CASE)).first().trim().ifEmpty { artist }

    internal fun find(title: String, artist: String, found: List<Pair<String, String>>): Names {
        val a0 = firstArtist(artist)
        val ak = if (needsHangul(artist)) best(found.flatMap { (v, ch) -> (pairs(v, a0) + pairs(ch, a0)).distinct() }) else null
        val t0 = core(title)
        val tk = if (!needsHangul(title)) null else {
            // 같은 제목의 다른 가수 노래를 빼려고, 그 가수가 적힌 영상만
            val who = flex(a0).takeIf { it.isNotEmpty() }?.let { Regex("(?<![A-Za-z])$it(?![A-Za-z])", RegexOption.IGNORE_CASE) }
            best(found.filter { (v, ch) ->
                val s = "$v $ch"
                who?.containsMatchIn(s) == true || ak != null && ak in s || HANGUL.containsMatchIn(a0) && a0 in s
            }.flatMap { (v, _) -> pairs(v, t0).distinct() })
        }
        val tail = title.removePrefix(t0).trim().takeIf { VERSION.containsMatchIn(it) }?.let { " $it" }.orEmpty()
        return Names(tk?.plus(tail) ?: title, ak?.let { artist.replaceFirst(a0, it) } ?: artist)
    }

    /** 띄어쓰기 · 문장부호 차이를 무시하는 영어 이름 정규식 */
    private fun flex(s: String) = Regex("[A-Za-z0-9]+").findAll(s).joinToString("[\\s,.'’!?&-]*") { it.value }

    /** 글 안에서 영어 이름과 나란히 적힌 한글들: EN(한글) · 한글(EN) · EN / 한글 · 한글 EN */
    private fun pairs(text: String, en: String): List<String> {
        val f = flex(en)
        if (f.isEmpty() || !HANGUL.containsMatchIn(text)) return emptyList()
        return listOf(
            "(?<![A-Za-z0-9])$f\\s*['’\"”]?\\s*[(\\[]\\s*$KO[)\\]]",
            "$KO['’\"”]?\\s*[(\\[]\\s*$f\\s*[)\\]]",
            "(?<![A-Za-z0-9])$f\\s*/\\s*$KO(?=\\s*[-–|/(\\[]|$)",
            "(?:^|[-–_|\\])]\\s*)$KO\\s+$f(?![A-Za-z0-9])",
        ).flatMap { p -> Regex(p, RegexOption.IGNORE_CASE).findAll(text).map { it.groupValues[1].trim(' ', ',', '.', '\'', '’', '·') } }
            .filter { it.isNotEmpty() && it.length <= 40 && !NOISE.containsMatchIn(it) }
    }

    /** 두 번 이상 나오고 가장 많은 것 (동점이면 모름) */
    private fun best(votes: List<String>): String? {
        val groups = votes.groupBy { it.replace(Regex("[^가-힣0-9]"), "") }.values.sortedByDescending { it.size }
        val top = groups.firstOrNull()?.takeIf { it.size >= 2 } ?: return null
        if (groups.size > 1 && groups[1].size == top.size) return null
        return top.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }
}
