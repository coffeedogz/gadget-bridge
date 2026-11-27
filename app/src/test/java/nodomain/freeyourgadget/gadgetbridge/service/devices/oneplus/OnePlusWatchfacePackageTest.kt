package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads a watch-face package back, checking sizes and CRCs; test only (the driver only builds packages). */
internal object WatchfacePackageReader {
    fun parse(data: ByteArray): List<OnePlusWatchfacePackage.Entry> {
        val p = OnePlusWatchfacePackage
        require(data.size >= p.HEADER_SIZE && data.copyOfRange(0, 4).contentEquals(p.MAGIC)) { "not a watch-face package" }
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(b.getInt(8) == data.size - p.HEADER_SIZE) { "wrong length" }
        val count = b.getInt(12)
        require(p.crc16(data, p.HEADER_SIZE) == (b.getShort(16).toInt() and 0xFFFF)) { "header CRC mismatch" }
        return (0 until count).map { i ->
            val at = p.HEADER_SIZE + i * p.ENTRY_SIZE
            var end = at
            while (end < at + p.NAME_SIZE && data[end] != 0.toByte()) end++
            val path = String(data, at, end - at, Charsets.UTF_8)
            val offset = b.getInt(at + p.NAME_SIZE)
            val size = b.getInt(at + p.NAME_SIZE + 4)
            require(p.crc16(data, offset, offset + size) == (b.getShort(at + p.NAME_SIZE + 8).toInt() and 0xFFFF)) { "CRC mismatch in $path" }
            OnePlusWatchfacePackage.Entry(path, data.copyOfRange(offset, offset + size))
        }
    }

    /** An attribute of the config's `<Description .../>`, e.g. "name_en" or "style_count". */
    fun configAttribute(entries: List<OnePlusWatchfacePackage.Entry>, name: String): String? {
        val xml = entries.firstOrNull { it.path.endsWith("/${OnePlusWatchfacePackage.CONFIG_NAME}") }
            ?.data?.toString(Charsets.UTF_8) ?: return null
        return Regex("""\b$name\s*=\s*"([^"]*)"""").find(xml)?.groupValues?.get(1)
    }
}

class OnePlusWatchfacePackageTest {
    private val config = """<?xml version="1.0" encoding="UTF-8"?>
<OPPO_watchFace><WF_Description><Description unique_id="00004" style_count="6" name_cn="x" name_en="Gradient" /></WF_Description></OPPO_watchFace>"""

    @Test
    fun crc16Variants() {
        // check values of CRC-16/CCITT-FALSE and CRC-16/XMODEM
        assertEquals(0x29B1, OnePlusWatchfacePackage.crc16("123456789".toByteArray()))
        assertEquals(0x31C3, OnePlusProtocol.crc16Xmodem("123456789".toByteArray()))
    }

    @Test
    fun roundTrip() {
        val data = OnePlusWatchfacePackage.build(listOf(
            OnePlusWatchfacePackage.Entry("W301GB_00004/res/W301GB_00004_1_0.png", ByteArray(300) { it.toByte() }),
            OnePlusWatchfacePackage.Entry("W301GB_00004/watchFace_config.xml", config.toByteArray()),
        ))
        assertEquals("oppo", String(data, 0, 4))
        assertEquals(32 + 2 * 74 + 300 + config.length, data.size)
        val entries = WatchfacePackageReader.parse(data)
        assertEquals(listOf("W301GB_00004/res/W301GB_00004_1_0.png", "W301GB_00004/watchFace_config.xml"), entries.map { it.path })
        assertArrayEquals(ByteArray(300) { it.toByte() }, entries[0].data)
        assertEquals("Gradient", WatchfacePackageReader.configAttribute(entries, "name_en"))
        assertEquals("6", WatchfacePackageReader.configAttribute(entries, "style_count"))
    }
}
