package com.dolphin.mplayer.youtube

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * YouTube 목록 (0.66) — TV 앱이 받는 데이터(innertube TVHTML5)를 TV 방식 로그인 토큰으로 받아 D-Player 목록 형식으로 바꾼다.
 * 웹 페이지를 띄우지 않아 가볍다 (PC 측정: 보관함 0.7초 · 재생목록 0.3초 · 다음 곡 목록 1.1초).
 *
 * 돌려주는 형식은 0.65 까지 웹 확장(content.js)이 보내던 것과 같다 — 화면(MainActivity)은 그대로 쓴다:
 *   항목 {kind: song|list|browse, title, subtitle, thumb, videoId, playlistId, browseId, params}
 *   칸   {title, items}
 * TV 데이터는 두 모양이 섞여 온다: tileRenderer(보관함·재생목록·다음 곡) / lockupViewModel(검색).
 */
object YtApi {

    private const val BASE = "https://www.youtube.com/youtubei/v1/"

    class ApiException(msg: String) : Exception(msg)

    /** innertube 호출 (백그라운드에서). 오류면 ApiException */
    fun innertube(c: Context, token: String, endpoint: String, body: JSONObject): JSONObject {
        body.put("context", JSONObject().put("client", JSONObject()
            .put("clientName", "TVHTML5").put("clientVersion", YtAuth.tvVersion(c))
            .put("hl", "ko").put("gl", "KR")))
        val r = YtAuth.post("$BASE$endpoint?prettyPrint=false", body,
            mapOf("Authorization" to "Bearer $token", "X-Origin" to "https://www.youtube.com"))
        r.optJSONObject("error")?.let { throw ApiException("${it.optInt("code")} ${it.optString("message")}") }
        if (r.has("error")) throw ApiException(r.optString("error"))
        return r
    }

    private fun call(c: Context, endpoint: String, body: JSONObject): JSONObject {
        val token = YtAuth.accessToken(c) ?: throw ApiException("로그인 필요")
        return innertube(c, token, endpoint, body)
    }

    // ---------- 화면별 요청 ----------

    /**
     * 홈 (0.70): ① 나를 위한 믹스(내 취향 · 최신음악 · 다시보기 — TV 토큰으로 열면 내 계정 기준)
     * ② TV 의 '음악' 화면 (내가 좋아하는 아티스트 · 최근에 재생한 음악 · 믹스 …)
     * ③ YouTube Music 공식 재생목록 칸 (오늘의 핫리스트 · 인기 차트 · 최신 음악 · 분위기 · 상황 · 추억의 음악 …)
     * YT Music 앱의 홈(FEmusic_home)은 한국에서 로그인해야만 열리고 TV 토큰은 받지 않아(400) 그대로는 못 가져온다.
     * 대신 같은 공식 재생목록이 일반 YouTube 의 '음악' 채널에 칸별로 있어 그것을 로그인 없이 읽는다. 열고 재생하는 것은 TV 토큰.
     */
    fun home(c: Context): JSONArray {
        val out = JSONArray()
        out.put(JSONObject().put("title", "나를 위한 믹스").put("items", JSONArray(MIXES.map { (id, title, sub) ->
            JSONObject().put("kind", "browse").put("browseId", "VL$id").put("title", title).put("subtitle", sub).put("thumb", "")
        })))
        // 공식 재생목록 칸(약 0.7초)은 TV 요청과 동시에 받음. 못 받아도 나머지 칸은 그대로 보여 줌
        var official: JSONArray? = null
        val web = Thread { official = runCatching { musicChannel() }.getOrNull() }.apply { start() }
        val tv = shelves(call(c, "browse", JSONObject().put("browseId", "FEtopics_music")))
        for (i in 0 until tv.length()) out.put(tv.get(i))
        web.join(15_000)
        // TV 화면에도 같은 이름의 칸(인기 차트 등)이 있으면 TV 쪽만
        val have = (0 until out.length()).map { out.getJSONObject(it).optString("title") }.toSet()
        official?.let { for (i in 0 until it.length()) if (it.getJSONObject(i).optString("title") !in have) out.put(it.get(i)) }
        return out
    }

    /** YT Music 이 계정마다 만들어 주는 믹스 (id 는 모두에게 같고, 로그인한 계정 기준으로 채워짐 — 2026-10-31 TV 토큰으로 확인) */
    private val MIXES = listOf(
        Triple("RDTMAK5uy_kset8DisdE7LSD4TNjEVvrKRTmG7a56sY", "나만의 믹스", "내 취향의 음악으로 채워진 믹스"),
        Triple("RDTMAK5uy_lr0LWzGrq6FU9GIxWvFHTRPQD2LHMqlFA", "최신음악 믹스", "좋아할 만한 새 음악"),
        Triple("RDTMAK5uy_nilrsVWxrKskY0ZUpVZ3zpB0u4LwWTVJ4", "다시보기 믹스", "자주 들은 음악"),
    )

    /** 일반 YouTube 의 '음악' 채널 (youtube.com/music) — YouTube Music 공식 재생목록이 칸별로 있음. 로그인 없이 (WEB) */
    private const val MUSIC_CHANNEL = "UC-9-kyTW8ZkZNDHQJ6FgpwQ"
    internal const val WEB_VERSION = "2.20251027.01.00"
    internal const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

    private fun musicChannel(): JSONArray {
        val body = JSONObject().put("browseId", MUSIC_CHANNEL).put("context", JSONObject().put("client", JSONObject()
            .put("clientName", "WEB").put("clientVersion", WEB_VERSION).put("hl", "ko").put("gl", "KR")))
        val r = YtAuth.post("${BASE}browse?prettyPrint=false", body,
            mapOf("User-Agent" to WEB_UA, "Origin" to "https://www.youtube.com", "X-Origin" to "https://www.youtube.com"))
        if (r.has("error")) throw ApiException(r.optString("error"))
        val out = JSONArray()
        for (s in find(r, "richShelfRenderer")) {
            val title = text(s.opt("title")).trim()
            // 재생목록만 (공식 재생목록 · 인기 차트). '이번주 베스트' 같은 영상 묶음은 뺌
            // 공식 재생목록은 STATION + '바로 재생'(watchPlaylistEndpoint)으로 와서, 곡 목록을 열어 보도록 VL 로 바꿈
            val list = collect(s.opt("contents")).mapNotNull {
                val pl = it.optString("playlistId")
                when {
                    it.optString("kind") == "list" && pl.isNotEmpty() -> it.put("kind", "browse").put("browseId", "VL$pl")
                    it.optString("kind") == "browse" && it.optString("browseId").startsWith("VL") -> it
                    else -> null
                }
            }
            if (title.isEmpty() || list.isEmpty()) continue
            out.put(JSONObject().put("title", title).put("items", JSONArray(list)))
        }
        return out
    }

    /** 내 재생목록 (YouTube Music 보관함) → items [{id, title, subtitle, thumb}] */
    fun library(c: Context): JSONArray {
        val r = call(c, "browse", JSONObject().put("browseId", "FEmusic_liked_playlists"))
        val out = JSONArray()
        out.put(JSONObject().put("id", "LM").put("title", "좋아요 표시한 음악").put("subtitle", "자동 재생목록"))
        for (it in items(r)) {
            val id = it.optString("browseId").removePrefix("VL").ifEmpty { it.optString("playlistId") }
            if (id.isEmpty() || id == "LM") continue
            out.put(JSONObject().put("id", id).put("title", it.optString("title"))
                .put("subtitle", it.optString("subtitle")).put("thumb", it.optString("thumb")))
        }
        return out
    }

    /** 재생목록의 곡 (다음 쪽까지 최대 약 500곡) → 곡 항목들 */
    fun playlist(c: Context, playlistId: String): List<JSONObject> {
        var r = call(c, "browse", JSONObject().put("browseId", "VL$playlistId"))
        val out = ArrayList(items(r).filter { it.optString("kind") == "song" })
        var pages = 0
        while (pages++ < 5) {
            val token = continuation(r) ?: break
            r = call(c, "browse", JSONObject().put("continuation", token))
            val more = items(r).filter { it.optString("kind") == "song" && out.none { o -> o.optString("videoId") == it.optString("videoId") } }
            if (more.isEmpty()) break
            out.addAll(more)
        }
        out.forEach { it.put("playlistId", playlistId) }
        return out
    }

    /** 재생목록 제목 (화면 위쪽) */
    fun playlistTitle(r: JSONObject): String =
        find(r, "entityMetadataRenderer").firstOrNull()?.let { text(it.opt("title")) }.orEmpty()

    /** 검색 → 칸들 (Shorts 칸은 뺌) */
    fun search(c: Context, query: String): JSONArray = shelves(call(c, "search", JSONObject().put("query", query)))

    /** 앨범 · 재생목록 · 아티스트 화면 → {title, playlistId, shelves} */
    fun browse(c: Context, browseId: String, params: String?): JSONObject {
        if (browseId.startsWith("VL")) {
            val id = browseId.removePrefix("VL")
            val first = call(c, "browse", JSONObject().put("browseId", browseId))
            val songs = playlist(c, id)
            return JSONObject().put("title", playlistTitle(first)).put("playlistId", id)
                .put("shelves", JSONArray().put(JSONObject().put("title", "").put("items", JSONArray(songs))))
        }
        val r = call(c, "browse", JSONObject().put("browseId", browseId).apply { if (!params.isNullOrEmpty()) put("params", params) })
        val title = find(r, "tvSurfaceHeaderRenderer").firstOrNull()?.let { text(it.opt("title")) }
            ?: find(r, "c4TabbedHeaderRenderer").firstOrNull()?.let { text(it.opt("title")) } ?: ""
        return JSONObject().put("title", title).put("playlistId", "").put("shelves", shelves(r))
    }

    /**
     * 다음 곡 목록 (YouTube 의 '다음 동영상' = 재생목록 또는 라디오). 첫 칸(대기열)의 곡들.
     * 라디오(RD…)는 끝이 없어서, 거의 다 들으면 마지막 곡으로 다시 불러 이어 붙인다.
     */
    fun next(c: Context, videoId: String, playlistId: String?): List<JSONObject> {
        val r = call(c, "next", JSONObject().put("videoId", videoId).apply { if (!playlistId.isNullOrEmpty()) put("playlistId", playlistId) })
        val shelf = find(r, "shelfRenderer").firstOrNull() ?: return emptyList()
        return collect(shelf.opt("content")).filter { it.optString("kind") == "song" }
            .onEach { if (!playlistId.isNullOrEmpty() && it.optString("playlistId").isEmpty()) it.put("playlistId", playlistId) }
    }

    /**
     * 영상 화면의 '다음 동영상' (0.92, YouTube 앱의 관련 영상 목록). TV next 응답:
     *   contents.singleColumnWatchNextResults.pivot = 3개씩 든 줄 10개(30개, 내 계정 기준) + 이어 받기 표(한 번 더 30개)
     *   playerOverlays…playerOverlayAutoplayRenderer = 끝나면 자동으로 틀 다음 영상
     *   videoMetadataRenderer = 채널 · 구독자 · 조회수 · 올린 때
     * → {items, next(표 또는 ""), autoplay({videoId,title,subtitle} 또는 없음), channel, channelThumb, subs, views, date}
     */
    fun watchNext(c: Context, videoId: String): JSONObject {
        val r = call(c, "next", JSONObject().put("videoId", videoId))
        val pivot = find(r, "pivot").firstOrNull() ?: JSONObject()
        val out = JSONObject().put("items", JSONArray(related(pivot, videoId)))
            .put("next", find(pivot, "sectionListRenderer").firstNotNullOfOrNull { nextToken(it) }.orEmpty())
        find(r, "playerOverlayAutoplayRenderer").firstOrNull()?.let { a ->
            val vid = a.optString("videoId")
            if (vid.length == 11 && vid != videoId) out.put("autoplay", JSONObject().put("kind", "song").put("videoId", vid)
                .put("title", text(a.opt("videoTitle")).trim()).put("subtitle", text(a.opt("byline")).trim())
                .put("thumb", "https://i.ytimg.com/vi/$vid/hqdefault.jpg"))
        }
        find(r, "videoMetadataRenderer").firstOrNull()?.let { m ->
            val owner = m.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")
            val vc = m.optJSONObject("viewCount")?.optJSONObject("videoViewCountRenderer")
            out.put("channel", text(owner?.opt("title")).trim())
                .put("channelThumb", thumb(owner?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")))
                .put("subs", text(owner?.opt("subscriberCountText")).trim())
                .put("views", text(vc?.opt("shortViewCount")).ifEmpty { text(vc?.opt("viewCount")) }.trim())
                .put("date", text(m.opt("dateText")).trim())
        }
        return out
    }

    /** '다음 동영상' 이어 받기 → {items, next} */
    fun watchNextMore(c: Context, token: String, exclude: String): JSONObject {
        val r = call(c, "next", JSONObject().put("continuation", token))
        val cc = r.optJSONObject("continuationContents") ?: JSONObject()
        return JSONObject().put("items", JSONArray(related(cc, exclude)))
            .put("next", find(cc, "sectionListContinuation").firstNotNullOfOrNull { nextToken(it) }.orEmpty())
    }

    private fun related(o: Any, exclude: String): List<JSONObject> =
        collect(o).filter { it.optString("kind") == "song" && it.optString("videoId").let { v -> v.length == 11 && v != exclude } }
            .onEach { it.put("thumb", "https://i.ytimg.com/vi/${it.optString("videoId")}/hqdefault.jpg") }

    /** YouTube 영상 첫 화면: 맞춤 동영상 / 구독 / 기록 / 나중에 볼 동영상 */
    fun videoFeed(c: Context, browseId: String): JSONArray = shelves(call(c, "browse", JSONObject().put("browseId", browseId)))

    /**
     * YouTube 영상 첫 화면(맞춤 · 구독 · 기록)을 YouTube 앱처럼 한 줄로 이어지는 목록으로 (0.88).
     * TV 데이터는 5개씩 든 가로 줄 4개(20개)만 먼저 오고, 줄마다 · 다음 줄 묶음마다 '이어 받기' 표가 붙어 있다 —
     * 전에는 이 20개만 보여 줘서 추천이 적었다. → {shelves:[{title:"", items}], next:[이어 받기 표]}, 더 받기는 feedMore.
     */
    fun feed(c: Context, browseId: String): JSONObject {
        val p = feedPage(call(c, "browse", JSONObject().put("browseId", browseId)))
        return JSONObject().put("title", "").put("playlistId", "").put("next", p.getJSONArray("next"))
            .put("shelves", JSONArray().put(JSONObject().put("title", "").put("items", p.getJSONArray("items"))))
    }

    private val pool = java.util.concurrent.Executors.newFixedThreadPool(4)

    /** 이어 받기 표 여러 개를 동시에 받아 → {items, next}. 모두 실패하면 그 오류 */
    fun feedMore(c: Context, tokens: List<String>): JSONObject {
        val jobs = tokens.map { t ->
            pool.submit(java.util.concurrent.Callable { runCatching { feedPage(call(c, "browse", JSONObject().put("continuation", t))) } })
        }
        val items = JSONArray()
        val next = JSONArray()
        var error: Throwable? = null
        var ok = 0
        for (j in jobs) j.get().onSuccess { p ->
            ok++
            p.getJSONArray("items").let { a -> for (i in 0 until a.length()) items.put(a.get(i)) }
            p.getJSONArray("next").let { a -> for (i in 0 until a.length()) next.put(a.get(i)) }
        }.onFailure { error = it }
        if (ok == 0) error?.let { throw it }
        return JSONObject().put("items", items).put("next", next)
    }

    /** 한 응답 → 영상(줄 순서대로 펼침, 썸네일은 큰 것으로) + 이어 받기 표 (줄마다 → 다음 줄 묶음 순) */
    private fun feedPage(resp: JSONObject): JSONObject {
        // 이어 받기 응답은 새 부분(continuationContents)만 — 기록 탭은 첫 쪽(contents)을 함께 다시 보내 같은 15개만 되풀이됐음
        val r = resp.optJSONObject("continuationContents") ?: resp
        val shelfList = find(r, "shelfRenderer").filter { s ->
            text(s.optJSONObject("headerRenderer")?.optJSONObject("shelfHeaderRenderer")?.opt("title")).trim() != "Shorts"
        }
        val list = if (shelfList.isNotEmpty()) shelfList.flatMap { collect(it.opt("content")) }
        else collect(r.opt("contents") ?: r)
        val items = JSONArray()
        val seen = HashSet<String>()
        for (it in list) {
            val vid = it.optString("videoId")
            // 같은 영상이 여러 줄에 (재생목록 표만 달리해) 들어 있음 → 한 번만
            if (!seen.add(if (vid.isNotEmpty()) vid else it.optString("playlistId") + it.optString("browseId"))) continue
            // 구독 채널 줄은 YouTube 앱 홈처럼 영상 목록에 넣지 않음
            if (it.optString("kind") == "browse" && it.optString("browseId").startsWith("UC")) continue
            // TV 썸네일은 320×180 이라 큰 카드에서 흐림 → 480×360 (위아래 검은 띠는 16:9 로 잘려 안 보임)
            if (it.optString("kind") == "song" && vid.length == 11) it.put("thumb", "https://i.ytimg.com/vi/$vid/hqdefault.jpg")
            items.put(it)
        }
        val tokens = LinkedHashSet<String>()
        for (k in listOf("horizontalListRenderer", "horizontalListContinuation", "gridRenderer", "gridContinuation",
            "sectionListRenderer", "sectionListContinuation")) find(r, k).forEach { o -> nextToken(o)?.let(tokens::add) }
        return JSONObject().put("items", items).put("next", JSONArray(tokens.toList()))
    }

    private fun nextToken(o: JSONObject): String? {
        val a = o.optJSONArray("continuations") ?: return null
        return (0 until a.length()).firstNotNullOfOrNull {
            a.optJSONObject(it)?.optJSONObject("nextContinuationData")?.optString("continuation")?.takeIf { s -> s.isNotEmpty() }
        }
    }

    // ---------- 해석 ----------

    /** 응답 안의 칸들. 칸 제목이 없는 묶음(보관함 격자 · 재생목록)도 칸 하나로 */
    fun shelves(r: JSONObject): JSONArray {
        val out = JSONArray()
        val shelfList = find(r, "shelfRenderer")
        for (s in shelfList) {
            val title = text(s.optJSONObject("headerRenderer")?.let { h ->
                h.optJSONObject("shelfHeaderRenderer")?.let { sh ->
                    sh.optJSONObject("avatarLockup")?.optJSONObject("avatarLockupRenderer")?.opt("title") ?: sh.opt("title")
                }
            }).trim()
            if (title == "Shorts") continue
            val list = collect(s.opt("content"))
            if (list.isEmpty()) continue
            out.put(JSONObject().put("title", title).put("items", JSONArray(list)))
        }
        if (shelfList.isEmpty()) {
            val list = collect(r.opt("contents"))
            if (list.isNotEmpty()) out.put(JSONObject().put("title", "").put("items", JSONArray(list)))
        }
        return out
    }

    /** 응답 안의 모든 항목 (순서대로) */
    fun items(r: JSONObject): List<JSONObject> = collect(r.opt("contents") ?: r.opt("onResponseReceivedActions") ?: r)

    private fun collect(o: Any?): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        fun walk(x: Any?) {
            when (x) {
                is JSONObject -> {
                    val tile = x.optJSONObject("tileRenderer")
                    val lockup = x.optJSONObject("lockupViewModel")
                    val item = when {
                        tile != null -> tile(tile)
                        lockup != null -> lockup(lockup)
                        else -> null
                    }
                    if (tile != null || lockup != null) {
                        if (item != null) {
                            val key = item.optString("kind") + ":" + item.optString("videoId") + item.optString("browseId") + item.optString("playlistId")
                            if (seen.add(key)) out.add(item)
                        }
                        return // 칸 안의 메뉴(긴 누름) 등은 보지 않음
                    }
                    // 머리글 · 메뉴 · 오버레이 안의 버튼은 항목이 아님.
                    // counterpart = 같은 곡의 짝(뮤직비디오 ↔ 음원, playlistPanelVideoWrapperRenderer) — 믹스 · 라디오 목록에 같은 곡이 두 번 들어가던 원인 (0.74)
                    for (k in x.keys()) if (k != "headerRenderer" && k != "menu" && k != "menuRenderer" && k != "counterpart" &&
                        !k.startsWith("overlay")) walk(x.opt(k))
                }
                is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i))
            }
        }
        walk(o)
        return out
    }

    private fun tile(t: JSONObject): JSONObject? {
        val meta = t.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")
            ?: t.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")?.optJSONArray("thumbnailOverlays")
                ?.optJSONObject(0)?.optJSONObject("tileMetadataRenderer")
        val title = text(meta?.opt("title")).trim()
        if (title.isEmpty()) return null
        val lines = meta?.optJSONArray("lines")
        val parts = ArrayList<String>()
        if (lines != null) for (i in 0 until lines.length()) {
            val items = lines.optJSONObject(i)?.optJSONObject("lineRenderer")?.optJSONArray("items") ?: continue
            val line = (0 until items.length()).mapNotNull { j ->
                text(items.optJSONObject(j)?.optJSONObject("lineItemRenderer")?.opt("text")).trim().takeIf { it.isNotEmpty() && it != "•" }
            }.joinToString(" ")
            if (line.isNotBlank()) parts.add(line)
        }
        val header = t.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
        val duration = header?.optJSONArray("thumbnailOverlays")?.let { ov ->
            (0 until ov.length()).firstNotNullOfOrNull { text(ov.optJSONObject(it)?.optJSONObject("thumbnailOverlayTimeStatusRenderer")?.opt("text")).takeIf { s -> s.isNotEmpty() } }
        }
        val thumb = thumb(header?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
        // 본 만큼 (YouTube 처럼 썸네일 아래 빨간 막대, 0.88)
        val watched = header?.optJSONArray("thumbnailOverlays")?.let { ov ->
            (0 until ov.length()).firstNotNullOfOrNull { ov.optJSONObject(it)?.optJSONObject("thumbnailOverlayResumePlaybackRenderer")?.optInt("percentDurationWatched") }
        } ?: 0
        val subtitle = (parts.take(1) + listOfNotNull(duration)).joinToString(" · ")
        return endpoint(t.optJSONObject("onSelectCommand"), t.optString("contentType"), t.optString("contentId"))
            ?.put("title", title)?.put("subtitle", subtitle)?.put("thumb", thumb)
            // 영상 카드용: 모든 줄(채널 · 조회수 · 올린 때)과 길이를 따로
            ?.put("info", parts.joinToString(" · "))?.put("duration", duration.orEmpty())?.put("watched", watched)
    }

    private fun lockup(l: JSONObject): JSONObject? {
        val type = l.optString("contentType")
        if (type == "LOCKUP_CONTENT_TYPE_SHORT") return null
        val meta = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = text(meta?.opt("title")).trim()
        if (title.isEmpty()) return null
        val rows = meta?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        val rowTexts = (0 until (rows?.length() ?: 0)).map { i ->
            rows?.optJSONObject(i)?.optJSONArray("metadataParts")?.let { p ->
                (0 until p.length()).joinToString(" · ") { text(p.optJSONObject(it)?.opt("text")) }
            }.orEmpty()
        }.filter { it.isNotEmpty() }
        val firstRow = rowTexts.firstOrNull().orEmpty()
        val img = l.optJSONObject("contentImage")
        val vm = img?.optJSONObject("thumbnailViewModel")
            ?: img?.optJSONObject("collectionThumbnailViewModel")?.optJSONObject("primaryThumbnail")?.optJSONObject("thumbnailViewModel")
        val badge = vm?.optJSONArray("overlays")?.let { ov ->
            (0 until ov.length()).firstNotNullOfOrNull {
                ov.optJSONObject(it)?.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONArray("badges")
                    ?.optJSONObject(0)?.optJSONObject("thumbnailBadgeViewModel")?.optString("text")?.takeIf { s -> s.contains(':') }
            }
        }
        val thumb = thumb(vm?.optJSONObject("image")?.optJSONArray("sources"))
        val cmd = l.optJSONObject("rendererContext")?.optJSONObject("commandContext")?.optJSONObject("onTap")?.optJSONObject("innertubeCommand")
        val kind = when (type) {
            "LOCKUP_CONTENT_TYPE_PLAYLIST" -> "TILE_CONTENT_TYPE_PLAYLIST"
            "LOCKUP_CONTENT_TYPE_CHANNEL" -> "TILE_CONTENT_TYPE_CHANNEL"
            else -> "TILE_CONTENT_TYPE_VIDEO"
        }
        return endpoint(cmd, kind, l.optString("contentId"))?.put("title", title)
            ?.put("subtitle", (listOf(firstRow).filter { it.isNotEmpty() } + listOfNotNull(badge)).joinToString(" · "))
            ?.put("thumb", thumb)?.put("info", rowTexts.joinToString(" · "))?.put("duration", badge.orEmpty())
    }

    /** 누르면 갈 곳 → 항목 종류. 곡(watch) / 바로 재생할 목록(믹스) / 들어가 볼 화면(재생목록 · 아티스트 · 앨범) */
    private fun endpoint(cmd: JSONObject?, contentType: String, contentId: String): JSONObject? {
        cmd ?: return null
        cmd.optJSONObject("watchEndpoint")?.let { w ->
            val vid = w.optString("videoId")
            val list = w.optString("playlistId")
            // RD… 는 라디오처럼 바로 재생, 단 YT Music 공식 재생목록(RDCLAK) · 믹스(RDTMAK)는 곡 목록이 있어 열어 보게
            if (contentType == "TILE_CONTENT_TYPE_PLAYLIST" && list.isNotEmpty())
                return if (list.startsWith("RD") && !list.startsWith("RDCLAK") && !list.startsWith("RDTMAK"))
                    JSONObject().put("kind", "list").put("playlistId", list)
                else JSONObject().put("kind", "browse").put("browseId", "VL$list")
            if (vid.isEmpty()) return null
            return JSONObject().put("kind", "song").put("videoId", vid).put("playlistId", list)
        }
        cmd.optJSONObject("watchPlaylistEndpoint")?.let { w ->
            return JSONObject().put("kind", "list").put("playlistId", w.optString("playlistId"))
        }
        cmd.optJSONObject("browseEndpoint")?.let { b ->
            val id = b.optString("browseId")
            if (id.isEmpty() || id.startsWith("FE") && id != "FEmusic_liked_playlists") return null // 보관함의 '기록' 같은 바로가기 칸
            return JSONObject().put("kind", "browse").put("browseId", id).put("params", b.optString("params"))
        }
        if (contentId.length == 11 && contentType == "TILE_CONTENT_TYPE_VIDEO") return JSONObject().put("kind", "song").put("videoId", contentId)
        return null
    }

    private fun continuation(r: JSONObject): String? {
        for (key in listOf("nextContinuationData", "continuationCommand", "reloadContinuationData")) {
            find(r, key).firstOrNull()?.let { c ->
                (c.optString("continuation").ifEmpty { c.optString("token") }).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    /** 목록 그림: 너무 크지 않은 것 (목록 줄 · 앨범 사진용) */
    private fun thumb(list: JSONArray?): String {
        list ?: return ""
        var best: JSONObject? = null
        for (i in 0 until list.length()) {
            val t = list.optJSONObject(i) ?: continue
            val w = t.optInt("width")
            if (best == null || (w in 120..480 && w > best.optInt("width")) || best.optInt("width") > 480 && w < best.optInt("width")) best = t
        }
        val url = best?.optString("url").orEmpty()
        return if (url.startsWith("//")) "https:$url" else url
    }

    /** {simpleText} / {runs:[{text}]} / {content} / 문자열 → 글자 */
    fun text(o: Any?): String = when (o) {
        null -> ""
        is String -> o
        is JSONObject -> o.optString("simpleText").ifEmpty {
            o.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.optJSONObject(it)?.optString("text").orEmpty() } }
                ?: o.optString("content")
        }
        else -> ""
    }

    /** key 이름의 모든 객체 (깊이 우선 순서) */
    fun find(o: Any?, key: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        fun walk(x: Any?) {
            when (x) {
                is JSONObject -> for (k in x.keys()) {
                    val v = x.opt(k)
                    if (k == key && v is JSONObject) out.add(v)
                    walk(v)
                }
                is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i))
            }
        }
        walk(o)
        return out
    }
}
