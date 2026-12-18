package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class HealthConnectDataTypeRegistryTest {
    @Test
    fun `every concrete record type has one record class permissions and a report category`() {
        RecordType.entries.forEach { recordType ->
            assertNotNull("$recordType must have a concrete record class", recordType.recordClass)
            assertFalse("$recordType must declare write permissions", recordType.writePermissions.isEmpty())
            assertNotNull("$recordType must have a report category", recordType.reportCategory)
            val resolved = if (recordType.reportCategory == ReportCategory.WORKOUT) {
                RecordType.forWorkoutRecordClass(recordType.recordClass)
            } else {
                RecordType.forGenericRecordClass(recordType.recordClass)
            }
            assertEquals(recordType, resolved)
        }
    }

    @Test
    fun `every data type has permissions source capability and handler definitions`() {
        HealthConnectDataType.entries.forEach { dataType ->
            val definition = HealthConnectDataTypeRegistry.definition(dataType)

            assertFalse("$dataType must have required permissions", definition.requiredPermissions.isEmpty())
            assertNotNull("$dataType must have a sample source", definition.sampleSource)
            assertNotNull("$dataType must have a capability policy", definition.supportsDevice)
            assertNotNull("$dataType must have a dispatch handler", definition.handler)
            (definition.sampleSource as? SampleSourceDefinition.TimeSamples)?.let { source ->
                assertEquals("$source must resolve through its record type", true, HealthConnectDataTypeRegistry.hasTimeSampleProvider(source.recordType))
                assertEquals("$source must declare a registered provider", true, HealthConnectDataTypeRegistry.hasProviderResolver(source.providerId))
            }
        }
    }

    @Test
    fun `activity permissions include only record types handled by activity sync`() {
        val expectedPermissions = listOf(
            RecordType.STEPS,
            RecordType.HEART_RATE,
            RecordType.ACTIVE_CALORIES,
            RecordType.DISTANCE
        ).flatMapTo(mutableSetOf()) { it.writePermissions }

        assertEquals(
            expectedPermissions,
            HealthConnectDataTypeRegistry.definition(HealthConnectDataType.ACTIVITY).requiredPermissions
        )
    }

    @Test
    fun `weight and body composition intentionally share a stable provider`() {
        val weightSource = HealthConnectDataTypeRegistry.definition(HealthConnectDataType.WEIGHT)
            .sampleSource as SampleSourceDefinition.TimeSamples
        val bodyCompositionSource = HealthConnectDataTypeRegistry.definition(HealthConnectDataType.BODY_COMPOSITION)
            .sampleSource as SampleSourceDefinition.TimeSamples

        assertEquals(RecordType.WEIGHT, weightSource.recordType)
        assertEquals(weightSource.providerId, bodyCompositionSource.providerId)
        assertEquals(TimeSampleProviderId.WEIGHT, weightSource.providerId)
    }

    @Test
    fun `conflicting provider ids for a record type fail deterministically`() {
        val sources = listOf(
            SampleSourceDefinition.TimeSamples(RecordType.WEIGHT, TimeSampleProviderId.WEIGHT),
            SampleSourceDefinition.TimeSamples(RecordType.WEIGHT, TimeSampleProviderId.SPO2)
        )

        val failure = runCatching { unambiguousTimeSampleProviderId(RecordType.WEIGHT, sources) }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals("Record type WEIGHT must have one unambiguous time-sample provider", failure?.message)
    }
}