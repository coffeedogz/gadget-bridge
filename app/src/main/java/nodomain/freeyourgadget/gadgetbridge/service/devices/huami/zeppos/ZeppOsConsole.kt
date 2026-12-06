/*  Copyright (C) 2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos

import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared log between the Zepp OS command console activity and the device support.
 *
 * The log is only populated while at least one console screen is open (see
 * [acquire]/[release]), so routine device traffic does not build strings and
 * wake up the UI for nothing.
 */
object ZeppOsConsole {
    private const val MAX_LENGTH = 200_000
    private const val REFRESH_MS = 100L

    /** A console line, with the phone time when it was appended. */
    data class Line(val timestamp: Long, val text: String)

    private val buffer = StringBuilder()
    // Lines not yet dispatched to the line listeners, in order
    private val pendingLines = ArrayDeque<Line>()
    private val log = MutableLiveData("")
    private val handler = Handler(Looper.getMainLooper())
    private var publishScheduled = false

    // Number of open console screens; appends are dropped while none is open
    private val activeScreens = AtomicInteger(0)

    // Only mutated and iterated on the main thread
    private val lineListeners = mutableListOf<(Line) -> Unit>()

    private val publish = Runnable {
        val lines: List<Line>
        synchronized(this) {
            publishScheduled = false
            log.value = buffer.toString()
            lines = pendingLines.toList()
            pendingLines.clear()
        }
        for (listener in lineListeners.toList()) {
            for (line in lines) {
                listener(line)
            }
        }
    }

    val output: LiveData<String> get() = log

    /** Call from an activity's onStart, so the console starts capturing. */
    fun acquire() {
        activeScreens.incrementAndGet()
    }

    /** Call from an activity's onStop, matching a previous [acquire]. */
    fun release() {
        activeScreens.decrementAndGet()
    }

    /** Whether a console screen is open and appends will be kept. */
    @JvmStatic
    fun isActive(): Boolean {
        return activeScreens.get() > 0
    }

    @Synchronized
    fun append(line: String) {
        if (activeScreens.get() <= 0) {
            return
        }
        if (buffer.length > MAX_LENGTH) {
            buffer.delete(0, buffer.length - MAX_LENGTH / 2)
        }
        buffer.append(line).append('\n')
        pendingLines.add(Line(System.currentTimeMillis(), line))
        if (!publishScheduled) {
            publishScheduled = true
            handler.postDelayed(publish, REFRESH_MS)
        }
    }

    /**
     * Get per-line events, with the receive time of each line. Listeners are
     * called on the main thread; add and remove them from the main thread too.
     */
    fun addLineListener(listener: (Line) -> Unit) {
        lineListeners.add(listener)
    }

    fun removeLineListener(listener: (Line) -> Unit) {
        lineListeners.remove(listener)
    }

    @Synchronized
    fun clear() {
        buffer.setLength(0)
        pendingLines.clear()
        handler.removeCallbacks(publish)
        publishScheduled = false
        log.value = ""
    }
}
