/*  Copyright (C) 2026 unisonmalt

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
package nodomain.freeyourgadget.gadgetbridge.activities.qcy

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.time.Duration
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.soundpeats.SoundpeatsBandSlider
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqSlider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog

class QcyEqualizerActivityTest : TestBase() {
    private val device = GBDevice("00:00:00:00:00:01", "QCY", null, null, DeviceType.QCY_MELOBUDS_PRO)

    private fun <T : View> find(view: View, type: Class<T>): List<T> {
        val children = if (view is ViewGroup) {
            (0 until view.childCount).flatMap { find(view.getChildAt(it), type) }
        } else {
            emptyList()
        }
        return if (type.isInstance(view)) listOf(type.cast(view)!!) + children else children
    }

    private val prefs by lazy { GBApplication.getDeviceSpecificSharedPrefs(device.address) }
    private lateinit var controller: ActivityController<QcyEqualizerActivity>
    private lateinit var content: View
    private lateinit var sliders: List<SoundpeatsBandSlider>

    override fun setUp() {
        super.setUp()
        prefs.edit().clear()
            .putString("qcy_eq_base", "classic")
            .putInt("qcy_eq_band_31", 8)
            .putInt("qcy_eq_master_gain", -3)
            .commit()

        val intent = Intent(context, QcyEqualizerActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device)
        controller = Robolectric.buildActivity(QcyEqualizerActivity::class.java, intent).setup()
        content = controller.get().findViewById(android.R.id.content)
        sliders = find(content, SoundpeatsBandSlider::class.java)
        sent()
    }

    private fun texts(): List<String> = find(content, TextView::class.java).map { it.text.toString() }

    private fun drag(slider: Int, value: Float, released: Boolean) =
        sliders[slider].onValueChanged!!(value, released)

    /** Returns the settings that were sent to the earbuds since the last call. */
    private fun sent(): List<String?> =
        generateSequence { shadowOf(app).nextStartedService }
            .map { it.getStringExtra(DeviceService.EXTRA_CONFIG) }
            .toList()

    @Test
    fun storedValuesAreShown() {
        assertEquals(QcyEqSlider.entries.size, sliders.size)
        assertEquals(8f, sliders[0].value)
        assertTrue("+8" in texts())
        assertTrue("-3 dB" in texts())
        assertTrue(texts().any { "Classic" in it })
    }

    @Test
    fun changesAreSentWhileDragging() {
        drag(9, 2f, false)
        drag(9, 4.5f, false)
        assertTrue("+5" in texts())
        assertEquals(5, prefs.getInt("qcy_eq_band_16000", 0))
        assertEquals(emptyList<String>(), sent())

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals(listOf("qcy_eq_base"), sent())

        drag(9, -5f, false)
        drag(9, -6f, true)
        assertEquals(-6, prefs.getInt("qcy_eq_band_16000", 0))
        assertEquals(listOf("qcy_eq_base"), sent())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(emptyList<String>(), sent())
    }

    @Test
    fun lastChangeIsSentWhenTheScreenIsClosed() {
        drag(0, 3f, false)
        controller.pause().stop()
        assertEquals(listOf("qcy_eq_base"), sent())
    }

    @Test
    fun presetCanBeSelected() {
        find(content, Button::class.java).first().performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val list = (ShadowDialog.getLatestDialog() as AlertDialog).listView
        assertEquals(6, list.adapter.count)
        list.performItemClick(list, 3, 3)

        assertEquals("rock", prefs.getString("qcy_eq_base", null))
        assertTrue(texts().any { "Rock" in it })
        assertEquals(listOf("qcy_eq_base"), sent())
    }

    @Test
    fun reset() {
        find(content, Button::class.java).last().performClick()
        assertTrue(QcyEqSlider.entries.all { prefs.getInt(it.preferenceKey, 1) == 0 })
        assertEquals(0, prefs.getInt("qcy_eq_master_gain", 1))
        assertTrue(sliders.all { it.value == 0f })
        assertEquals(12, find(content, SeekBar::class.java).single().progress)
        assertEquals("classic", prefs.getString("qcy_eq_base", null))
        assertEquals(listOf("qcy_eq_base"), sent())
    }
}
