package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CropTest {
    @Test fun aRegionIsClampedToTheScreen() {
        assertEquals(Crop(100, 200, 300, 400), Crop.of(100, 200, 300, 400, 1080, 2400))
        assertEquals(Crop(900, 2300, 180, 100), Crop.of(900, 2300, 500, 500, 1080, 2400))
        assertEquals("the off-screen part is dropped", Crop(0, 0, 40, 55), Crop.of(-10, -5, 50, 60, 1080, 2400))
    }

    @Test fun noRegionOrAnEmptyOneIsNull() {
        assertNull(Crop.of(null, null, null, null, 1080, 2400))
        assertNull(Crop.of(10, 10, 0, 50, 1080, 2400))
        assertNull(Crop.of(2000, 10, 50, 50, 1080, 2400))
    }
}
