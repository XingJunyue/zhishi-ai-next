package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test

/** 小部件液态玻璃的透明度换算。 */
class WidgetGlassTest {
    @Test fun clearMapping() {
        assertEquals(0.75f, WidgetGlass.fillAlpha(0), 0.001f)
        assertTrue(WidgetGlass.fillAlpha(WidgetStyle.CLEAR_DEFAULT) < 0.30f)
        assertTrue(WidgetGlass.fillAlpha(90) < 0.1f)
        assertTrue(WidgetGlass.plateAlpha(90) > WidgetGlass.plateAlpha(0))
        assertTrue(WidgetGlass.shadowAlpha(100, true) <= 1f)
        assertEquals(0.075f, WidgetGlass.fillAlpha(90, true), 0.001f)
        assertEquals(0.35f, WidgetGlass.plateAlpha(90), 0.001f)
        assertEquals(0.10f, WidgetGlass.fillAlpha(100, true), 0.0001f)
        assertEquals(0.30f, WidgetGlass.fillAlpha(100, false), 0.0001f)
        for (d in listOf(true, false)) assertEquals(WidgetGlass.fillAlpha(100, d), WidgetGlass.innerAlpha(100, d), 0.0001f)
        assertEquals(0f, WidgetGlass.plateAlpha(100), 0.0001f)
        assertEquals(0.55f, WidgetGlass.innerAlpha(65, true), 0.0001f)
        assertEquals(WidgetGlass.fillAlpha(100), WidgetGlass.fillAlpha(150), 0.0001f)
    }

    @Test fun nativePalette() {
        assertFalse(Look.LIGHT.dark); assertTrue(Look.DARK.dark)
        assertEquals(0xFFF6F6F4L, Look.LIGHT.bg); assertEquals(0xFF0B0B0DL, Look.DARK.bg)
        assertEquals(0xFFB4791FL, Look.LIGHT.acc); assertEquals(0xFFE9B45CL, Look.DARK.acc)
        assertFalse(Look.darkFor(1, true)); assertTrue(Look.darkFor(2, false))
        assertTrue(Look.darkFor(0, true)); assertFalse(Look.darkFor(0, false))
    }
}
