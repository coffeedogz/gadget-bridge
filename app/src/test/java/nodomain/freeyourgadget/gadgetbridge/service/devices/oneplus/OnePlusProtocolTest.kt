package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnePlusProtocolTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Frames captured from a real phone <-> OnePlus Watch session.
    private val helloCaptured = hex("aa0e00000101080510b42e18de0728032385")
    private val hrQueryCaptured = hex("aa100000050b08e8e3dbd70610c6caddd706ea9c")

    @Test
    fun helloMatchesCapture() {
        assertArrayEquals(helloCaptured, OnePlusProtocol.HELLO)
    }

    @Test
    fun heartRateQueryMatchesCapture() {
        val built = OnePlusProtocol.frame(
            OnePlusProtocol.SERVICE_FITNESS, OnePlusProtocol.CMD_HR_QUERY,
            Proto.encode(1 to 1794569192L, 2 to 1794599238L)
        )
        // timestamps differ from the capture only in value; layout and CRC must be self-consistent
        val parsed = OnePlusProtocol.Deframer().feed(built).single()
        assertEquals(5, parsed.service)
        assertEquals(11, parsed.command)
        val f = Proto.decode(parsed.body)
        assertEquals(1794569192L, Proto.long(f, 1))
        assertEquals(1794599238L, Proto.long(f, 2))
        // and the captured frame parses with a valid CRC
        val cap = OnePlusProtocol.Deframer().feed(hrQueryCaptured).single()
        assertEquals(11, cap.command)
    }

    @Test
    fun activityPacketMatchesCapture() {
        // 5.10 reply captured from a real watch: 4 minutes of walking, 140 steps in total
        val body = hex("0806108ccee0d7061a08100218272802383c1a0a080110021808280238241a0808021805280238091a0a08081003181828023823")
        val minutes = OnePlusProtocol.parseActivity(body)
        assertEquals(4, minutes.size)
        assertEquals(140, minutes.sumOf { it.steps })
        assertEquals(76, minutes.sumOf { it.distanceMeters })
        assertEquals(7, minutes.sumOf { it.calories })
        val start = Proto.long(Proto.decode(body), 2)!!
        assertEquals(start, minutes[0].timestamp)
        assertEquals(start + 8 * 60, minutes[3].timestamp)
        assertEquals(35, minutes[3].steps)
    }

    @Test
    fun callStateFrame() {
        val body = Proto.encode(1 to 1L, 2 to "+40712345678", 3 to 0L, 9 to 1L, 10 to "Test")
        val msg = OnePlusProtocol.Deframer().feed(
            OnePlusProtocol.frame(OnePlusProtocol.SERVICE_CALL, OnePlusProtocol.CMD_CALL_STATE, body)
        ).single()
        assertEquals(6, msg.service)
        assertEquals(1, msg.command)
        val f = Proto.decode(msg.body)
        assertEquals(1L, Proto.long(f, 1))
        assertEquals("+40712345678", Proto.string(f, 2))
        assertEquals("Test", Proto.string(f, 10))
    }

    @Test
    fun weatherReplies() {
        val spec = nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec()
        spec.location = "Cluj"
        spec.currentTemp = 293 // kelvin
        spec.currentConditionCode = 800
        spec.latitude = 46.77f
        spec.longitude = 23.6f
        val list = Proto.decode(OnePlusWeather.cityList(spec))
        val city = Proto.decode(Proto.bytes(list, 2)!!)
        assertEquals("Cluj", Proto.string(city, 2))
        assertEquals("1", Proto.string(city, 10))
        assertEquals("20", Proto.string(city, 11))
        val detail = Proto.decode(OnePlusWeather.weatherDetail("k", spec))
        assertEquals("k", Proto.string(detail, 2))
        assertEquals(20L, Proto.long(Proto.decode(Proto.bytes(detail, 3)!!), 5))
        val loc = Proto.decode(OnePlusWeather.location(spec))
        assertEquals(java.lang.Double.doubleToLongBits(46.77f.toDouble()), Proto.long(loc, 1))
    }

    @Test
    fun airPressureAndAgpsReplies() {
        val p = Proto.decode(OnePlusWeather.airPressure(1013.25f))
        assertEquals(100000L, Proto.long(p, 1))
        assertEquals(java.lang.Float.floatToIntBits(1013.25f).toLong(), Proto.long(p, 2))
        val a = Proto.decode(OnePlusAgps.unavailable(3))
        assertEquals(100001L, Proto.long(a, 1))
        assertEquals(3L, Proto.long(a, 6))
    }

    @Test
    fun agpsRequestAndFileInfo() {
        // 25.5 captured from the watch (12-05): model AG3335, format "$GL", combo 9 (GPS+GLONASS), time unit 3600
        val r = OnePlusAgps.parseRequest(hex("0a06414733333335120324474c180930901c"))
        assertEquals("AG3335", r.model)
        assertEquals("\$GL", r.format)
        assertEquals(9L, r.combo)
        assertEquals("agps-uri-4", OnePlusAgps.uri(9))
        assertEquals("agps-uri-5", OnePlusAgps.uri(2))
        assertEquals("agps-uri-6", OnePlusAgps.uri(4))

        assertTrue(OnePlusAgps.matches(9, "EPO_GR_3.DAT"))
        assertTrue(OnePlusAgps.matches(9, "epo_gr_3_1.dat"))
        assertTrue(OnePlusAgps.matches(2, "EPO_BDS_3.DAT"))
        assertTrue(OnePlusAgps.matches(4, "EPO_GAL_7.DAT"))
        assertFalse(OnePlusAgps.matches(9, "EPO_GAL_7.DAT"))
        assertFalse(OnePlusAgps.matches(4, "EPO_GR_3.DAT"))
        assertFalse(OnePlusAgps.matches(2, "EPO_BDS_3.DAT.bak"))
        assertFalse(OnePlusAgps.matches(10, "EPO_GR_3.DAT"))

        val info = Proto.decode(OnePlusAgps.fileInfo(9, listOf("EPO_GR_3.DAT" to 1000)))
        assertEquals(100000L, Proto.long(info, 1))
        assertEquals(1000L, Proto.long(info, 2))
        assertEquals(9L, Proto.long(info, 6))
        val file = Proto.decode(Proto.bytes(info, 5)!!)
        assertEquals("EPO_GR_3.DAT", Proto.string(file, 1))
        assertEquals(1000L, Proto.long(file, 2))
    }

    @Test
    fun agpsDownloadedFileCheck() {
        assertEquals(listOf("EPO_GR_3_1.DAT", "EPO_GR_3_2.DAT"), OnePlusAgps.remoteNames(9, mediatek = true))
        assertEquals(listOf("EPO_BDS_3.DAT"), OnePlusAgps.remoteNames(2, mediatek = true))
        assertEquals(listOf("EPO_GR_3.DAT"), OnePlusAgps.remoteNames(9, mediatek = false))
        assertEquals(listOf("EPO_GAL_7.DAT"), OnePlusAgps.remoteNames(4, mediatek = false))
        assertEquals("EPO_GR_3.DAT", OnePlusAgps.localName(9))
        assertTrue(OnePlusAgps.matches(9, OnePlusAgps.localName(9)!!))
        assertTrue(OnePlusAgps.matches(2, OnePlusAgps.localName(2)!!))
        assertTrue(OnePlusAgps.matches(4, OnePlusAgps.localName(4)!!))

        // MediaTek's EPO_GR_3_1.DAT of 2026-12-07: 672 records of 72 bytes, first record at GPS hour 0x064698
        val gr = ByteArray(48384)
        hex("984606").copyInto(gr)
        val start = 1796601600L // 2026-12-07 00:00 UTC
        assertEquals(start, OnePlusAgps.gpsStart(gr))
        assertTrue(OnePlusAgps.isPlausible(9, gr, start + 3600))
        assertTrue(OnePlusAgps.isPlausible(9, gr, start + 3 * 86400))
        assertFalse(OnePlusAgps.isPlausible(9, gr, start + 5 * 86400)) // too old
        assertFalse(OnePlusAgps.isPlausible(9, gr, start - 2 * 86400)) // from the future
        assertFalse(OnePlusAgps.isPlausible(9, gr.copyOf(48383), start)) // not whole records

        val page = "<html><body>403 Forbidden</body></html>".padEnd(2000).toByteArray()
        assertFalse(OnePlusAgps.isPlausible(2, page, start))
        assertFalse(OnePlusAgps.isPlausible(4, ByteArray(100), start))
        assertTrue(OnePlusAgps.isPlausible(2, ByteArray(30312).also { it[0] = 1 }, start))
    }

    /** MediaTek's two 3-day GPS+GLONASS files joined into Zepp's 6-day file (as compared on 2026-12-10). */
    @Test
    fun agpsJoinParts() {
        val part1 = ByteArray(48384).also { hex("e04606").copyInto(it) } // 2026-12-10 00:00 UTC
        val part2 = ByteArray(48384).also { hex("284706").copyInto(it) } // 72 hours later
        assertEquals(OnePlusAgps.gpsStart(part1) + 3 * 86400, OnePlusAgps.gpsStart(part2))
        val joined = OnePlusAgps.joinParts(9, listOf(part1, part2))
        assertEquals(96768, joined.size)
        assertEquals(OnePlusAgps.gpsStart(part1), OnePlusAgps.gpsStart(joined))
        // a second part that does not follow (here: the same days again) is left out
        assertEquals(48384, OnePlusAgps.joinParts(9, listOf(part1, part1)).size)
        assertEquals(48384, OnePlusAgps.joinParts(9, listOf(part1)).size)
        assertEquals(30312, OnePlusAgps.joinParts(2, listOf(ByteArray(30312))).size)
    }

    /** A Zepp OS EPO zip holds the three files, possibly in a folder. */
    @Test
    fun agpsFromZip() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { z ->
            for ((name, content) in listOf("readme.txt" to "x", "epo/EPO_GAL_7.DAT" to "gal", "EPO_GR_3.DAT" to "gr")) {
                z.putNextEntry(java.util.zip.ZipEntry(name))
                z.write(content.toByteArray())
                z.closeEntry()
            }
        }
        val zip = bytes.toByteArray()
        val gal = OnePlusAgps.fromZip(4, zip.inputStream())!!
        assertEquals("EPO_GAL_7.DAT", gal.first)
        assertEquals("gal", String(gal.second))
        assertEquals("gr", String(OnePlusAgps.fromZip(9, zip.inputStream())!!.second))
        assertEquals(null, OnePlusAgps.fromZip(2, zip.inputStream()))
    }

    @Test
    fun deframerHandlesFragmentsAndGarbage() {
        val a = OnePlusProtocol.HELLO
        val d = OnePlusProtocol.Deframer()
        val out = ArrayList<OnePlusProtocol.Message>()
        out += d.feed(byteArrayOf(0x00, 0x13))            // noise
        out += d.feed(a.copyOfRange(0, 5))                // partial
        out += d.feed(a.copyOfRange(5, a.size) + a)       // rest + a second frame
        assertEquals(2, out.size)
        assertEquals(1, out[0].service)
    }

    @Test
    fun badCrcIsRejected() {
        val bad = OnePlusProtocol.HELLO.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertEquals(0, OnePlusProtocol.Deframer().feed(bad).size)
    }

    @Test
    fun protoRoundTrip() {
        val enc = Proto.encode(1 to 4242L, 3 to "org.example", 5 to "Title", 7 to 1794601371L)
        val f = Proto.decode(enc)
        assertEquals(4242L, Proto.long(f, 1))
        assertEquals("org.example", Proto.string(f, 3))
        assertEquals(1794601371L, Proto.long(f, 7))
    }

    private fun packed(vararg v: Long) =
        java.io.ByteArrayOutputStream().also { o -> v.forEach { Proto.writeVarint(o, it) } }.toByteArray()

    @Test
    fun heartRatePacket() {
        val body = Proto.encode(
            1 to 1L, 2 to 1000L,
            3 to Proto.encode(2 to 72L, 3 to 1L),           // minute offset absent = 0
            3 to Proto.encode(1 to 2L, 2 to 80L),
            3 to Proto.encode(1 to 3L, 2 to 0L),            // no reading: dropped
            3 to Proto.encode(1 to 4L, 2 to 300L),          // out of range: dropped
        )
        val readings = OnePlusProtocol.parseHeartRate(body)
        assertEquals(listOf(1000L, 1120L), readings.map { it.timestamp })
        assertEquals(listOf(72, 80), readings.map { it.bpm })
        assertEquals(0, OnePlusProtocol.parseHeartRate(Proto.encode(1 to 1L)).size) // no start
    }

    /** 5.18 as captured from the watch (2026-11-13), offsets in minutes. */
    @Test
    fun restingHeartRatePacket() {
        val body = hex("080110e0fcbad7061a0210521a060878104318011a0708d005103e18021a0508b80810421a0508b817103d" +
            "1a0508d822105d1a0508d023104d1a0508c82410481a0508b826103f1a0508982a10491a0708f02e104218031a05089839104c" +
            "1a0508903a10461a0508b84410481a0508b04510461a0508a846103c")
        val readings = OnePlusProtocol.parseRestingHeartRate(body)
        val start = 1794031200L
        assertEquals(16, readings.size)
        assertEquals(listOf(start, start + 120 * 60, start + 720 * 60), readings.take(3).map { it.timestamp })
        assertEquals(listOf(82, 67, 62), readings.take(3).map { it.bpm })
        assertEquals(start + 9000 * 60, readings.last().timestamp)
        assertEquals(60, readings.last().bpm)
    }

    /** 5.35: the first three items as captured (2026-11-13), plus an empty and an out-of-range reading. */
    @Test
    fun stressPacket() {
        val captured = hex("080110b0b0b9d7061a04100e185a1a06080b101218601a060815100c1858")
        val readings = OnePlusProtocol.parseStress(captured)
        val start = 1794005040L
        assertEquals(listOf(start, start + 11 * 60, start + 21 * 60), readings.map { it.timestamp })
        assertEquals(listOf(14, 18, 12), readings.map { it.stress })

        val body = Proto.encode(
            2 to 1000L,
            3 to Proto.encode(1 to 1L, 2 to 0L, 3 to 50L),   // no reading: dropped
            3 to Proto.encode(1 to 2L, 2 to 120L),           // out of range: dropped
            3 to Proto.encode(1 to 3L, 2 to 45L, 3 to 80L),
        )
        assertEquals(listOf(1180L), OnePlusProtocol.parseStress(body).map { it.timestamp })
        assertEquals(0, OnePlusProtocol.parseStress(Proto.encode(1 to 1L)).size) // no start
    }

    @Test
    fun spo2Packet() {
        val body = Proto.encode(
            1 to 1L, 2 to 2000L,
            3 to Proto.encode(1 to packed(0, 60, 120, 180), 2 to packed(97, 0, 101, 95)),
            3 to Proto.encode(1 to packed(240), 2 to packed(96, 99)),  // arrays of different length: shorter one wins
        )
        val readings = OnePlusProtocol.parseSpo2(body)
        assertEquals(listOf(2000L, 2180L, 2240L), readings.map { it.timestamp })
        assertEquals(listOf(97, 95, 96), readings.map { it.percent })
    }

    @Test
    fun sleepPacket() {
        // one stage byte per minute: 2 light, 3 deep, 1 awake, 2 without data, 1 light
        val body = Proto.encode(1 to 1L, 2 to 3000L, 3 to byteArrayOf(1, 1, 2, 2, 2, 4, 0, 0, 1))
        val runs = OnePlusProtocol.parseSleep(body)
        assertEquals(listOf(3000L, 3120L, 3300L, 3480L), runs.map { it.timestamp })
        assertEquals(listOf(2, 3, 1, 1), runs.map { it.minutes })
        assertEquals(listOf(1, 2, 4, 1), runs.map { it.stage })
    }
}
