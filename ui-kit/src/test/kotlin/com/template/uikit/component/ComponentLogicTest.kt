package com.template.uikit.component

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ComponentLogicTest {

    @Test
    fun parseHexColor_acceptsThreeAndSixDigitHexOnly() {
        assertNotNull(parseHexColor("#F44C26"))
        assertNotNull(parseHexColor("f44c26"))
        assertNotNull(parseHexColor("#abc"))
        assertNull(parseHexColor("#-00001"))
        assertNull(parseHexColor("#+12345"))
        assertNull(parseHexColor("#GGGGGG"))
        assertNull(parseHexColor(""))
        assertNull(parseHexColor("#1234"))
    }

    @Test
    fun clampZoomOffset_keepsPanWithinScaledBounds() {
        // scale 2 over a 200x100 box allows +/-100 x and +/-50 y.
        assertEquals(Offset.Zero, clampZoomOffset(Offset(500f, -500f), 1f, 200f, 100f))
        assertEquals(
            Offset(100f, -50f),
            clampZoomOffset(Offset(500f, -500f), 2f, 200f, 100f),
        )
        assertEquals(
            Offset(-30f, 20f),
            clampZoomOffset(Offset(-30f, 20f), 2f, 200f, 100f),
        )
        assertEquals(Offset.Zero, clampZoomOffset(Offset(10f, 10f), 2f, 0f, 0f))
    }
}
