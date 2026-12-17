package nodomain.freeyourgadget.gadgetbridge.service.devices.gloryfit

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCameraRemote
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec
import nodomain.freeyourgadget.gadgetbridge.model.CannedMessagesSpec
import nodomain.freeyourgadget.gadgetbridge.model.Contact
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify

class GloryFitSupportTest : TestBase() {
    private fun createSupportSpy(
        deviceType: DeviceType,
        name: String,
        address: String = "78:02:B7:77:33:F6"
    ): GloryFitSupport {
        val support = spy(GloryFitSupport())
        val device = GBDevice(address, name, null, null, deviceType)
        support.setContext(device, null, context)
        return support
    }

    private fun extractWrittenPayloads(builder: TransactionBuilder): List<ByteArray> {
        return mockingDetails(builder).invocations
            .filter { it.method.name == "write" && it.rawArguments.size == 2 && it.rawArguments[1] is ByteArray }
            .map { it.rawArguments[1] as ByteArray }
    }

    private fun invokeInitializeDevice(support: GloryFitSupport, builder: TransactionBuilder) {
        val method = GloryFitSupport::class.java.getDeclaredMethod("initializeDevice", TransactionBuilder::class.java)
        method.isAccessible = true
        method.invoke(support, builder)
    }

    @Test
    fun testEncodeTemperature() {
        assertEquals(0x00.toByte(), GloryFitSupport.encodeTemperature(0 + 273))
        assertEquals(0x7f.toByte(), GloryFitSupport.encodeTemperature(127 + 273))
        assertEquals(20.toByte(), GloryFitSupport.encodeTemperature(20 + 273))
        assertEquals(0x81.toByte(), GloryFitSupport.encodeTemperature(-1 + 273))
        assertEquals(0xff.toByte(), GloryFitSupport.encodeTemperature(-127 + 273))
    }

    @Test
    fun testHandleSpO2IgnoresShortAndNonFetchPayloads() {
        val fetcher = GloryFitFetcher(GloryFitSupport())
        assertFalse(fetcher.handleSpO2(byteArrayOf(0x34, 0x11)))
        assertFalse(fetcher.handleSpO2(byteArrayOf(0x34)))
        assertFalse(fetcher.handleSpO2(byteArrayOf()))

        // Non-fetch 0x34 frames whose 3rd byte happens to match FETCH_END (0xFD) or FETCH_DATA (0x07)
        assertFalse(fetcher.handleSpO2(byteArrayOf(0x34, 0x03, 0xfd.toByte(), 0x00, 0x0a)))
        assertFalse(fetcher.handleSpO2(byteArrayOf(0x34, 0x04, 0x07, 0x06, 0x00, 0x16, 0x00)))
        assertFalse(fetcher.handleSpO2(byteArrayOf(0x34, 0x00, 0x00, 0x60)))
        assertFalse(fetcher.handleSpO2(byteArrayOf(0x34, 0x00, 0xfd.toByte(), 0x60)))
    }

    @Test
    fun testShortCommandDataAndSleepPayloadsIgnoredSafely() {
        val support = GloryFitSupport()
        val gatt = mock(BluetoothGatt::class.java)
        val cmdChar = mock(BluetoothGattCharacteristic::class.java)
        val dataChar = mock(BluetoothGattCharacteristic::class.java)
        doReturn(GloryFitSupport.UUID_CHARACTERISTIC_GLORYFIT_CMD_READ).`when`(cmdChar).uuid
        doReturn(GloryFitSupport.UUID_CHARACTERISTIC_GLORYFIT_DATA_READ).`when`(dataChar).uuid

        assertTrue(support.onCharacteristicChanged(gatt, cmdChar, byteArrayOf()))
        assertTrue(support.onCharacteristicChanged(gatt, cmdChar, byteArrayOf(GloryFitSupport.CMD_BATTERY)))
        assertTrue(support.onCharacteristicChanged(gatt, cmdChar, byteArrayOf(GloryFitSupport.CMD_CAMERA)))
        assertTrue(support.onCharacteristicChanged(gatt, cmdChar, byteArrayOf(GloryFitSupport.CMD_ACTION)))
        assertTrue(support.onCharacteristicChanged(gatt, dataChar, byteArrayOf()))

        val fetcher = GloryFitFetcher(support)
        fetcher.handleSleepInfo(byteArrayOf(GloryFitSupport.CMD_SLEEP_INFO))
        fetcher.handleSleepInfo(byteArrayOf(GloryFitSupport.CMD_SLEEP_INFO, GloryFitSupport.SLEEP_INFO_DATE, 0x07, 0xea.toByte()))
    }

    @Test
    fun testOnNotificationIgnoredWhenAppNotificationsUnsupported() {
        val h59Spy = createSupportSpy(DeviceType.LIGE_H59_ULTRA, "H59 Ultra")
        h59Spy.onNotification(NotificationSpec(title = "Test", body = "Hello"))
        verify(h59Spy, never()).createTransactionBuilder(anyString())

        val watchSpy = createSupportSpy(DeviceType.D3, "D3(ID-1234)", "00:11:22:33:44:55")
        val watchBuilder = mock(TransactionBuilder::class.java, RETURNS_SELF)
        doReturn(watchBuilder).`when`(watchSpy).createTransactionBuilder(anyString())

        watchSpy.onNotification(NotificationSpec(title = "Test", body = "Hello"))
        verify(watchBuilder).queue()
        val commands = extractWrittenPayloads(watchBuilder).map { it[0] }
        assertTrue(commands.contains(GloryFitSupport.CMD_NOTIFICATION))
        assertTrue(commands.contains(GloryFitSupport.CMD_VIBRATE))
    }

    @Test
    fun testUnsupportedActionsIgnoredForLigeH59Ultra() {
        val h59Spy = createSupportSpy(DeviceType.LIGE_H59_ULTRA, "H59 Ultra")

        h59Spy.onSetMusicState(MusicStateSpec().apply { state = MusicStateSpec.STATE_PLAYING.toByte() })
        h59Spy.onSetMusicInfo(MusicSpec().apply { artist = "A"; track = "T" })
        h59Spy.onSetPhoneVolume(50f)
        h59Spy.onSendWeather()
        h59Spy.onSetContacts(
            arrayListOf(
                object : Contact {
                    override fun getContactId(): String = "1"
                    override fun getName(): String = "Alice"
                    override fun getNumber(): String = "123456"
                }
            )
        )
        h59Spy.onSetCannedMessages(CannedMessagesSpec().apply { cannedMessages = arrayOf("Hi") })
        h59Spy.onCameraStatusChange(GBDeviceEventCameraRemote.Event.OPEN_CAMERA, null)

        verify(h59Spy, never()).createTransactionBuilder(anyString())
    }

    @Test
    fun testInitializeDeviceSkipsUnsupportedCommandsForLigeH59UltraAndSendsForWatch() {
        val h59Support = createSupportSpy(DeviceType.LIGE_H59_ULTRA, "H59 Ultra")
        val h59Builder = mock(TransactionBuilder::class.java, RETURNS_SELF)
        invokeInitializeDevice(h59Support, h59Builder)

        val h59Commands = extractWrittenPayloads(h59Builder).map { it[0] }.toSet()
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_VERSION))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_BATTERY))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_USER_INFO))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_GOALS))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_SEDENTARY_REMINDER))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_UNITS))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_HEART_RATE))
        assertTrue(h59Commands.contains(GloryFitSupport.CMD_SPO2))

        assertFalse(h59Commands.contains(GloryFitSupport.CMD_LANGUAGE))
        assertFalse(h59Commands.contains(GloryFitSupport.CMD_CALL_REJECT_WITH_BUTTON))
        assertFalse(h59Commands.contains(GloryFitSupport.CMD_SMS_QUICK_REPLY))
        assertFalse(h59Commands.contains(GloryFitSupport.CMD_CONTACTS))

        val watchSupport = createSupportSpy(DeviceType.D3, "D3(ID-1234)", "00:11:22:33:44:55")
        val watchBuilder = mock(TransactionBuilder::class.java, RETURNS_SELF)
        invokeInitializeDevice(watchSupport, watchBuilder)

        val watchCommands = extractWrittenPayloads(watchBuilder).map { it[0] }.toSet()
        assertTrue(watchCommands.contains(GloryFitSupport.CMD_LANGUAGE))
        assertTrue(watchCommands.contains(GloryFitSupport.CMD_CALL_REJECT_WITH_BUTTON))
        assertTrue(watchCommands.contains(GloryFitSupport.CMD_SMS_QUICK_REPLY))
    }

    @Test
    fun testOnSetCallStateVibratesWithoutQuickReplyTargetForLigeH59Ultra() {
        val h59Spy = createSupportSpy(DeviceType.LIGE_H59_ULTRA, "H59 Ultra")
        val mockBuilder = mock(TransactionBuilder::class.java, RETURNS_SELF)
        doReturn(mockBuilder).`when`(h59Spy).createTransactionBuilder(anyString())

        h59Spy.onSetCallState(CallSpec().apply {
            command = CallSpec.CALL_INCOMING
            name = "Alice"
            number = "12345"
        })

        verify(mockBuilder).queue()
        val incomingCommands = extractWrittenPayloads(mockBuilder).map { it[0] }
        assertTrue(incomingCommands.contains(GloryFitSupport.CMD_NOTIFICATION))
        assertTrue(incomingCommands.contains(GloryFitSupport.CMD_VIBRATE))
        assertFalse(incomingCommands.contains(GloryFitSupport.CMD_QUICK_REPLY_TARGET))

        clearInvocations(mockBuilder)

        h59Spy.onSetCallState(CallSpec().apply { command = CallSpec.CALL_END })
        verify(mockBuilder).queue()
        val endPayloads = extractWrittenPayloads(mockBuilder)
        assertTrue(endPayloads.any { it.contentEquals(byteArrayOf(GloryFitSupport.CMD_CALL_STATUS, GloryFitSupport.CALL_END)) })
    }

    @Test
    fun testOnSendConfigurationSkipsUnsupportedSettingsForLigeH59Ultra() {
        val h59Spy = createSupportSpy(DeviceType.LIGE_H59_ULTRA, "H59 Ultra")
        val h59Builder = mock(TransactionBuilder::class.java, RETURNS_SELF)
        doReturn(h59Builder).`when`(h59Spy).createTransactionBuilder(anyString())

        h59Spy.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_LANGUAGE)
        h59Spy.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_SOS_CONTACT_NAME)
        h59Spy.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_SOS_CONTACT_NUMBER)
        h59Spy.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_ENABLE_SMS_QUICK_REPLY)

        verify(h59Builder, never()).queue()
        assertTrue(extractWrittenPayloads(h59Builder).isEmpty())

        val p10Spy = createSupportSpy(DeviceType.COLMI_P10, "P10(ID-1234)", "00:11:22:33:44:66")
        val p10Builder = mock(TransactionBuilder::class.java, RETURNS_SELF)
        doReturn(p10Builder).`when`(p10Spy).createTransactionBuilder(anyString())

        p10Spy.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING)

        verify(p10Builder, never()).queue()
        assertTrue(extractWrittenPayloads(p10Builder).isEmpty())
    }
}
