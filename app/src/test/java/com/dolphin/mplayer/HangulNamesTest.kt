package com.dolphin.mplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 영상 제목 속 영어 · 한글 짝 → 한글 이름. 글은 2026-12-24 YouTube 검색 결과 모양 */
class HangulNamesTest {

    private fun f(t: String, a: String, vararg v: Pair<String, String>) = HangulNames.find(t, a, v.toList()).let { it.title to it.artist }

    private val night = arrayOf(
        "Through the Night (밤편지)" to "이지금 [IU Official]",
        "[MV] IU(아이유) _ Through the Night(밤편지)" to "1theK (원더케이)",
        "IU (아이유) - Through The Night (밤편지) (가사)" to "lyrics",
    )

    @Test fun titleAndArtist() = assertEquals("밤편지" to "아이유", f("Through the Night", "IU", *night))
    @Test fun featDroppedVersionKept() {
        assertEquals("밤편지" to "아이유", f("Through the Night (Feat. X)", "IU", *night))
        assertEquals("밤편지 (Acoustic Ver.)" to "아이유", f("Through the Night (Acoustic Ver.)", "IU", *night))
    }
    @Test fun otherArtistsKept() = assertEquals("밤편지" to "아이유, SUGA", f("Through the Night", "IU, SUGA", *night))
    @Test fun oneVoteIsNotEnough() = assertEquals("Through the Night" to "IU", f("Through the Night", "IU", night[0]))
    @Test fun hangulArtistOnlyTitleChanges() =
        assertEquals("밤편지" to "아이유", f("Through the Night", "아이유", *night))
    @Test fun foreignSongStays() = assertEquals("Shape of You" to "Ed Sheeran", f("Shape of You", "Ed Sheeran",
        "Ed Sheeran - Shape of You (가사 해석)" to "팝송", "Ed Sheeran - Shape Of You (한글자막)" to "팝송"))
    @Test fun otherSingersSongIgnored() = assertEquals("Spring Day" to "BTS", f("Spring Day", "BTS",
        "OTHER - Spring Day (봄의 하루)" to "x", "OTHER - Spring Day (봄의 하루)" to "y"))
    @Test fun alreadyHangul() {
        assertFalse(HangulNames.needsHangul("LIVE 최초공개 AKMU"))
        assertFalse(HangulNames.needsHangul("1004"))
    }
}
