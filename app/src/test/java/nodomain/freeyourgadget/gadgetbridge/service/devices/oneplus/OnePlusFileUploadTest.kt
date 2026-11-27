package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class OnePlusFileUploadTest {
    private val sent = ArrayList<Pair<Int, List<Pair<Int, Any>>>>()
    private val ft = OnePlusFileTransfer({ cmd, body -> sent.add(cmd to Proto.decode(body)) }, { _, _ -> })
    private var done: Long? = null
    private val listener = object : OnePlusFileTransfer.UploadListener {
        override fun onProgress(sent: Int, total: Int) {}
        override fun onDone(state: Long) { done = state }
    }

    @Test
    fun sendsOfferChunksAndComplete() {
        val data = ByteArray(2500) { (it * 7).toByte() }
        assertTrue(ft.upload(data, "WF://wf/add", "abc", 13, listener))
        assertFalse(ft.upload(data, "x", "y", 13, listener))
        val (cmd, offer) = sent.removeAt(0)
        assertEquals(OnePlusFileTransfer.CMD_SEND, cmd)
        val id = Proto.long(offer, 1)!!
        assertEquals("WF://wf/add", Proto.string(offer, 4))
        assertEquals("abc", Proto.string(offer, 5))
        assertEquals(2500L, Proto.long(offer, 6))
        assertEquals(13L, Proto.long(offer, 8))
        assertEquals(16, Proto.bytes(offer, 7)!!.size)

        // the watch answers with its own buffer size, which is used even when bigger than the offer (5120 on the W301GB)
        ft.handle(OnePlusFileTransfer.CMD_SEND or 0x80, Proto.encode(1 to id, 10 to 1024L))
        val received = ByteArrayOutputStream()
        var index = 0L
        while (true) {
            val (c, f) = sent.removeAt(0)
            if (c == OnePlusFileTransfer.CMD_COMPLETE) break
            assertEquals(OnePlusFileTransfer.CMD_CHUNK, c)
            assertEquals(index, Proto.long(f, 4) ?: 0L)
            received.write(Proto.bytes(f, 5)!!)
            assertEquals(received.size().toLong(), Proto.long(f, 6)) // end point
            ft.handle(OnePlusFileTransfer.CMD_CHUNK or 0x80, Proto.encode(1 to id, 4 to index))
            index++
        }
        assertEquals(3L, index) // 2500 bytes in 1024-byte chunks
        assertArrayEquals(data, received.toByteArray())
        assertEquals(null, done)
        ft.handle(OnePlusFileTransfer.CMD_COMPLETE or 0x80, Proto.encode(1 to id))
        assertEquals(0L, done)
        assertFalse(ft.isUploading)
    }

    @Test
    fun watchRefusal() {
        ft.upload(ByteArray(10), "WF://wf/add", "abc", 13, listener)
        val id = Proto.long(sent[0].second, 1)!!
        ft.handle(OnePlusFileTransfer.CMD_SEND or 0x80, Proto.encode(1 to id, 2 to 501L))
        assertEquals(501L, done)
        assertFalse(ft.isUploading)
    }

    @Test
    fun usesTheWatchBufferEvenWhenBigger() {
        ft.upload(ByteArray(12000), "WF://wf/add", "abc", 13, listener)
        val id = Proto.long(sent.removeAt(0).second, 1)!!
        ft.handle(OnePlusFileTransfer.CMD_SEND or 0x80, Proto.encode(1 to id, 10 to 5120L))
        assertEquals(5120, Proto.bytes(sent.removeAt(0).second, 5)!!.size)
        // a reply without an index after chunk 1 is ignored (no new chunk), the last chunk can be resent
        ft.handle(OnePlusFileTransfer.CMD_CHUNK or 0x80, Proto.encode(1 to id))
        assertEquals(1L, Proto.long(sent.removeAt(0).second, 4))
        ft.handle(OnePlusFileTransfer.CMD_CHUNK or 0x80, Proto.encode(1 to id))
        assertTrue(sent.isEmpty())
        assertTrue(ft.resendLast())
        assertEquals(1L, Proto.long(sent.removeAt(0).second, 4))
    }
}
