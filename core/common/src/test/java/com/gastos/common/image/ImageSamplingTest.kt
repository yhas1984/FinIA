package com.gastos.common.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageSamplingTest {

    @Test
    fun `small images keep native sample`() {
        assertEquals(1, calculateImageSampleSize(width = 1024, height = 768, maxDimension = 1024))
        assertEquals(1, calculateImageSampleSize(width = 800, height = 1000, maxDimension = 1024))
        assertEquals(1, calculateImageSampleSize(width = 600, height = 600, maxDimension = 1024))
    }

    @Test
    fun `large images pick the smallest power of two within the limit`() {
        assertEquals(4, calculateImageSampleSize(width = 4000, height = 3000, maxDimension = 1024))
        assertEquals(16, calculateImageSampleSize(width = 12000, height = 9000, maxDimension = 1280))
        assertEquals(2, calculateImageSampleSize(width = 2000, height = 4000, maxDimension = 2048))
        assertEquals(2, calculateImageSampleSize(width = 4000, height = 3000, maxDimension = 2048))
    }

    @Test
    fun `invalid dimensions are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            calculateImageSampleSize(width = 0, height = 100, maxDimension = 1024)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateImageSampleSize(width = 100, height = 100, maxDimension = 0)
        }
    }
}
