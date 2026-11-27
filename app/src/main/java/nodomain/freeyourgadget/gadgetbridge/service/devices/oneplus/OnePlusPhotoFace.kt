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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import java.security.MessageDigest

/**
 * Pictures for the built-in photo (album) face:
 *
 * - each picture is turned upright (EXIF), cropped to the screen's aspect ratio around its centre, scaled to the screen
 *   (454x454) and stored as raw RGB565, low byte first, no header (named `.bmp`, 412232 bytes); fully transparent
 *   pixels are 0;
 * - it is sent over file transfer with uri [UPLOAD_URI] and service id 13, file name `<32 hex chars>.bmp`; the watch
 *   files it under that id;
 * - the watch reports its pictures with `13.5` `{1 event 2, 3 "Album/", 4 repeated id}`, at most
 *   [MAX_PHOTOS]; `13.5 {1 event 1, 2 all, 3 "Album/", 4 ids}` deletes some or all of them (only "all" is used).
 */
object OnePlusPhotoFace {
    const val UPLOAD_URI = "WF://custom"
    const val ALBUM = "Album/"
    const val MAX_PHOTOS = 10
    const val CMD_ALBUM = 5
    const val EVENT_DELETE = 1
    const val EVENT_SYNC = 2
    const val DEFAULT_SIZE = 454

    /** (event type, picture ids) of a 13.5 from the watch; null if the body has no album message. */
    fun parseAlbumEvent(body: List<Pair<Int, Any>>): Pair<Int, List<String>>? {
        val album = Proto.bytes(body, 3)?.let { Proto.decode(it) } ?: return null
        val names = Proto.repeated(album, 4).map { it.toString(Charsets.UTF_8) }
        return (Proto.long(album, 1) ?: 0L).toInt() to names
    }

    /** 13.5 that deletes all pictures. */
    fun deleteAllMessage(): ByteArray =
        OnePlusWatchface.message(CMD_ALBUM, Proto.encode(3 to Proto.encode(1 to EVENT_DELETE.toLong(), 2 to 1L, 3 to ALBUM)))

    /** The picture's id on the watch: MD5 (hex) of the converted pixels, so the same picture is not sent twice. */
    fun photoId(pixels: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(pixels).joinToString("") { "%02x".format(it) }

    /** ARGB pixels (row by row) to RGB565, low byte first, transparent -> 0. */
    fun rgb565(argb: IntArray): ByteArray {
        val out = ByteArray(argb.size * 2)
        for (i in argb.indices) {
            val p = argb[i]
            if ((p ushr 24) == 0) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            out[i * 2 + 1] = ((r and 0xF8) or (g shr 5)).toByte()
            out[i * 2] = (((g shl 3) and 0xE0) or (b shr 3)).toByte()
        }
        return out
    }

    /** Reads a picture and converts it to RGB565 for a [width] x [height] screen; null if it cannot be decoded. */
    fun prepare(context: Context, uri: Uri, width: Int, height: Int): ByteArray? {
        val resolver = context.contentResolver
        // decode at a reduced size first: phone photos are far bigger than the watch screen
        // (with inJustDecodeBounds, decodeStream returns null by design and only fills in the size)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = resolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rotation = try {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        } catch (e: Exception) {
            0
        }
        val upright = if (rotation != 0)
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        else decoded

        // centre crop to the screen's aspect ratio, then scale
        val w = upright.width
        val h = upright.height
        val cropW: Int
        val cropH: Int
        if (w.toLong() * height > h.toLong() * width) {
            cropH = h
            cropW = (h.toLong() * width / height).toInt()
        } else {
            cropW = w
            cropH = (w.toLong() * height / width).toInt()
        }
        val cropped = Bitmap.createBitmap(upright, (w - cropW) / 2, (h - cropH) / 2, cropW, cropH)
        val scaled = Bitmap.createScaledBitmap(cropped, width, height, true)
        val argb = IntArray(width * height)
        scaled.getPixels(argb, 0, width, 0, 0, width, height)
        for (b in setOf(decoded, upright, cropped, scaled)) b.recycle()
        return rgb565(argb)
    }
}
