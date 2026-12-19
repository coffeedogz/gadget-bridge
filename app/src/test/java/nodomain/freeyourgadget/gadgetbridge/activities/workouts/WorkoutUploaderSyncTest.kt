package nodomain.freeyourgadget.gadgetbridge.activities.workouts

import android.content.Context
import android.net.Uri
import androidx.fragment.app.Fragment
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.WorkoutUpload
import nodomain.freeyourgadget.gadgetbridge.externalservices.AuthStyle
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Date

/**
 * Covers how [WorkoutUploader.syncWorkout] treats a workout recorded under an id the service no
 * longer knows, and an upload whose name and type the service did not take.
 */
class WorkoutUploaderSyncTest : TestBase() {

    private class FakeTarget : WorkoutUploadTarget {
        val lookedUp = mutableListOf<String>()
        var uploads = 0

        /** Ids that name nothing on the service any more. */
        var outdatedIds = emptySet<String>()
        var relocation: RemoteRelocation = RemoteRelocation.Gone

        /** Whether the service takes the name and type it is sent. */
        var metadataTaken = true

        override val id = "fake"
        override val nameRes = R.string.service_name_endurain
        override val authStyle = AuthStyle.API_TOKEN
        override val service = 99
        override val capabilities = UploadCapabilities(
            formats = listOf(WorkoutPayloadFormat.FIT),
            activity = setOf(RemoteOp.CREATE, RemoteOp.READ),
            metadata = setOf(RemoteOp.UPDATE),
            media = emptySet()
        )

        override fun isLoggedIn(context: Context) = true
        override fun showSetup(fragment: Fragment) = Unit
        override fun logout(context: Context) = true
        override fun onLoginCallback(context: Context, uri: Uri) = Unit
        override fun activityUrl(context: Context, remoteActivityId: String): String? = null

        override fun upload(context: Context, summary: BaseActivitySummary, payload: File): WorkoutUploader.UploadResult {
            uploads++
            return WorkoutUploader.UploadResult(true, "new-$uploads", null, metadataApplied = metadataTaken)
        }

        override fun updateMetadata(context: Context, remoteActivityId: String, summary: BaseActivitySummary) =
            if (metadataTaken) MetadataUpdateResult.Updated else MetadataUpdateResult.Failed()

        override fun lookupRemote(context: Context, remoteActivityId: String): RemoteLookup {
            lookedUp.add(remoteActivityId)
            return RemoteLookup.PRESENT
        }

        override fun isRemoteIdOutdated(context: Context, remoteActivityId: String) =
            remoteActivityId in outdatedIds

        override fun relocate(context: Context, summary: BaseActivitySummary, row: WorkoutUpload) = relocation
    }

    private val summary = BaseActivitySummary().apply {
        id = 1L
        startTime = Date(1_790_000_000_000L)
        endTime = Date(1_790_001_800_000L)
        activityKind = ActivityKind.RUNNING.code
    }

    private val device by lazy { createDummyGDevice("00:00:00:00:00:01") }

    /** Records [summary] as uploaded to [target] under `old`, in step with the workout as it is. */
    private fun recordInStep(target: FakeTarget) {
        WorkoutUploadStore.recordSuccess(
            1L, target.service, "old", null,
            sourceHash = WorkoutUploadStore.sourceHashOf(summary),
            payloadHash = WorkoutUploader.payloadHashFor(target, summary)
        )
    }

    private fun sync(target: WorkoutUploadTarget, verifyRemote: Boolean) =
        WorkoutUploader.syncWorkout(getContext(), device, null, target, summary, verifyRemote = verifyRemote)

    private fun row(target: WorkoutUploadTarget) =
        WorkoutUploadStore.rowsForSummaries(listOf(1L))[1L]?.get(target.service)

    @Test
    fun anIdThatNamesNothingAnyMoreIsUploadedAgainWithoutAsking() {
        val target = FakeTarget().apply { outdatedIds = setOf("old") }
        recordInStep(target)

        assertEquals(WorkoutUploader.SyncOutcome.Uploaded(), sync(target, verifyRemote = true))
        assertTrue(target.lookedUp.isEmpty())
        assertEquals(1, target.uploads)
        assertEquals("new-1", row(target)?.remoteActivityId)
    }

    /** The background worker re-syncs a changed workout directly, without [WorkoutUploader.syncWorkout]. */
    @Test
    fun aChangedWorkoutWhoseIdNamesNothingIsUploadedAgainOnResync() {
        val target = FakeTarget().apply { outdatedIds = setOf("old") }
        WorkoutUploadStore.recordSuccess(1L, target.service, "old", null, sourceHash = "changed since")
        val recorded = row(target)!!

        assertEquals(
            WorkoutUploader.SyncOutcome.Uploaded(),
            WorkoutUploader.resyncWorkout(
                getContext(), device, null, target, summary, recorded, WorkoutUploadStore.sourceHashOf(summary)
            )
        )
        assertEquals(1, target.uploads)
        assertEquals("new-1", row(target)?.remoteActivityId)
    }

    @Test
    fun anActivityFoundAgainUnderItsNewIdIsNotUploadedAgain() {
        val target = FakeTarget().apply {
            outdatedIds = setOf("old")
            relocation = RemoteRelocation.Moved("moved", null)
        }
        recordInStep(target)

        assertEquals(WorkoutUploader.SyncOutcome.AlreadyInStep, sync(target, verifyRemote = false))
        assertEquals(0, target.uploads)
        assertEquals("moved", row(target)?.remoteActivityId)
        assertEquals(WorkoutUploadStore.sourceHashOf(summary), row(target)?.sourceHash)
    }

    @Test
    fun aChangedWorkoutFoundAgainIsResyncedOntoItsNewId() {
        val target = FakeTarget().apply {
            outdatedIds = setOf("old")
            relocation = RemoteRelocation.Moved("moved", null)
        }
        WorkoutUploadStore.recordSuccess(1L, target.service, "old", null, sourceHash = "changed since")

        assertEquals(
            WorkoutUploader.SyncOutcome.Resynced(null),
            WorkoutUploader.resyncWorkout(
                getContext(), device, null, target, summary, row(target)!!, WorkoutUploadStore.sourceHashOf(summary)
            )
        )
        assertEquals(0, target.uploads)
        assertEquals("moved", row(target)?.remoteActivityId)
    }

    @Test
    fun anOutdatedIdThatCannotBeLookedUpSendsNothing() {
        val target = FakeTarget().apply {
            outdatedIds = setOf("old")
            relocation = RemoteRelocation.Failed
        }
        recordInStep(target)

        assertEquals(WorkoutUploader.SyncOutcome.Failed(null), sync(target, verifyRemote = false))
        assertEquals(0, target.uploads)
        assertEquals("old", row(target)?.remoteActivityId)
    }

    @Test
    fun anUploadWhoseNameAndTypeWereNotTakenIsSyncedAgain() {
        val target = FakeTarget().apply { metadataTaken = false }

        assertEquals(WorkoutUploader.SyncOutcome.Uploaded(), sync(target, verifyRemote = false))
        assertEquals("new-1", row(target)?.remoteActivityId)
        assertNull(row(target)?.sourceHash)

        // Taken on the next sync, which leaves the workout in step.
        target.metadataTaken = true
        assertEquals(WorkoutUploader.SyncOutcome.Resynced(null), sync(target, verifyRemote = false))
        assertEquals(WorkoutUploadStore.sourceHashOf(summary), row(target)?.sourceHash)
        assertEquals(1, target.uploads)
    }

    @Test
    fun aResyncWhoseNameAndTypeWereNotTakenStaysPending() {
        val target = FakeTarget().apply { metadataTaken = false }
        WorkoutUploadStore.recordSuccess(1L, target.service, "old", null, sourceHash = "changed since")

        assertEquals(WorkoutUploader.SyncOutcome.Failed(null), sync(target, verifyRemote = false))
        assertEquals("changed since", row(target)?.sourceHash)
    }
}
