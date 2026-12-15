/*  Copyright (C) 2026 David Giron

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.soundcore

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.soundcore.devices.SoundcoreLiberty5Protocol
import java.util.regex.Pattern

class SoundcoreLiberty5Coordinator : SoundcoreEarbudsCoordinator() {
    override fun isExperimental(): Boolean = true

    override fun getModelName(): String = "A3957"

    override fun getSupportedDeviceName(): Pattern =
        Pattern.compile("Soundcore Liberty 5", Pattern.CASE_INSENSITIVE)

    override fun getDeviceNameResource(): Int = R.string.devicetype_soundcore_liberty5

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind =
        DeviceCoordinator.DeviceKind.EARBUDS

    override fun createProtocol(device: GBDevice): SoundcoreLiberty5Protocol =
        SoundcoreLiberty5Protocol(device)

    override fun getBatteryProperties(): BatteryProperties =
        BatteryProperties(multiplier = 10, offset = 1)

    override fun getNoiseCancellationLevelRange(): ByteArray =
        byteArrayOf(0x00, 0x15, 0x25, 0x35, 0x45, 0x51)

/**
 * Missing Liberty 5 capabilities:
 * - Dedicated airplane and car ANC modes.
 * - Dolby Audio with Music, Podcast, and Movie profiles.
 * - The single-press camera action and the control reset button.
 * - Earbud pressure sensitivity, in-call sound awareness, and adaptive sound leakage compensation.
 */
    override fun getDefaultCapabilities(): Set<Capability> = setOf(
        Capability.FindDevice,
        Capability.Multipoint,
        Capability.NoiseControl,
        Capability.AmbientSound,
        Capability.NoiseCancellationModes,
        Capability.AdaptiveNoiseCancellation,
        Capability.WindNoiseReduction,
        Capability.TouchControls,
        Capability.SurroundSound,
        Capability.FitTest,
        Capability.AutoPowerOff,
        Capability.AudioEqualizer,
        Capability.GamingMode,
        Capability.WearingDetection,
        Capability.TouchTone,
        Capability.WearingTone,
        Capability.BatteryLowTone,
    )

    override val supportedButtonActions: List<ButtonAction> = listOf(
        ButtonAction.SINGLE_TAP,
        ButtonAction.DOUBLE_TAP,
        ButtonAction.TRIPLE_TAP,
        ButtonAction.LONG_PRESS,
    )

    override val supportedTapFunctions: List<TapFunction> = listOf(
        TapFunction.PLAYPAUSE,
        TapFunction.MEDIA_NEXT,
        TapFunction.MEDIA_PREV,
        TapFunction.VOLUME_UP,
        TapFunction.VOLUME_DOWN,
        TapFunction.VOICE_ASSISTANT,
        TapFunction.AMBIENT_SOUND_CONTROL,
        TapFunction.NONE,
    )
}
