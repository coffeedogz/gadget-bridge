package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.MessageDigest

class OnePlusWorkoutTest {
    @Test
    fun fileList() {
        val body = Proto.encode(1 to 100L, 2 to 200L, 3 to "a.rpt", 3 to "b", 4 to 1L, 5 to byteArrayOf(0, 3))
        val list = OnePlusWorkout.parseFileList(body)
        assertEquals(listOf("a.rpt", "b"), list.files.map { it.name })
        assertEquals(listOf(OnePlusWorkout.FORMAT_JSON, 3), list.files.map { it.format })
        assertNull(OnePlusWorkout.parse(3, "{}".toByteArray()))
        assertEquals(true, list.moreData)
        // no format list: all JSON
        val plain = OnePlusWorkout.parseFileList(Proto.encode(3 to "x"))
        assertEquals(OnePlusWorkout.FORMAT_JSON, plain.files.single().format)
    }

    @Test
    fun jsonReport() {
        val json = """{"sportId":"id1","sportType":2,"startTime":1000,"endTime":1600,"totalTime":590,"totalDistance":1500,
            |"totalCalories":120,"totalSteps":1800,"avgHeartRate":140,"avgSpeed":393,"timeZone":"Europe/Bucharest"}""".trimMargin()
        val r = OnePlusWorkout.parseJsonReport(json.toByteArray())!!
        assertEquals(2, r.sportType)
        assertEquals(1000L, r.startTime)
        assertEquals(590, r.totalTime)
        assertEquals(1500, r.totalDistance)
        assertEquals(393, r.avgPace)
    }

    /** Layout of the W301GB's sportJson_<id>.txt (shortened from a real outdoor walk). */
    @Test
    fun inlineJsonRecord() {
        val json = """{"sportId":"6af8aeca_0004_0001_0e692115_292","sportType":1,"startTime":1794682570,"endTime":1794683539,
            |"totalSteps":1122,"totalDistance":802,"totalTime":710,"totalCalories":78,"totalHeight":2,"avgHeartRate":115,
            |"avgSpeed":884,"maxSpeed":0,"avgFrequency":94,"achievePercent":0,"timeZone":120,"gameCounts":0,"gameType":0,
            |"extra":"{\"recoveryTime\":1509,\"hrZone\":[114,100,284,1,0],\"maxHeartRate\":139,\"vo2max\":34}",
            |"gpsData":[{"timeStamp":1794682683,"latitude":45.765495,"longitude":21.213035,"speed":0,"state":0},
            |{"timeStamp":652710674,"latitude":45.765575,"longitude":21.213143,"speed":0,"state":0}],
            |"detailData":[{"timeStamp":1794682570,"pace":0,"heartRate":0,"frequency":0,"elevation":-248,"state":1,"distance":0,"stamina":0},
            |{"timeStamp":1794682573,"pace":595,"heartRate":114,"frequency":10,"elevation":-241,"state":0,"distance":5,"stamina":0}]}""".trimMargin()
        val r = OnePlusWorkout.parse(OnePlusWorkout.FORMAT_JSON, json.toByteArray())!!
        assertEquals(1, r.sportType)
        assertEquals(139, r.maxHeartRate)
        assertEquals(2, r.samples.size)
        assertNull(r.samples[0].heartRate)
        assertNull(r.samples[0].pace)
        assertEquals(1, r.samples[0].state)
        assertEquals(595, r.samples[1].pace)
        assertEquals(114, r.samples[1].heartRate)
        assertEquals(10, r.samples[1].cadence)
        assertEquals(-241, r.samples[1].elevation)
        assertEquals(5, r.samples[1].distance)
        assertEquals(2, r.gps.size)
        assertEquals(45.765495, r.gps[0].latitude, 1e-9)
    }

    @Test
    fun fileTransfer() {
        val sent = ArrayList<Pair<Int, ByteArray>>()
        var received: ByteArray? = null
        val ft = OnePlusFileTransfer({ c, b -> sent.add(c to b) }, { _, d -> received = d })
        val content = "hello workout".toByteArray()
        val md5 = MessageDigest.getInstance("MD5").digest(content)
        ft.handle(4, Proto.encode(1 to 7L, 5 to "x.rpt", 6 to content.size.toLong(), 7 to md5, 10 to 4096L))
        assertEquals(132, sent.last().first)
        assertEquals(2048L, Proto.long(Proto.decode(sent.last().second), 10))
        ft.handle(2, Proto.encode(1 to 7L, 4 to 0L, 5 to content.copyOfRange(0, 5), 6 to 5L))
        ft.handle(2, Proto.encode(1 to 7L, 4 to 1L, 5 to content.copyOfRange(5, content.size), 6 to content.size.toLong()))
        val ack = Proto.decode(sent.last().second)
        assertEquals(130, sent.last().first)
        assertEquals(0L, Proto.long(ack, 2) ?: 0L)
        assertEquals(content.size.toLong(), Proto.long(ack, 6))
        ft.handle(3, Proto.encode(1 to 7L))
        assertEquals(131, sent.last().first)
        assertNotNull(received)
        assertArrayEquals(content, received)
    }
}
