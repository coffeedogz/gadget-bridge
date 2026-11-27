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

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * The watch faces that can be installed, and their packages, built by Gadgetbridge from [OnePlusWatchfaceTable].
 *
 * The W301GB firmware draws every face itself; a package only registers a face on the watch (id, names, styles, widget
 * settings in `watchFace_config.xml`) and carries a preview per style, which the watch does not show (its face picker
 * draws previews from the firmware). So the previews here are plain placeholders. Probed on the watch: a package
 * built this way installs (13.17 result 3) and the watch draws the real face; an id the firmware does not know fails.
 */
object OnePlusWatchfaceCatalog {
    /** Name of the photo face, which has no table entry: it is in the firmware and needs no package. */
    private const val PHOTO_FACE_NAME = "Photo"
    private const val PREVIEW_SIZE = 454

    /** [table] is null for the photo face; [builtIn]: installing only makes it current. */
    data class Face(val key: String, val name: String, val styles: Int, val builtIn: Boolean = false, val table: OnePlusWatchfaceTable.Face? = null) {
        val uuid get() = OnePlusWatchface.uuidOf(key)
    }

    /**
     * The faces offered for this watch edition, by file number; with [albumKey], the photo face too. With [romCode]
     * (OnePlusWatchface.romVersionCode), faces that need newer firmware are left out; unknown firmware offers all of
     * them.
     */
    fun faces(sku: String?, albumKey: String?, romCode: Int? = null): List<Face> {
        val out = OnePlusWatchfaceTable.forSku(sku).filter { romCode == null || it.minRom <= romCode }
            .map { Face(it.key, it.nameEn, it.styles, table = it) }.toMutableList()
        if (albumKey != null) out.add(Face(albumKey, PHOTO_FACE_NAME, 1, builtIn = true))
        return out.sortedBy { OnePlusWatchface.fileNumber(it.key) }
    }

    fun byKey(key: String): OnePlusWatchfaceTable.Face? = OnePlusWatchfaceTable.FACES.firstOrNull { it.key == key }

    /**
     * The file id used in 13.15 and as the transfer's file name: 32 hex characters, which the watch reports back in
     * 13.17. Derived from the face key, so it is the same for every install of a face.
     */
    fun fileUnique(key: String): String =
        MessageDigest.getInstance("MD5").digest("file:///android_asset/package/bins/$key.bin".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** `watchFace_config.xml` for a face, in the layout the watch expects. */
    fun config(face: OnePlusWatchfaceTable.Face): String {
        val w = face.widgets
        return """<?xml version="1.0" encoding="UTF-8"?>
<OPPO_watchFace>
	<WF_Description>
		  <Description
			unique_id="${"%05d".format(face.number)}"
			style_count="${face.styles}"
			current_style="0"
			widget_count="${w[0]}"
			current_widget="${w[1]}"
			current_widget1="${w[2]}"
			current_widget2="${w[3]}"
			current_widget3="${w[4]}"
			image_count="${w[5]}"
			current_image="0"
			time_type="1"
			date_type="2"
			name_cn="${xml(face.nameCn)}"
			name_en="${xml(face.nameEn)}"
			name_hw="${xml(face.nameHw)}"
			name_tw="${xml(face.nameTw)}"
		  />
	</WF_Description>
</OPPO_watchFace>"""
    }

    /** The package for a face: one placeholder preview per style and the config. */
    fun buildPackage(face: OnePlusWatchfaceTable.Face): ByteArray {
        val preview = placeholderPng(PREVIEW_SIZE)
        val entries = (0 until face.styles).map { style ->
            OnePlusWatchfacePackage.Entry("${face.key}/res/${face.key}_1_$style.png", preview)
        } + OnePlusWatchfacePackage.Entry("${face.key}/${OnePlusWatchfacePackage.CONFIG_NAME}", config(face).toByteArray(Charsets.UTF_8))
        return OnePlusWatchfacePackage.build(entries)
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    /** An opaque black RGBA PNG of [size] x [size] (well under 1 KB). */
    fun placeholderPng(size: Int): ByteArray {
        val stride = size * 4 + 1 // filter byte + RGBA
        val raw = ByteArray(stride * size)
        for (y in 0 until size) {
            for (x in 0 until size) raw[y * stride + 1 + x * 4 + 3] = 0xFF.toByte()
        }
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val idat = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!deflater.finished()) idat.write(buf, 0, deflater.deflate(buf))
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            val typeAndData = type.toByteArray(Charsets.US_ASCII) + data
            out.write(typeAndData)
            out.write(ByteBuffer.allocate(4).putInt(CRC32().apply { update(typeAndData) }.value.toInt()).array())
        }
        // width, height, bit depth 8, colour type 6 (RGBA), compression, filter, interlace
        chunk("IHDR", ByteBuffer.allocate(13).putInt(size).putInt(size).put(8).put(6).put(0).put(0).put(0).array())
        chunk("IDAT", idat.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
}
