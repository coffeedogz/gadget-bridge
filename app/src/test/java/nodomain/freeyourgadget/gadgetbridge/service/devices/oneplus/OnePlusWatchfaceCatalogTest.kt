package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.Inflater

class OnePlusWatchfaceCatalogTest {
    @Test
    fun editions() {
        val standard = OnePlusWatchfaceCatalog.faces("01010101", "W301GB_65534").map { it.key }
        assertTrue("W301GB_00001" in standard)
        assertFalse("W301GB_65518" in standard) // Cobalt only
        assertFalse("W301GB_65522" in standard) // Harry Potter only
        assertEquals("W301GB_65534", standard.last()) // photo face, sorted by number
        assertTrue(OnePlusWatchfaceCatalog.faces("01010000", null).any { it.key == "W301GB_65518" })
        assertTrue(OnePlusWatchfaceCatalog.faces("01010400", null).any { it.key == "W301GB_65527" })
        assertEquals(standard.sortedBy { OnePlusWatchface.fileNumber(it) }, standard)
    }

    @Test
    fun builtPackageLayout() {
        val gradient = OnePlusWatchfaceCatalog.byKey("W301GB_00004")!!
        assertEquals(6, gradient.styles)
        val entries = WatchfacePackageReader.parse(OnePlusWatchfaceCatalog.buildPackage(gradient))
        assertEquals((0 until 6).map { "W301GB_00004/res/W301GB_00004_1_$it.png" } + "W301GB_00004/watchFace_config.xml", entries.map { it.path })
        assertEquals("00004", WatchfacePackageReader.configAttribute(entries, "unique_id"))
        assertEquals("6", WatchfacePackageReader.configAttribute(entries, "style_count"))
        assertEquals("Gradient", WatchfacePackageReader.configAttribute(entries, "name_en"))

        val practical = WatchfacePackageReader.parse(OnePlusWatchfaceCatalog.buildPackage(OnePlusWatchfaceCatalog.byKey("W301GB_00012")!!))
        assertEquals("4", WatchfacePackageReader.configAttribute(practical, "widget_count"))
        assertEquals("11", WatchfacePackageReader.configAttribute(practical, "current_widget2"))
    }

    @Test
    fun placeholderPngIsValid() {
        val png = OnePlusWatchfaceCatalog.placeholderPng(454)
        assertEquals(0x89, png[0].toInt() and 0xFF)
        assertEquals("PNG", String(png, 1, 3))
        assertEquals(454, java.nio.ByteBuffer.wrap(png, 16, 4).int) // IHDR width
        assertTrue(png.size < 4096)
        // IDAT inflates to 454 rows of (1 + 454 * 4) bytes
        val idatLen = java.nio.ByteBuffer.wrap(png, 33, 4).int
        val raw = ByteArray(454 * (1 + 454 * 4))
        val inflater = Inflater().apply { setInput(png, 41, idatLen) }
        assertEquals(raw.size, inflater.inflate(raw))
    }

    @Test
    fun firmwareVersion() {
        assertEquals(700704, OnePlusWatchface.romVersionCode("W301GB_11.B.70_0704_202112141814"))
        assertEquals(null, OnePlusWatchface.romVersionCode("1.0.0"))
        assertEquals(null, OnePlusWatchface.romVersionCode(null))
        val old = OnePlusWatchfaceCatalog.faces("01010101", null, 300299).map { it.key }
        assertTrue("W301GB_00015" in old)       // minRom 0
        assertFalse("W301GB_00016" in old)      // minRom 300300
        val mid = OnePlusWatchfaceCatalog.faces("01010101", null, 400000).map { it.key }
        assertTrue("W301GB_00051" in mid)
        assertFalse("W301GB_00054" in mid)      // minRom 650654
        assertEquals(OnePlusWatchfaceCatalog.faces("01010101", null), OnePlusWatchfaceCatalog.faces("01010101", null, 700704))
    }
}
