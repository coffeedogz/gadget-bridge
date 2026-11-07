package nodomain.freeyourgadget.gadgetbridge.devices.tozo.openreal

@Suppress("unused")
enum class EQPreset(val data: String, val title: String, stock: Boolean) {
    STANDARD("00000000000000000000", "Standard", true),
    MORE_BASS("141414140A0000000000", "Bass+", true),
    LESS_BASS("ECECECF6F6F600000000", "Bass-", true),
    CLASSICAL("140F0F0FECEC00141E1E", "Classical", true),
    DANCE("0A0A0AECF60A14140AE2", "Dance", true),
    DEEP("0A0A0A0A1E1E14ECE2E2", "Deep", true),
    HIP_POP("0A0A0A14F6F614F61414", "Hip-Pop", true),
    JAZZ("0A0A1414ECEC00141E14", "Jazz", true),
    LATIN("00000000EFEFEF00192A", "Latin", true),
    ORIGINAL("F6F6F614281E00EC140A", "Original", true),
    SYMPHONY("001D000EEC280A2800D8", "Symphony", true),
    POP("F6F6F60A1E1E0AF6ECE2", "Pop", true),
    ROCK("0F0F0F14F6F60A141414", "Rock", true),
    VOCAL("ECECECEC0A14140A00E2", "Vocal", true),
    MORE_TREBLE("F1F1F1F6F6F60A141E28", "Treble+", true),
    LESS_TREBLE("0000000000ECE2E2E2D8", "Treble-", true),
    ELECTRONIC("1717120AE80A010A1212", "Electronic", true),
    BLUES("1E1E1E0AECEC14141E1E", "Blues", true),
    KEYBOARD("EBEBEB0404FC0C15040C", "Keyboard", true),
    PIANO("000000141E141E1E1414", "Piano", true),
    TRUMPET("2A2A21190800EFE7DFDF", "Trumpet", true),
    HEAVY_METAL("F31A11F3F3FC0812FF16", "Heavy Metal", true),
    ANIME("0D1403F6ECFA10FAF507", "Anime", true),
    SLOW_ROCK("1217170D03FEF4EFEAEA", "Slow Rock", true),
    PODCAST("E2E2E7112121191100EF", "Podcast", true),
    RELAXING("EFEFF811211900EF1108", "Relaxing", true),
    QUIET("11111108191911EFD5CE", "Quiet", true),
    AWAKE("120A00FAF5EFF7FD0709", "Awake", true),
    CRAZY("FF1B1B0EF8E610FC0CE8", "Crazy", true),
    FOLK("F009EBF6F9091504EDFC", "Folk", true),
    COUNTRY("F3050DEEEEFF12F9EEEE", "Country", true),
    RNB("22222201DFDF01090911", "R&B", true),
    PIANO_MORE_BASS("141414141E141E1E1414", "Piano + Bass+", false);

    val info: EQPresetInfo = EQPresetInfo(title, data, stock)

    companion object {
        fun fromName(name: String): EQPresetInfo? =
            entries.find { it.title == name }
                ?.let(EQPreset::info)

        fun fromData(data: String): EQPresetInfo =
            entries.find { it.data == data }
                ?.let(EQPreset::info)
                ?:EQPresetInfo("Unknown", data, false)
    }
}

data class EQPresetInfo(
    val name: String,
    val data: String,
    val stock: Boolean
)
