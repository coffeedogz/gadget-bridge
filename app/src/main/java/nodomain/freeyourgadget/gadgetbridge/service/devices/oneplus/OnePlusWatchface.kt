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

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import java.util.UUID

/**
 * The watch-face service (13).
 *
 * Every message is `{1 header, 3 body}`; the frame's command equals the header's command. Header `{1 anchor (32 hex
 * chars), 2 command, 3 is ack, 4 protocol version (1 on this watch), 5 device id, 6 error code}`. Each message is answered with an ack: the same header with
 * is_ack set and no body.
 *
 * Commands used here:
 *  - 13.1 watch -> phone: device info (body field 1)
 *  - 13.2 phone -> watch: list request, `{12 {1 force 1, 2: 2}}`
 *  - 13.3 watch -> phone: the face list, `{5 {1 current, 2 max count, 5 repeated face}}`
 *  - 13.4 both ways: face event `{2 {1 type: 0 set current, 1 add, 2 delete, 3 sort, 2 repeated face}}`
 *  - 13.15 phone -> watch: space check `{7 {1 file size, 2 file type 1, 3 file id}}` before sending a face
 *  - 13.16 watch -> phone: its answer `{8 {1 file id, 2 result: 1 ok, 2 low battery, 3 no space}}`
 *  - 13.17 watch -> phone: install result `{9 {1 id, 2 result: 0 check failed, 1 check ok, 2 installing, 3 installed, 4 failed}}`;
 *    the W301GB fills the id with the transfer's file id and sends 1, 2, 3 right after the file arrives
 *
 * Installing: 13.15, wait for 13.16 result 1, send the package over file transfer with uri [UPLOAD_URI] and service
 * id 13 (file name = the file id), then 13.4 event 1 (add) with `{1 key, 18 is current}`; the watch answers with 13.17.
 *
 * Face `{1 key, 2 version, 3 name (bytes), 4 English name, 9 position, 16 style, 18 is current, 22 is hidden,
 * 23 package name}`.
 */
object OnePlusWatchface {
    const val SERVICE = 13
    const val CMD_DEVICE_INFO = 1
    const val CMD_SYNC_REQUEST = 2
    const val CMD_SYNC = 3
    const val CMD_BASE_EVENT = 4
    const val CMD_ASK_STATUS = 15
    const val CMD_ASK_STATUS_RESULT = 16
    const val CMD_INSTALL_RESULT = 17
    const val PROTOCOL_VERSION = 1L
    const val UPLOAD_URI = "WF://wf/add"
    const val EVENT_SET_CURRENT = 0
    const val EVENT_ADD = 1
    const val EVENT_DELETE = 2
    /** Changes the style of the face that is already current (instead of event 0). */
    const val EVENT_CHANGE_STYLE = 4
    const val ASK_OK = 1
    const val ASK_LOW_BATTERY = 2
    const val ASK_NO_SPACE = 3
    const val INSTALL_CHECK_FAILED = 0
    const val INSTALL_DONE = 3
    const val INSTALL_FAILED = 4
    private const val NAME_PREFIX = "wf_name-"

    class Message(val command: Int, val anchor: String, val isAck: Boolean, val errorCode: Long, val body: List<Pair<Int, Any>>)

    data class Face(
        val unique: String,
        val version: String,
        val name: String,
        val style: Int,
        val position: Int,
        val isCurrent: Boolean,
        val isHidden: Boolean,
    ) {
        /** Gadgetbridge identifies apps by UUID; the face key is turned into a stable one. */
        val uuid: UUID get() = uuidOf(unique)
    }

    /**
     * [album] and [outfit] are the keys of the built-in photo and outfit faces (face-list fields 3 and 4, e.g.
     * W301GB_65534 / W301GB_65533). They have no package: the watch adds them back when set as current.
     */
    class FaceList(val current: String?, val maxCount: Int, val faces: List<Face>, val album: String?, val outfit: String?)

    /** The file number of a face key ("W301GB_00028" -> 28), for sorting; keys without one sort last. */
    fun fileNumber(unique: String): Long = unique.substringAfterLast('_').toLongOrNull() ?: Long.MAX_VALUE

    fun uuidOf(unique: String): UUID = UUID.nameUUIDFromBytes(("oneplus-wf:$unique").toByteArray(Charsets.UTF_8))

    fun newAnchor(): String = UUID.randomUUID().toString().replace("-", "")

    private fun header(command: Int, anchor: String, ack: Boolean): ByteArray {
        val fields = ArrayList<Pair<Int, Any>>()
        fields.add(1 to anchor)
        fields.add(2 to command.toLong())
        if (ack) fields.add(3 to 1L)
        fields.add(4 to PROTOCOL_VERSION)
        return Proto.encode(*fields.toTypedArray())
    }

    fun message(command: Int, enhanceBody: ByteArray?, anchor: String = newAnchor()): ByteArray =
        if (enhanceBody == null) Proto.encode(1 to header(command, anchor, false))
        else Proto.encode(1 to header(command, anchor, false), 3 to enhanceBody)

    fun ack(msg: Message): ByteArray = Proto.encode(1 to header(msg.command, msg.anchor, true))

    fun syncRequest(): ByteArray = message(CMD_SYNC_REQUEST, Proto.encode(12 to Proto.encode(1 to 1L, 2 to 2L)))

    /**
     * 13.4 event 0 (set current) for one face: `{2 {2 face {1 key, 16 style, 18 true}}}`.
     * Zero values are left out, as protobuf does (event type 0, style 0).
     */
    fun setCurrent(unique: String, style: Int): ByteArray {
        val entity = if (style != 0) Proto.encode(1 to unique, 16 to style.toLong(), 18 to 1L)
        else Proto.encode(1 to unique, 18 to 1L)
        return event(EVENT_SET_CURRENT, entity)
    }

    /** 13.4 event 4: switch the current face to another of its styles. */
    fun changeStyle(unique: String, style: Int): ByteArray {
        val entity = if (style != 0) Proto.encode(1 to unique, 16 to style.toLong(), 18 to 1L)
        else Proto.encode(1 to unique, 18 to 1L)
        return event(EVENT_CHANGE_STYLE, entity)
    }

    private fun event(type: Int, entity: ByteArray): ByteArray {
        val event = if (type != 0) Proto.encode(1 to type.toLong(), 2 to entity) else Proto.encode(2 to entity)
        return message(CMD_BASE_EVENT, Proto.encode(2 to event))
    }

    /** 13.4 event 1: add a face that was just sent, and make it current. */
    fun addFace(unique: String): ByteArray = event(EVENT_ADD, Proto.encode(1 to unique, 18 to 1L))

    /** 13.4 event 2: remove a face (only the key is needed). */
    fun deleteFace(unique: String): ByteArray = event(EVENT_DELETE, Proto.encode(1 to unique))

    fun askStatus(fileSize: Int, fileUnique: String): ByteArray =
        message(CMD_ASK_STATUS, Proto.encode(7 to Proto.encode(1 to fileSize.toLong(), 2 to 1L, 3 to fileUnique)))

    /** (file_unique, result) of a 13.16. */
    fun parseAskStatusResult(body: List<Pair<Int, Any>>): Pair<String, Int>? {
        val r = Proto.bytes(body, 8)?.let { Proto.decode(it) } ?: return null
        return (Proto.string(r, 1) ?: "") to (Proto.long(r, 2) ?: 0L).toInt()
    }

    /** (wf_unique, result) of a 13.17. */
    fun parseInstallResult(body: List<Pair<Int, Any>>): Pair<String, Int>? {
        val r = Proto.bytes(body, 9)?.let { Proto.decode(it) } ?: return null
        return (Proto.string(r, 1) ?: "") to (Proto.long(r, 2) ?: 0L).toInt()
    }

    /** (model, sku) from a 13.1 DeviceInfo, e.g. ("W301GB", "01010101"); picks the face list of the watch edition. */
    class DeviceInfo(val model: String?, val sku: String?, val firmware: String?, val screenWidth: Int, val screenHeight: Int)

    /** Model, SKU and firmware from a 13.1 DeviceInfo, e.g. W301GB / 01010101 / W301GB_11.B.70_0704_202112141814. */
    fun parseDeviceInfo(body: List<Pair<Int, Any>>): DeviceInfo? {
        val info = Proto.bytes(body, 1)?.let { Proto.decode(it) } ?: return null
        return DeviceInfo(Proto.string(info, 2), Proto.string(info, 4), Proto.string(info, 7),
            (Proto.long(info, 17) ?: 0L).toInt(), (Proto.long(info, 18) ?: 0L).toInt())
    }

    /**
     * The firmware's version code, compared with a face's minimum (OnePlusWatchfaceTable.Face.minRom):
     * "W301GB_11.B.70_0704_2021..." -> 70 * 10000 + 704 = 700704. Null if the string has another form.
     */
    fun romVersionCode(firmware: String?): Int? {
        val parts = firmware?.split('.') ?: return null
        if (parts.size != 3 || parts[1].length != 1) return null
        val numbers = parts[2].split('_')
        if (numbers.size < 2) return null
        val major = numbers[0].toIntOrNull() ?: return null
        val minor = numbers[1].toIntOrNull() ?: return null
        return major * 10000 + minor
    }

    fun parse(command: Int, data: ByteArray): Message {
        val f = Proto.decode(data)
        val h = Proto.bytes(f, 1)?.let { Proto.decode(it) } ?: emptyList()
        val body = Proto.bytes(f, 3)?.let { Proto.decode(it) } ?: emptyList()
        return Message(
            (Proto.long(h, 2) ?: command.toLong()).toInt(),
            Proto.string(h, 1) ?: "",
            (Proto.long(h, 3) ?: 0L) != 0L,
            Proto.long(h, 6) ?: 0L,
            body,
        )
    }

    fun parseFace(data: ByteArray): Face {
        val f = Proto.decode(data)
        val unique = Proto.string(f, 1) ?: ""
        // the watch sends names as "wf_name-Gradient"
        val name = (Proto.string(f, 4)?.takeIf { it.isNotBlank() }
            ?: Proto.string(f, 3)?.takeIf { it.isNotBlank() }
            ?: unique).removePrefix(NAME_PREFIX)
        return Face(
            unique = unique,
            version = Proto.string(f, 2) ?: "",
            name = name,
            style = (Proto.long(f, 16) ?: 0L).toInt(),
            position = (Proto.long(f, 9) ?: 0L).toInt(),
            isCurrent = (Proto.long(f, 18) ?: 0L) != 0L,
            isHidden = (Proto.long(f, 22) ?: 0L) != 0L,
        )
    }

    /** The face list of a 13.3, or null if the body has none. */
    fun parseFaceList(body: List<Pair<Int, Any>>): FaceList? {
        val sync = Proto.bytes(body, 5)?.let { Proto.decode(it) } ?: return null
        val faces = Proto.repeated(sync, 5).map { parseFace(it) }.sortedBy { it.position }
        return FaceList(Proto.string(sync, 1), (Proto.long(sync, 2) ?: 0L).toInt(), faces,
            Proto.string(sync, 3)?.takeIf { it.isNotEmpty() }, Proto.string(sync, 4)?.takeIf { it.isNotEmpty() })
    }

    /** The event type and faces of a 13.4. */
    fun parseBaseEvent(body: List<Pair<Int, Any>>): Pair<Int, List<Face>>? {
        val event = Proto.bytes(body, 2)?.let { Proto.decode(it) } ?: return null
        return (Proto.long(event, 1) ?: 0L).toInt() to Proto.repeated(event, 2).map { parseFace(it) }
    }
}
