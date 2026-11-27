/*  Copyright (C) 2026 sbutnari

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.util.CheckSums
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A watch-face package (`.bin`), an "oppo" container, all little-endian:
 * - header, 32 bytes: magic "oppo", u32 version (4), u32 payload length (file size - 32), u32 entry count,
 *   u16 CRC of everything after the header, zero padding;
 * - one 74-byte entry per file: 64-byte zero-padded path, u32 offset (from the file start), u32 size, u16 CRC of the file;
 * - the files.
 * CRCs are CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF). A W301GB package holds `<key>/res/<key>_1_<style>.png`
 * previews and `<key>/watchFace_config.xml`; the face itself is drawn by the watch firmware.
 */
object OnePlusWatchfacePackage {
    val MAGIC = "oppo".toByteArray(Charsets.US_ASCII)
    const val HEADER_SIZE = 32
    const val ENTRY_SIZE = 74
    const val NAME_SIZE = 64
    const val CONFIG_NAME = "watchFace_config.xml"

    class Entry(val path: String, val data: ByteArray)

    /** CRC-16/CCITT-FALSE: CCITT polynomial, initial value 0xFFFF. */
    fun crc16(data: ByteArray, from: Int = 0, to: Int = data.size): Int = CheckSums.crc16_ccitt(data, from, to, 0xFFFF)

    /** Builds a package. */
    fun build(entries: List<Entry>): ByteArray {
        val tableEnd = HEADER_SIZE + entries.size * ENTRY_SIZE
        val table = ByteBuffer.allocate(entries.size * ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val files = ByteArrayOutputStream()
        for (e in entries) {
            val name = e.path.toByteArray(Charsets.UTF_8).copyOf(NAME_SIZE)
            table.put(name)
            table.putInt(tableEnd + files.size())
            table.putInt(e.data.size)
            table.putShort(crc16(e.data).toShort())
            files.write(e.data)
        }
        val body = table.array() + files.toByteArray()
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put(MAGIC).putInt(4).putInt(body.size).putInt(entries.size).putShort(crc16(body).toShort())
        return header.array() + body
    }
}
