package com.example.slideshow.image

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Регрессия бага HEIC с irot: BitmapFactory bounds отдают ispe без поворота
 * (400×300), а ImageDecoder после трансформации — 300×400. Целевой размер
 * должен считаться от ориентированных размеров и сохранять пропорции.
 */
class HeicSizeTest {

    @Test
    fun portraitAfterIrotFitsSquareWithoutDistortion() {
        // Плитка сетки 256×256: 300×400 → 192×256 (ratio 0.75, не 1.33).
        assertEquals(192 to 256, fitWithin(300, 400, 256, 256))
    }

    @Test
    fun landscapeFitsSquareAsBefore() {
        assertEquals(256 to 192, fitWithin(400, 300, 256, 256))
    }

    @Test
    fun portraitIntoLandscapeScreenKeepsItsAspect() {
        // Слайд-шоу: исходник 300×400 в экран 400×300 → 225×300, а не 400×300.
        assertEquals(225 to 300, fitWithin(300, 400, 400, 300))
    }

    @Test
    fun noUpscaleWhenTargetIsLarger() {
        assertEquals(300 to 400, fitWithin(300, 400, 1080, 2400))
        assertEquals(400 to 300, fitWithin(400, 300, 400, 300))
    }

    @Test
    fun longUndefinedTargetIsCappedButNotStretched() {
        assertEquals(3072 to 4096, fitWithin(6000, 8000, 4096, 4096))
    }

    @Test
    fun degenerateSizesDoNotCrash() {
        assertEquals(1 to 1, fitWithin(0, 0, 100, 100))
        assertEquals(400 to 300, fitWithin(400, 300, 0, 0))
    }
}
