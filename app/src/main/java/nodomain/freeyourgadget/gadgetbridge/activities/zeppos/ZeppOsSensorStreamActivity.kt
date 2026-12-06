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
package nodomain.freeyourgadget.gadgetbridge.activities.zeppos

import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.ZeppOsConsole
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Log-only GRSP sensor streaming screen.
 *
 * It reuses the developer terminal script engine and keeps a CSV copy of every line
 * received while streaming. Raw samples are diagnostic data, not a health metric.
 *
 * Rows are appended to a cache file as each line is received, so a long capture
 * does not grow unbounded in memory and survives a screen rotation. The capture
 * state is kept at process level on purpose: the watch keeps streaming while
 * the screen rotates, and the rows keep flowing into the same file.
 */
class ZeppOsSensorStreamActivity : AbstractGBActivity() {
    private lateinit var device: GBDevice
    private lateinit var log: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var odr: EditText

    private val sensors = linkedMapOf(
        "gsensor" to R.id.sensorGsensor,
        "gyroscope" to R.id.sensorGyroscope,
        "magnetic" to R.id.sensorMagnetic,
        "barometer" to R.id.sensorBarometer,
        "ppg_2pd" to R.id.sensorPpg,
        "spo2_2pd" to R.id.sensorSpo2,
    )

    private val lineListener: (ZeppOsConsole.Line) -> Unit = { line ->
        if (capturing.get() && line.text.isNotBlank()) {
            captureExecutor.execute {
                try {
                    captureWriter?.let { writer ->
                        writer.write(csvEscape(now(line.timestamp)))
                        writer.write(",")
                        writer.write(csvEscape(line.text))
                        writer.write("\n")
                    }
                } catch (e: Exception) {
                    LOG.warn("Failed to append sensor csv row", e)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE) ?: run {
            finish()
            return
        }

        setContentView(R.layout.activity_zeppos_sensor_stream)
        log = findViewById(R.id.sensorLog)
        logScroll = findViewById(R.id.sensorLogScroll)
        odr = findViewById(R.id.sensorOdr)

        val checkBoxes = sensors.mapValues { (_, id) -> findViewById<CheckBox>(id) }

        findViewById<Button>(R.id.sensorStart).setOnClickListener { startStream(checkBoxes) }
        findViewById<Button>(R.id.sensorStop).setOnClickListener { stopStream() }
        findViewById<Button>(R.id.sensorExport).setOnClickListener { exportCsv() }

        ZeppOsConsole.output.observe(this) { text ->
            log.text = text
            logScroll.post { logScroll.smoothScrollTo(0, log.height) }
        }
    }

    override fun onStart() {
        super.onStart()
        ZeppOsConsole.acquire()
        ZeppOsConsole.addLineListener(lineListener)
    }

    override fun onStop() {
        super.onStop()
        ZeppOsConsole.removeLineListener(lineListener)
        ZeppOsConsole.release()
        if (isFinishing) {
            stopCapture()
        }
    }

    private fun startStream(checkBoxes: Map<String, CheckBox>) {
        val selected = checkBoxes.filterValues { it.isChecked }.keys
        if (selected.isEmpty()) {
            Toast.makeText(this, R.string.zepp_os_sensor_stream_no_sensors, Toast.LENGTH_SHORT).show()
            return
        }

        val odrValue = odr.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1
        ZeppOsConsole.clear()
        startCapture()

        val script = buildString {
            append("endpoint=0025\n")
            append("encrypted=false\n")
            append("delay=500\n")
            append("interpret=grsp\n")
            append("grsp_desc\n")
            append("wait=1000\n")
            append("grsp_start=")
            append(selected.joinToString(","))
            append(",odr=")
            append(odrValue)
        }
        runScript(script)
    }

    private fun stopStream() {
        runScript(
            "endpoint=0025\n" +
                "encrypted=false\n" +
                "delay=500\n" +
                "interpret=grsp\n" +
                "grsp_stop"
        )
        stopCapture()
    }

    private fun runScript(script: String) {
        val options = Bundle().apply { putString("console_script", script) }
        GBApplication.deviceService(device).onTestNewFunction(options)
        Toast.makeText(this, R.string.zepp_os_console_started, Toast.LENGTH_SHORT).show()
    }

    /**
     * Start a new capture: one CSV row per console line, written to a cache file
     * as it arrives. The previous capture is replaced.
     */
    private fun startCapture() {
        stopCapture()
        capturing.set(true)
        val file = File(cacheDir, "zepp-os-sensors.csv")
        captureFile = file
        captureExecutor.execute {
            try {
                val writer = BufferedWriter(
                    OutputStreamWriter(FileOutputStream(file), StandardCharsets.UTF_8)
                )
                writer.write("captured_at,line\n")
                captureWriter = writer
            } catch (e: Exception) {
                LOG.warn("Failed to start sensor csv capture", e)
                capturing.set(false)
                captureFile = null
            }
        }
    }

    private fun stopCapture() {
        if (!capturing.getAndSet(false)) {
            return
        }
        val writer = captureWriter
        captureWriter = null
        captureExecutor.execute {
            try {
                writer?.close()
            } catch (e: Exception) {
                LOG.warn("Failed to close sensor csv capture", e)
            }
        }
    }

    private fun exportCsv() {
        val file = captureFile
        if (file == null || !file.exists() || file.length() == 0L) {
            Toast.makeText(this, R.string.zepp_os_sensor_stream_no_log, Toast.LENGTH_SHORT).show()
            return
        }

        try {
            AndroidUtils.shareFile(this, file, "text/csv")
        } catch (e: Exception) {
            Toast.makeText(this, R.string.zepp_os_sensor_stream_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun now(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date(timestamp))

    private fun csvEscape(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(ZeppOsSensorStreamActivity::class.java)

        // Capture state is process-level so it survives activity recreation
        private val capturing = AtomicBoolean(false)
        private val captureExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "ZeppOsSensorCsv").apply { isDaemon = true }
        }

        @Volatile
        private var captureWriter: BufferedWriter? = null

        @Volatile
        private var captureFile: File? = null
    }
}
