package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.metadata.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncerStatistics
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WeightSyncer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class HealthConnectDataTypeExecutorTest {
    private val zoneId = ZoneId.of("UTC")
    private val start = Instant.parse("2024-01-01T00:00:00Z")
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
    private val client = Mockito.mock(HealthConnectClient::class.java)
    private val handler = HealthConnectDataTypeHandler.Standard(HealthConnectDataType.WEIGHT, WeightSyncer)

    @Test
    fun `given supported sample floor when first slice applies lookback then query start stays at floor`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val floor = HealthConnectSyncRange.MIN_VALID_SAMPLE_INSTANT
        val end = floor.plusSeconds(24 * 60 * 60L)
        var observedQueryStart: Instant? = null
        val session = session(sync = { request ->
            observedQueryStart = request.queryStart
            DataTypeSliceResult.fromSyncerResults(emptyList(), request.slice.sliceEndBoundary)
        })

        HealthConnectSliceSyncLoop().run(
            execution = execution(services, session),
            rangeStart = floor,
            rangeEnd = end,
            checkpointProgress = SyncCheckpointProgress(floor),
            eventSink = SliceProgressEventSink { },
            replayLookback = true
        )

        assertEquals(floor, observedQueryStart)
    }

    @Test
    fun `lookback applies only to the first slice and never precedes the initial start`() = runBlocking {
        val services = testHealthConnectSyncServices()
        val initialStart = start.plusSeconds(60)
        val rangeStart = start.plusSeconds(24 * 60 * 60L)
        val observedQueryStarts = mutableListOf<Instant>()
        val session = session(sync = { request ->
            observedQueryStarts += request.queryStart
            DataTypeSliceResult.fromSyncerResults(emptyList(), request.slice.sliceEndBoundary)
        })

        HealthConnectSliceSyncLoop().run(
            execution = execution(services, session),
            rangeStart = rangeStart,
            rangeEnd = rangeStart.plusSeconds(2 * 24 * 60 * 60L),
            checkpointProgress = SyncCheckpointProgress(rangeStart),
            eventSink = SliceProgressEventSink { },
            replayLookback = true,
            initialStartExclusive = initialStart
        )

        assertEquals(
            listOf(initialStart, rangeStart.plusSeconds(24 * 60 * 60L)),
            observedQueryStarts
        )
    }

    @Test
    fun `given initial sync range when no saved cursor exists then query start does not precede selected start`() = runBlocking {
        val services = testHealthConnectSyncServices()
        val selectedStart = start.plusSeconds(60)
        var observedQueryStart: Instant? = null
        val session = session(sync = { request ->
            observedQueryStart = request.queryStart
            DataTypeSliceResult.fromSyncerResults(emptyList(), request.slice.sliceEndBoundary)
        })

        HealthConnectSliceSyncLoop().run(
            execution = execution(services, session),
            rangeStart = selectedStart,
            rangeEnd = selectedStart.plusSeconds(600),
            checkpointProgress = SyncCheckpointProgress(selectedStart),
            eventSink = SliceProgressEventSink { }
        )

        assertEquals(selectedStart, observedQueryStart)
    }

    @Test
    fun `given late-only replay range when executing then handler gets look-back and cursor stays unchanged`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        repository.commitProgress(device, HealthConnectDataType.WEIGHT, start)
        var observedQueryStart: Instant? = null
        val session = session(
            sync = { request ->
                observedQueryStart = request.queryStart
                DataTypeSliceResult.fromSyncerResults(emptyList(), request.slice.sliceEndBoundary)
            },
            commit = { gbDevice, cursor -> repository.commitProgress(gbDevice, HealthConnectDataType.WEIGHT, cursor) }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(
                        SyncRange(
                            startExclusive = start,
                            endInclusive = start.plusNanos(1),
                            replayLookback = true,
                            isLookBackOnly = true,
                            initialStartExclusive = start.minusSeconds(
                                HealthConnectSyncRange.DEFAULT_QUERY_LOOK_BACK_SECONDS
                            )
                        )
                    )
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WEIGHT,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(start.minusSeconds(HealthConnectSyncRange.DEFAULT_QUERY_LOOK_BACK_SECONDS), observedQueryStart)
        assertEquals(start, repository.cursor(device, HealthConnectDataType.WEIGHT))
        assertEquals(DataTypeRunStatus.Completed(start), result.status)
    }

    @Test
    fun `slice loop stops between slices when cancelled and preserves last checkpoint`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val nextCheckpoint = start.plusSeconds(600)
        var sliceCalls = 0
        val events = mutableListOf<SliceProgressEvent>()
        val session = session(
            sync = {
                sliceCalls++
                val result = DataTypeSliceResult.fromSyncerResults(
                    listOf(
                        SyncerStatistics(
                            recordsSynced = 1,
                            reportCategory = ReportCategory.WEIGHT,
                            checkpoint = nextCheckpoint
                        )
                    ),
                    start.plusSeconds(24 * 60 * 60L)
                )
                if (sliceCalls == 1) currentCoroutineContext().cancel()
                result
            }
        )
        val execution = execution(services, session)
        val checkpointProgress = SyncCheckpointProgress(start)

        val run = async {
            HealthConnectSliceSyncLoop().run(
                execution = execution,
                rangeStart = start,
                rangeEnd = start.plusSeconds(2 * 24 * 60 * 60L),
                checkpointProgress = checkpointProgress,
                eventSink = SliceProgressEventSink { events.add(it) }
            )
        }
        try {
            run.await()
            fail("Expected cancellation between slices")
        } catch (_: CancellationException) {
            // Expected: the first slice is checkpointed before the next iteration checks cancellation.
        }

        assertEquals(1, sliceCalls)
        assertEquals(nextCheckpoint, checkpointProgress.cursor)
        assertEquals(1, events.size)
        assertTrue(events.single() is SliceProgressEvent.Started)
        assertEquals(start, events.single().window.start)
    }

    @Test
    fun `slice loop stops on partial component failure and preserves the prior checkpoint`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val partialFailure = IllegalStateException("one record failed")
        var sliceCalls = 0
        val firstCheckpoint = start.plusSeconds(600)
        val lastCheckpoint = start.plusSeconds(90_000)
        val session = session(
            sync = {
                sliceCalls++
                if (sliceCalls == 1) {
                    DataTypeSliceResult.fromSyncerResults(
                        listOf(SyncerStatistics(recordsSynced = 2, reportCategory = ReportCategory.WEIGHT, checkpoint = firstCheckpoint)),
                        start.plusSeconds(24 * 60 * 60L)
                    )
                } else {
                    DataTypeSliceResult.fromSyncerResults(
                        listOf(
                            SyncerStatistics(
                                recordsSynced = 1,
                                reportCategory = ReportCategory.WEIGHT,
                                checkpoint = lastCheckpoint,
                                failures = listOf(partialFailure)
                            )
                        ),
                        start.plusSeconds(2 * 24 * 60 * 60L)
                    )
                }
            }
        )

        val outcome = HealthConnectSliceSyncLoop().run(
            execution = execution(services, session),
            rangeStart = start,
            rangeEnd = start.plusSeconds(2 * 24 * 60 * 60L),
            checkpointProgress = SyncCheckpointProgress(start),
            eventSink = SliceProgressEventSink { }
        )

        assertEquals(2, sliceCalls)
        assertEquals(firstCheckpoint, outcome.checkpoint)
        assertEquals(mapOf(ReportCategory.WEIGHT to 3), outcome.recordsByCategory)
        assertSame(partialFailure, outcome.failure)
    }

    @Test
    fun `slice failure emits ordered started and failed progress events`() = runBlocking {
        val services = testHealthConnectSyncServices()
        val failure = SyncException(SyncFailureKind.DATA_UNAVAILABLE, "provider failure")
        val events = mutableListOf<SliceProgressEvent>()
        val session = session(sync = { throw failure })

        val outcome = HealthConnectSliceSyncLoop().run(
            execution = execution(services, session),
            rangeStart = start,
            rangeEnd = start.plusSeconds(600),
            checkpointProgress = SyncCheckpointProgress(start),
            eventSink = SliceProgressEventSink { events.add(it) }
        )

        assertEquals(2, events.size)
        assertTrue(events[0] is SliceProgressEvent.Started)
        assertTrue(events[1] is SliceProgressEvent.Failed)
        assertSame(failure, (events[1] as SliceProgressEvent.Failed).cause)
        assertSame(failure, outcome.failure)
    }

    @Test
    fun `executor commits completed slices but not an interrupted slice`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val completedCheckpoint = start.plusSeconds(600)
        var sliceCalls = 0
        val session = session(
            sync = {
                sliceCalls++
                if (sliceCalls == 1) {
                    DataTypeSliceResult.fromSyncerResults(
                        listOf(
                            SyncerStatistics(
                                recordsSynced = 1,
                                reportCategory = ReportCategory.WEIGHT,
                                checkpoint = completedCheckpoint
                            )
                        ),
                        start.plusSeconds(24 * 60 * 60L)
                    )
                } else {
                    currentCoroutineContext().cancel()
                    awaitCancellation()
                }
            },
            commit = { gbDevice, cursor ->
                repository.commitProgress(gbDevice, HealthConnectDataType.WEIGHT, cursor)
            }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(2 * 24 * 60 * 60L)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )
        val run = async {
            executor.execute(
                address = device.address,
                device = device,
                healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
                dataType = HealthConnectDataType.WEIGHT,
                healthConnectClient = client,
                statusReporter = statusReporter(settings),
                grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
                runContext = SyncRunContext.create(
                    zoneId = zoneId,
                    recordWriter = services.recordWriter,
                    clock = Clock.fixed(start, zoneId)
                )
            )
        }

        try {
            run.await()
            fail("Expected cancellation during the second slice")
        } catch (_: CancellationException) {
            // The executor commits the first slice's checkpoint before rethrowing cancellation.
        }

        assertEquals(2, sliceCalls)
        assertEquals(completedCheckpoint, repository.cursor(device, HealthConnectDataType.WEIGHT))
    }

    @Test
    fun `executor advances shared cursor when at least one data type permission is granted`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val dataType = HealthConnectDataType.BODY_COMPOSITION
        val grantedPermission = HealthConnectPermissionPolicy.requiredPermissions(dataType).first()
        val sliceEnd = start.plusSeconds(3600)
        var sliceCalls = 0
        val session = session(
            sync = { request ->
                sliceCalls++
                DataTypeSliceResult.fromSyncerResults(
                    listOf(
                        SyncerStatistics(
                            recordsSynced = 1,
                            reportCategory = ReportCategory.BODY_COMPOSITION,
                            checkpoint = request.slice.sliceEndBoundary
                        )
                    ),
                    request.slice.sliceEndBoundary
                )
            },
            commit = { gbDevice, cursor -> repository.commitProgress(gbDevice, dataType, cursor) }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, sliceEnd))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = dataType,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = setOf(grantedPermission),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(1, sliceCalls)
        assertEquals(sliceEnd, repository.cursor(device, dataType))
        assertEquals(mapOf(ReportCategory.BODY_COMPOSITION to 1), result.recordsByCategory)
        assertEquals(DataTypeRunStatus.Completed(sliceEnd), result.status)
    }

    @Test
    fun `executor advances activity cursor when only supported record permission is granted`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val stepOnlyDevice = object : GBDevice(
            "00:11:22:33:44:66",
            "Step-only device",
            "Step-only device",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsStepCounter(stepOnlyDevice)).thenReturn(true)
        val dataType = HealthConnectDataType.ACTIVITY
        val sliceEnd = start.plusSeconds(3600)
        val session = session(
            sync = { request ->
                DataTypeSliceResult.fromSyncerResults(
                    listOf(
                        SyncerStatistics(
                            recordsSynced = 1,
                            reportCategory = ReportCategory.STEPS,
                            checkpoint = request.slice.sliceEndBoundary
                        )
                    ),
                    request.slice.sliceEndBoundary
                )
            },
            commit = { _, cursor -> repository.commitProgress(stepOnlyDevice, dataType, cursor) }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, sliceEnd))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(HealthConnectDataTypeHandler.Activity, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = stepOnlyDevice.address,
            device = stepOnlyDevice,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = dataType,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = RecordType.STEPS.writePermissions,
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(sliceEnd, repository.cursor(stepOnlyDevice, dataType))
        assertEquals(mapOf(ReportCategory.STEPS to 1), result.recordsByCategory)
        assertEquals(DataTypeRunStatus.Completed(sliceEnd), result.status)
    }

    @Test
    fun `workouts without session write permission are skipped before range or session creation`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        var rangeCalls = 0
        var sessionCalls = 0
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    rangeCalls++
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(600)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    sessionCalls++
                    error("Session must not start without WRITE_EXERCISE")
                }
            ),
            stringProvider = services.stringProvider
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WORKOUTS,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = RecordType.WORKOUT_HEART_RATE.writePermissions,
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(DataTypeRunStatus.Skipped(DataTypeSkipReason.NO_PERMISSION), result.status)
        assertEquals(0, rangeCalls)
        assertEquals(0, sessionCalls)
        assertNull(repository.cursor(device, HealthConnectDataType.WORKOUTS))
    }

    @Test
    fun `activity skips when none of the supported record permissions are granted`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val stepOnlyDevice = object : GBDevice(
            "00:11:22:33:44:67",
            "Step-only device",
            "Step-only device",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsStepCounter(stepOnlyDevice)).thenReturn(true)
        var rangeCalls = 0
        var sessionCalls = 0
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    rangeCalls++
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(600)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    sessionCalls++
                    error("Session must not start without a supported permission")
                }
            ),
            stringProvider = services.stringProvider
        )

        val result = executor.execute(
            address = stepOnlyDevice.address,
            device = stepOnlyDevice,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.ACTIVITY,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = RecordType.HEART_RATE.writePermissions,
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(DataTypeRunStatus.Skipped(DataTypeSkipReason.NO_PERMISSION), result.status)
        assertEquals(0, rangeCalls)
        assertEquals(0, sessionCalls)
        assertNull(repository.cursor(stepOnlyDevice, HealthConnectDataType.ACTIVITY))
    }

    @Test
    fun `activity without supported record types is reported as unsupported`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val unsupportedDevice = object : GBDevice(
            "00:11:22:33:44:68",
            "Unsupported device",
            "Unsupported device",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        var rangeCalls = 0
        var sessionCalls = 0
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    rangeCalls++
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(600)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    sessionCalls++
                    error("Session must not start for an unsupported activity device")
                }
            ),
            stringProvider = services.stringProvider
        )

        val result = executor.execute(
            address = unsupportedDevice.address,
            device = unsupportedDevice,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.ACTIVITY,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = RecordType.STEPS.writePermissions,
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(DataTypeRunStatus.Skipped(DataTypeSkipReason.UNSUPPORTED_DEVICE), result.status)
        assertEquals(0, rangeCalls)
        assertEquals(0, sessionCalls)
    }

    @Test
    fun `executor attaches checkpoint commit failure to cancellation`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val commitFailure = IllegalStateException("cursor write failed")
        val repository = TestHealthConnectSyncStateRepository()
        repository.commitProgress(device, HealthConnectDataType.WEIGHT, start)
        val session = session(
            sync = { throw CancellationException("slice cancelled") },
            commit = { _, _ -> throw commitFailure }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(
                        SyncRange(
                            start,
                            start.plusSeconds(600),
                            replayLookback = true
                        )
                    )
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )
        try {
            executor.execute(
                address = device.address,
                device = device,
                healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
                dataType = HealthConnectDataType.WEIGHT,
                healthConnectClient = client,
                statusReporter = statusReporter(settings),
                grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
                runContext = SyncRunContext.create(
                    zoneId = zoneId,
                    recordWriter = services.recordWriter,
                    clock = Clock.fixed(start, zoneId)
                )
            )
            fail("Expected cancellation during the slice")
        } catch (e: CancellationException) {
            assertTrue(e.suppressed.any { (it as? SyncException)?.cause === commitFailure })
        }
    }

    @Test
    fun `first-run failure does not create a cursor row before any slice completes`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        var commitCalls = 0
        val failure = IllegalStateException("first slice failed")
        val session = session(
            sync = { throw failure },
            commit = { _, _ -> commitCalls++ }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(600)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WEIGHT,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertSame(failure, (result.status as DataTypeRunStatus.Failed).cause)
        assertEquals(0, commitCalls)
        assertNull(repository.cursor(device, HealthConnectDataType.WEIGHT))
    }

    @Test
    fun `first-run cancellation does not create a cursor row before any slice completes`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        var commitCalls = 0
        val session = session(
            sync = { throw CancellationException("first slice cancelled") },
            commit = { _, _ -> commitCalls++ }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(600)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        try {
            executor.execute(
                address = device.address,
                device = device,
                healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
                dataType = HealthConnectDataType.WEIGHT,
                healthConnectClient = client,
                statusReporter = statusReporter(settings),
                grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
                runContext = SyncRunContext.create(
                    zoneId = zoneId,
                    recordWriter = services.recordWriter,
                    clock = Clock.fixed(start, zoneId)
                )
            )
            fail("Expected cancellation during the first slice")
        } catch (_: CancellationException) {
            assertEquals(0, commitCalls)
            assertNull(repository.cursor(device, HealthConnectDataType.WEIGHT))
        }
    }

    @Test
    fun `executor reports cursor commit failure after partial slice processing`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val commitFailure = IllegalStateException("cursor write failed")
        val repository = FailingCommitRepository(commitFailure)
        val checkpoint = start.plusSeconds(600)
        val session = session(
            sync = {
                DataTypeSliceResult.fromSyncerResults(
                    listOf(SyncerStatistics(recordsSynced = 1, reportCategory = ReportCategory.WEIGHT, checkpoint = checkpoint)),
                    start.plusSeconds(24 * 60 * 60L)
                )
            },
            commit = { gbDevice, cursor -> repository.commitProgress(gbDevice, HealthConnectDataType.WEIGHT, cursor) }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, checkpoint))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WEIGHT,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(mapOf(ReportCategory.WEIGHT to 1), result.recordsByCategory)
        val persistenceFailure = (result.status as DataTypeRunStatus.Failed).cause as SyncException
        assertEquals(SyncFailureKind.PERSISTENCE_FAILED, persistenceFailure.kind)
        assertSame(commitFailure, persistenceFailure.cause)
    }

    @Test
    fun `executor isolates unexpected slice failure and commits completed progress`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val completedCheckpoint = start.plusSeconds(600)
        val failure = IllegalStateException("record conversion failed")
        var sliceCalls = 0
        val session = session(
            sync = {
                sliceCalls++
                if (sliceCalls == 1) {
                    DataTypeSliceResult.fromSyncerResults(
                        listOf(
                            SyncerStatistics(
                                recordsSynced = 1,
                                recordsSkipped = 2,
                                reportCategory = ReportCategory.WEIGHT,
                                checkpoint = completedCheckpoint
                            )
                        ),
                        start.plusSeconds(24 * 60 * 60L)
                    )
                } else {
                    throw failure
                }
            },
            commit = { gbDevice, cursor ->
                repository.commitProgress(gbDevice, HealthConnectDataType.WEIGHT, cursor)
            }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, start.plusSeconds(2 * 24 * 60 * 60L)))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WEIGHT,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(2, sliceCalls)
        assertEquals(completedCheckpoint, repository.cursor(device, HealthConnectDataType.WEIGHT))
        assertEquals(mapOf(ReportCategory.WEIGHT to 1), result.recordsByCategory)
        assertEquals(2, result.recordsSkipped)
        assertSame(failure, (result.status as DataTypeRunStatus.Failed).cause)
    }

    @Test
    fun `executor turns range read failures into typed data type failures`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val readFailure = IllegalStateException("sample read failed")
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = TestHealthConnectSyncStateRepository(),
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ -> SyncRangeResolution.Failed(readFailure) }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WEIGHT,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertTrue(result.status is DataTypeRunStatus.Failed)
        assertSame(readFailure, (result.status as DataTypeRunStatus.Failed).cause)
    }

    @Test
    fun `given pending workout failure and no new time range when executing then retries without moving cursor`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        repository.commitProgress(device, HealthConnectDataType.WORKOUTS, start)
        var retryCalls = 0
        var syncCalls = 0
        var commitCalls = 0
        val workoutHandler = HealthConnectDataTypeHandler.Workouts
        val session = session(
            sync = {
                syncCalls++
                throw AssertionError("No dated slice should run when there is no new workout data")
            },
            retryPendingWorkouts = {
                retryCalls++
                SyncerStatistics(recordsSynced = 1, reportCategory = ReportCategory.WORKOUT)
            },
            commit = { _, _ -> commitCalls++ }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, start))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(workoutHandler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WORKOUTS,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WORKOUTS),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(1, retryCalls)
        assertEquals(0, syncCalls)
        assertEquals(0, commitCalls)
        assertEquals(start, repository.cursor(device, HealthConnectDataType.WORKOUTS))
        assertEquals(mapOf(ReportCategory.WORKOUT to 1), result.recordsByCategory)
        assertEquals(DataTypeRunStatus.Completed(start), result.status)
    }

    @Test
    fun `retry failures survive a completed dated workout slice`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val sliceEnd = start.plusSeconds(600)
        val retryFailure = IllegalStateException("retry failed")
        var sliceCalls = 0
        val workoutHandler = HealthConnectDataTypeHandler.Workouts
        val session = session(
            sync = {
                sliceCalls++
                DataTypeSliceResult.fromSyncerResults(
                    listOf(
                        SyncerStatistics(
                            recordsSynced = 1,
                            reportCategory = ReportCategory.WORKOUT,
                            checkpoint = sliceEnd
                        )
                    ),
                    sliceEnd
                )
            },
            retryPendingWorkouts = {
                SyncerStatistics(
                    recordsSynced = 1,
                    reportCategory = ReportCategory.WORKOUT,
                    failures = listOf(retryFailure)
                )
            }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(SyncRange(start, sliceEnd))
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(workoutHandler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WORKOUTS,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WORKOUTS),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        assertEquals(1, sliceCalls)
        assertEquals(mapOf(ReportCategory.WORKOUT to 2), result.recordsByCategory)
        assertSame(retryFailure, (result.status as DataTypeRunStatus.Failed).cause)
    }

    @Test
    fun `slice failure retains cursor persistence failure as suppressed`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val commitFailure = IllegalStateException("cursor write failed")
        val repository = TestHealthConnectSyncStateRepository()
        repository.commitProgress(device, HealthConnectDataType.WEIGHT, start)
        val sliceFailure = IllegalStateException("record conversion failed")
        val checkpoint = start.plusSeconds(600)
        val session = session(
            sync = {
                DataTypeSliceResult.fromSyncerResults(
                    listOf(
                        SyncerStatistics(
                            recordsSynced = 1,
                            reportCategory = ReportCategory.WEIGHT,
                            checkpoint = checkpoint,
                            failures = listOf(sliceFailure)
                        )
                    ),
                    start.plusSeconds(24 * 60 * 60L)
                )
            },
            commit = { _, _ -> throw commitFailure }
        )
        val executor = HealthConnectDataTypeExecutor(
            executionFactory = executionFactory(
                stateRepository = repository,
                services = services,
                rangeResolver = HealthConnectSyncRangeResolver { _, _, _ ->
                    SyncRangeResolution.Available(
                        SyncRange(
                            start,
                            checkpoint,
                            replayLookback = true
                        )
                    )
                },
                sessionProvider = HealthConnectDataTypeSessionProvider { _, _, _ ->
                    StartedDataTypeSession(handler, session)
                }
            ),
            stringProvider = services.stringProvider,
            deviceNamespaceProvider = { "5b8f29f6-4d82-4c87-87c7-241ca645f42a" }
        )

        val result = executor.execute(
            address = device.address,
            device = device,
            healthConnectDevice = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            dataType = HealthConnectDataType.WEIGHT,
            healthConnectClient = client,
            statusReporter = statusReporter(settings),
            grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = services.recordWriter,
                clock = Clock.fixed(start, zoneId)
            )
        )

        val failure = (result.status as DataTypeRunStatus.Failed).cause
        assertSame(sliceFailure, failure)
        assertTrue(failure.suppressed.any { (it as? SyncException)?.cause === commitFailure })
    }

    private fun execution(
        services: HealthConnectSyncServices,
        session: HealthConnectDataTypeHandler.DataTypeSession
    ): SyncDataTypeContext = SyncDataTypeContext(
        device = device,
        dataType = HealthConnectDataType.WEIGHT,
        healthConnectClient = client,
        metadata = SyncMetadataFactory.forDataType(
            Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"),
            "5b8f29f6-4d82-4c87-87c7-241ca645f42a",
            HealthConnectDataType.WEIGHT
        ),
        grantedPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.WEIGHT),
        runContext = SyncRunContext.create(
            zoneId = zoneId,
            recordWriter = services.recordWriter,
            clock = Clock.fixed(start, zoneId)
        ),
        handler = handler,
        session = session
    )

    private fun statusReporter(settings: HealthConnectSyncStatusStore) = HealthConnectSyncStatusReporter(
        statusStore = settings,
        clock = Clock.fixed(start, zoneId),
        zoneId = zoneId
    )

    private fun executionFactory(
        stateRepository: HealthConnectSyncStateRepository,
        services: HealthConnectSyncServices,
        rangeResolver: HealthConnectSyncRangeResolver,
        sessionProvider: HealthConnectDataTypeSessionProvider = HealthConnectDataTypeHandlerSessionFactory(services)
    ) = HealthConnectDataTypeExecutionFactory(
        stateRepository = stateRepository,
        rangeResolver = rangeResolver,
        sessionProvider = sessionProvider
    )

    private fun session(
        sync: suspend (SyncSliceRequest) -> DataTypeSliceResult,
        retryPendingWorkouts: suspend (SyncDataTypeContext) -> SyncerStatistics? = { null },
        commit: suspend (GBDevice, Instant) -> Unit = { _, _ -> }
    ): HealthConnectDataTypeHandler.DataTypeSession = object : HealthConnectDataTypeHandler.DataTypeSession {
        override suspend fun sync(request: SyncSliceRequest): DataTypeSliceResult = sync(request)

        override suspend fun retryPendingWorkouts(execution: SyncDataTypeContext): SyncerStatistics? =
            retryPendingWorkouts(execution)

        override suspend fun commit(repository: HealthConnectSyncStateRepository, cursor: Instant) {
            commit(device, cursor)
        }
    }


    private class FailingCommitRepository(private val failure: Exception) : HealthConnectSyncStateRepository {
        override suspend fun loadCursor(gbDevice: GBDevice, dataType: HealthConnectDataType): Instant? = null
        override suspend fun loadSleepRows(gbDevice: GBDevice) = emptyList<nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SleepSessionRow>()
        override suspend fun resetSyncState(gbDevice: GBDevice, dataType: HealthConnectDataType) = Unit
        override suspend fun resetSyncStates(dataTypes: Set<HealthConnectDataType>) = Unit
        override suspend fun clearAll() = Unit

        override suspend fun commitProgress(
            gbDevice: GBDevice,
            dataType: HealthConnectDataType,
            timestamp: Instant,
            sleepRows: List<nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SleepSessionRow>?
        ) {
            throw failure
        }
    }
}
