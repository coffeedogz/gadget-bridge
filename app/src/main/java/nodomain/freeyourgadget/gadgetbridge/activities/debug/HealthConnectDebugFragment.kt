package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity.HealthConnectPreferencesFragment
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.GadgetbridgeDataExporter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncCoordinator
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncRange
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncCursorCodec
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutSync
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

class HealthConnectDebugFragment : AbstractDebugFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setupPreferences()
    }

    private fun setupPreferences() {
        setPreferencesFromResource(R.xml.debug_preferences_health_connect, null)

        onClick(PREF_DEBUG_MANUAL_SYNC_TRIGGER) {
            val uniqueWorkName = "HealthConnectSyncWorker_Debug";
            val syncRequest = OneTimeWorkRequest.Builder(HealthConnectSyncWorker::class.java)
                .addTag(HealthConnectPreferencesFragment.HEALTH_CONNECT_SYNC_WORKER_TAG)
                .build()
            WorkManager.getInstance(requireContext()).enqueueUniqueWork(
                uniqueWorkName,
                ExistingWorkPolicy.KEEP,
                syncRequest
            )

            LOG.debug("Enqueued {} id:{}", uniqueWorkName, syncRequest.id)
        }

        onClick(PREF_DEBUG_RESET_HC_SYNC_STATE) {
            MaterialAlertDialogBuilder(requireActivity())
                .setCancelable(true)
                .setTitle("Reset HC sync state")
                .setMessage("Reset Health Connect sync state? This will allow all data to be re-synced.")
                .setPositiveButton(R.string.ok) { _, _ ->
                    lifecycleScope.launch {
                        val resetSucceeded = withContext(Dispatchers.IO) {
                            try {
                                HealthConnectSyncCoordinator.runSerialized {
                                    GBApplication.acquireDB().use { db ->
                                        db.daoSession.healthConnectSyncStateDao.deleteAll()
                                        db.daoSession.healthConnectSleepSessionDao.deleteAll()
                                        db.daoSession.healthConnectWorkoutSyncFailureDao.deleteAll()
                                    }
                                }
                                true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                LOG.error("Failed to reset Health Connect sync state", e)
                                false
                            }
                        }
                        if (!isAdded) return@launch
                        if (resetSucceeded) {
                            GB.toast("Health Connect sync state reset successfully", Toast.LENGTH_SHORT, GB.INFO)
                            reloadSyncStates()
                            HealthConnectWorkoutSync.notifyStateChanged(requireContext())
                        } else {
                            GB.toast("Failed to reset Health Connect sync state", Toast.LENGTH_LONG, GB.ERROR)
                        }
                    }
                }
                .setNegativeButton(R.string.cancel) { _, _ -> }
                .show()
        }

        onClick(PREF_DEBUG_EXPORT_GB_DATA) {
            runOnDebugDevices("Export data for device", forceDialog = true) { gbDevice ->
                val datePicker = MaterialDatePicker.Builder.datePicker()
                    .setSelection(
                        DateTimeUtils.toUtcDayStartMillis(
                            Instant.now().minus(7, ChronoUnit.DAYS).toEpochMilli()
                        )
                    )
                    .build()
                datePicker.addOnPositiveButtonClickListener { selection ->
                    val startDate = DateTimeUtils.utcMillisToLocalDate(selection)
                    val startInstant = startDate.atStartOfDay(ZoneId.systemDefault()).toInstant()
                    val endInstant = Instant.now()
                    lifecycleScope.launch {
                        try {
                            val file = GadgetbridgeDataExporter.export(gbDevice, startInstant, endInstant)
                            GB.toast("Exported to ${file.name}", Toast.LENGTH_LONG, GB.INFO)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            GB.toast("Export failed: ${e.message}", Toast.LENGTH_LONG, GB.ERROR, e)
                        }
                    }
                }
                datePicker.show(childFragmentManager, "HC_EXPORT_DATE_PICKER")
            }
        }

        reloadSyncStates()
    }

    private fun reloadSyncStates() {
        val devices = GBApplication.app().deviceManager.devices.sortedBy { it.aliasOrName }
        lifecycleScope.launch {
            val statesByDevice = withContext(Dispatchers.IO) {
                GBApplication.acquireDbReadOnly().use { db ->
                    devices.mapNotNull { gbDevice ->
                        val deviceFromDb = DBHelper.findDevice(gbDevice, db.daoSession)
                            ?: return@mapNotNull null
                        val syncStates = db.daoSession.healthConnectSyncStateDao.queryBuilder()
                            .where(HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceFromDb.id))
                            .orderAsc(HealthConnectSyncStateDao.Properties.DataType)
                            .list()
                        syncStates.takeIf { it.isNotEmpty() }?.let { gbDevice to it }
                    }
                }
            }
            if (!isAdded || view == null) return@launch

            removeDynamicPrefs(preferenceScreen)
            for ((gbDevice, syncStates) in statesByDevice) {
                addDynamicCategory(gbDevice.aliasOrName)
                val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                for (state in syncStates) {
                    val cursorMillis = SyncCursorCodec.toEpochMillis(state.lastSyncTimestamp)
                    val zonedDateTime = Instant.ofEpochMilli(cursorMillis)
                        .atZone(ZoneId.systemDefault())

                    addDynamicPref(
                        preferenceScreen,
                        state.dataType,
                        zonedDateTime.format(formatter)
                    ) {
                        val datePicker = MaterialDatePicker.Builder.datePicker()
                            .setSelection(DateTimeUtils.toUtcDayStartMillis(cursorMillis))
                            .setCalendarConstraints(
                                CalendarConstraints.Builder()
                                    .setStart(HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS)
                                    .build()
                            )
                            .build()
                        datePicker.addOnPositiveButtonClickListener { selection ->
                            val selectedDate = DateTimeUtils.utcMillisToLocalDate(selection)
                            val date = DateTimeUtils.dayStart(
                                selectedDate.year,
                                selectedDate.monthValue - 1,
                                selectedDate.dayOfMonth
                            )

                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) {
                                    HealthConnectSyncCoordinator.runSerialized {
                                        GBApplication.acquireDB().use { db ->
                                            val syncStateDao = db.daoSession.healthConnectSyncStateDao
                                            state.lastSyncTimestamp = date.time - 1000L

                                            LOG.info(
                                                "Updating Health Connect sync state for device {}, data type {} to timestamp: {}",
                                                gbDevice.aliasOrName,
                                                state.dataType,
                                                date
                                            )
                                            syncStateDao.insertOrReplace(state)
                                        }
                                    }
                                }
                                if (!isAdded || view == null) return@launch
                                reloadSyncStates()
                                HealthConnectWorkoutSync.notifyStateChanged(requireContext())
                            }
                        }
                        datePicker.show(childFragmentManager, "HC_SYNC_STATE_DATE_PICKER")
                    }
                }
            }
        }
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(HealthConnectDebugFragment::class.java)
        private const val PREF_DEBUG_MANUAL_SYNC_TRIGGER = "pref_debug_manual_sync_trigger"
        private const val PREF_DEBUG_RESET_HC_SYNC_STATE = "pref_debug_reset_hc_sync_state"
        private const val PREF_DEBUG_EXPORT_GB_DATA = "pref_debug_export_gb_data"
    }
}
