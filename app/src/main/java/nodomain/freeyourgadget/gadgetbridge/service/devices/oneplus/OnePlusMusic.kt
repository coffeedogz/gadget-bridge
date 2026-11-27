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

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec
import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto

/**
 * The watch's music service (8).
 *
 * Watch -> phone:
 *  - 8.1 control {1 type}: 0 play/pause, 1 previous, 2 next (sent as media keys)
 *  - 8.5 volume step {1 type}: 0 volume down, 1 volume up
 *  - 8.8 info request {1 true}: the watch opened its music screen and asks for the now-playing info
 *  - 8.17 volume {1 current, 2 max}: volume slider, sets the music volume to `current`
 *
 * Phone -> watch:
 *  - 8.3 now playing {1 track, 2 state, 3 volume} on every track, state or volume change.
 *  - 8.9 {1 is playing, 2 now playing, 3 has permission}, the reply to 8.8
 *  - 8.6 (empty) the player closed
 *
 * Track {1 title, 2 artist, 3 album, 4 package, 5 app name, 6 duration, 8 supports play/pause,
 * 9 supports previous, 10 supports next}; state {1: 0 playing, 1 stopped}; the volume uses the phone's music stream
 * steps. Duration and position are not sent.
 */
object OnePlusMusic {
    const val SERVICE = 8
    const val CMD_CONTROL = 1
    const val CMD_VOLUME_STEP = 5
    const val CMD_TOTAL_INFO = 3
    const val CMD_CLOSED = 6
    const val CMD_REQUEST_INFO = 8
    const val CMD_INFO_REPLY = 9
    const val CMD_VOLUME_SET = 17

    /** The Gadgetbridge event for an 8.1 or 8.5 message, null for an unknown action. */
    fun controlEvent(command: Int, body: ByteArray): GBDeviceEventMusicControl.Event? {
        val type = Proto.long(Proto.decode(body), 1) ?: 0L   // proto3 leaves out 0
        return when (command) {
            CMD_CONTROL -> when (type) {
                0L -> GBDeviceEventMusicControl.Event.PLAYPAUSE
                1L -> GBDeviceEventMusicControl.Event.PREVIOUS
                2L -> GBDeviceEventMusicControl.Event.NEXT
                else -> null
            }
            CMD_VOLUME_STEP -> when (type) {
                0L -> GBDeviceEventMusicControl.Event.VOLUMEDOWN
                1L -> GBDeviceEventMusicControl.Event.VOLUMEUP
                else -> null
            }
            else -> null
        }
    }

    /** The volume from an 8.17 message, as (current, max); max is null when the watch leaves it out. */
    fun volume(body: ByteArray): Pair<Int, Int?> {
        val fields = Proto.decode(body)
        return (Proto.long(fields, 1) ?: 0L).toInt() to Proto.long(fields, 2)?.toInt()
    }

    /** The now-playing info for 8.3, and inside the 8.9 reply. Empty and zero fields are left out, as protobuf does. */
    fun totalInfo(music: MusicSpec?, playing: Boolean, volume: Int, maxVolume: Int): ByteArray {
        val playInfo = ArrayList<Pair<Int, Any>>()
        music?.track?.takeIf { it.isNotEmpty() }?.let { playInfo += 1 to it.take(MAX_TITLE) }
        music?.artist?.takeIf { it.isNotEmpty() }?.let { playInfo += 2 to it.take(MAX_ARTIST) }
        music?.album?.takeIf { it.isNotEmpty() }?.let { playInfo += 3 to it.take(MAX_ALBUM) }
        // Gadgetbridge does not know which buttons the player offers; offer all three.
        playInfo += 8 to 1L
        playInfo += 9 to 1L
        playInfo += 10 to 1L
        val state = if (playing) ByteArray(0) else Proto.encode(1 to 1L)
        return Proto.encode(
            1 to Proto.encode(*playInfo.toTypedArray()),
            2 to state,
            3 to Proto.encode(1 to volume.toLong(), 2 to maxVolume.toLong()),
        )
    }

    /** 8.9: the reply to the watch's 8.8 request. */
    fun infoReply(playing: Boolean, totalInfo: ByteArray): ByteArray =
        if (playing) Proto.encode(1 to 1L, 2 to totalInfo, 3 to 1L) else Proto.encode(2 to totalInfo, 3 to 1L)

    /** True when there is nothing to show: no title, artist or album. */
    fun isEmpty(music: MusicSpec?): Boolean =
        music == null || (music.track.isNullOrEmpty() && music.artist.isNullOrEmpty() && music.album.isNullOrEmpty())

    // Maximum string lengths sent to the watch.
    private const val MAX_TITLE = 349
    private const val MAX_ARTIST = 63
    private const val MAX_ALBUM = 99
}
