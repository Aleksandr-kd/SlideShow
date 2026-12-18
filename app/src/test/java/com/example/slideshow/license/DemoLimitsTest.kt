package com.example.slideshow.license

import org.junit.Assert.assertEquals
import org.junit.Test

/** 62.1: демо-лимит — не больше 10 фото (блок 58.3). */
class DemoLimitsTest {

    @Test
    fun `демо-лимит равен 10`() {
        assertEquals(10, DemoLimits.PHOTO_LIMIT)
    }
}
