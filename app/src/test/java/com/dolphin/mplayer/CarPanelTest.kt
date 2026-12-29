package com.dolphin.mplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPanelTest {
    private val all = listOf("SEAT_DRIVER", "SEAT_PASSENGER", "STEERING", "SUNSHADE_OPEN", "AC_POWER", "GENTLE_DEFROST",
        "BREEZE", "VENT", "ALL_UP", "BRIGHT_LOW")

    @Test fun `처음에는 기본 6개`() = assertEquals(
        listOf("BREEZE", "SEAT_DRIVER", "STEERING", "VENT", "GENTLE_DEFROST", "BRIGHT_LOW"), CarPanel.homeKeys(null, all))

    @Test fun `기본 기능이 없으면 다른 것으로 채우고 썬쉐이드는 빼기`() = assertEquals(
        listOf("SEAT_DRIVER", "VENT", "AC_POWER"), CarPanel.homeKeys(null, listOf("SUNSHADE_OPEN", "AC_POWER", "SEAT_DRIVER", "VENT")))

    @Test fun `고른 순서 그대로, 고른 만큼만`() = assertEquals(
        listOf("ALL_UP", "BREEZE"), CarPanel.homeKeys(listOf("ALL_UP", "BREEZE"), all))

    @Test fun `고른 기능이 하단바에서 모두 빠지면 기본으로 채움`() = assertEquals(
        listOf("AC_POWER", "VENT"), CarPanel.homeKeys(listOf("STEERING"), listOf("AC_POWER", "VENT")).sorted())
}
