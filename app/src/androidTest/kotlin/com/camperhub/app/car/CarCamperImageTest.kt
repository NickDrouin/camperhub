package com.camperhub.app.car

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.camperhub.app.car.CarLevelOverlay.Height.HIGH
import com.camperhub.app.car.CarLevelOverlay.Height.LOW
import com.camperhub.app.car.CarLevelOverlay.Height.NEUTRAL
import com.camperhub.app.state.LevellingEngine.LevelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CarCamperImageTest {
    @Test
    fun shadesOnlySelectedCornersAndClearsWhenUnavailable() {
        val image = CarCamperImage(ApplicationProvider.getApplicationContext())
        val plain = checkNotNull(checkNotNull(image.icon(null).icon).bitmap)
        val overlay = CarLevelOverlay(HIGH, NEUTRAL, NEUTRAL, LOW, LevelState.OUT_OF_LEVEL)
        val shaded = checkNotNull(checkNotNull(image.icon(overlay).icon).bitmap)
        var highChanges = 0
        var lowChanges = 0
        for (y in 0 until plain.height) {
            for (x in 0 until plain.width) {
                if (plain.getPixel(x, y) == shaded.getPixel(x, y)) continue
                when {
                    x < plain.width / 2 && y < plain.height / 2 -> highChanges++
                    x >= plain.width / 2 && y >= plain.height / 2 -> lowChanges++
                    else -> throw AssertionError("Neutral corner changed at $x,$y")
                }
            }
        }
        assertTrue(highChanges > 0)
        assertTrue(lowChanges > 0)
        val cleared = checkNotNull(checkNotNull(image.icon(null).icon).bitmap)
        assertTrue(plain.sameAs(cleared))
        assertEquals(plain.width, shaded.width)
        assertEquals(plain.height, shaded.height)
    }
}
