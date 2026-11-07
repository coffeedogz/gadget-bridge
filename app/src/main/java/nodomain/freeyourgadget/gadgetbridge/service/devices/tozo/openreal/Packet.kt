package nodomain.freeyourgadget.gadgetbridge.service.devices.tozo.openreal

import java.nio.ByteBuffer

enum class Property(value: Int) {
    VERSION(0x01),
    BATTERY(0x02),
    EQUALIZER(0x0b),
    BATTERY_UPDATE(0x0E),
    ;

    val value: Byte = (value and 0xFF).toByte()

    companion object {
        fun lookup(property: Byte):
            Property? = entries.firstOrNull {
            it.value == property
        }
    }
}

enum class Command(value: Int) {
    READ(0x00),
    WRITE(0x10),
    NOTIFY(0x20),
    ;

    val value: Byte = (value and 0xFF).toByte()

    companion object {
        fun lookup(property: Byte):
            Command? = entries.firstOrNull {
            it.value == property
        }
    }
}


@ConsistentCopyVisibility
data class Packet private constructor(
    val cmd: Command,
    val prop: Property,
    val data: List<Byte> = listOf()
) {
    val checksum: Byte = modsum(data)
    val typed: Array<Byte> get() = data.toTypedArray()
    val bytes: ByteArray get() = data.toByteArray()

    companion object {
        private const val PACKET_MIN_SIZE = 4

        private fun modsum(payload: List<Byte>):
            Byte = payload.sumOf(Byte::toInt).toByte()

        fun encode(
            cmd: Command,
            prop: Property,
            data: List<Byte> = emptyList()
        ) : ByteArray = ByteBuffer
            .allocate(PACKET_MIN_SIZE + data.size)
            .put(cmd.value)
            .put(prop.value)
            .put(data.size.toByte())
            .put(data.toByteArray())
            .put(modsum(data))
            .array()

        fun decode(payload: ByteArray): Packet {
            require(payload.size >= PACKET_MIN_SIZE) {
                "Payload must be at least 4 bytes"
            }

            val size = payload[2].toInt().and(0xFF)
            require(payload.size == size + PACKET_MIN_SIZE) {
                "Invalid packet length"
            }

            val data = payload.slice(3 until size.plus(3))
            require(modsum(data) == payload.last()) { "Corrupted packet" }

            val command = requireNotNull(Command.lookup(payload[0])) {
                "Unknown Command: %02x".format(payload[0])
            }

            val property = requireNotNull(Property.lookup(payload[1])) {
                "Unknown Property: %02x".format(payload[1])
            }

            return Packet(command, property, data)
        }
    }
}

data class EQBands(
    val ch20: Byte,
    val ch50: Byte,
    val ch100: Byte,
    val ch200: Byte,
    val ch400: Byte,
    val ch800: Byte,
    val ch1600: Byte,
    val ch3200: Byte,
    val ch6400: Byte,
    val ch12800: Byte
) {
    val data = listOf(
        ch20, ch50, ch100, ch200, ch400,
        ch800, ch1600, ch3200, ch6400, ch12800
    )

    val bytes: ByteArray get() = data.toByteArray()
    val typed: Array<Byte> get() = data.toTypedArray()

    private val string = (
        "Band { 20: %5.2f 50: %5.2f 100: %5.2f 200: %5.2f 400: %5.2f 800: %5.2f " +
        "1.6k: %5.2f 3.2k: %5.2f 6.4k: %5.2f 12.8k: %5.2f }"
    ).format(*data.map {
        it / 10.0
    }.toTypedArray())

    override fun toString(): String = string

    init {
        require(data.all {
           it in MIN_CB..MAX_CB
        }) {
            "Channel values must be between ${MIN_CB} and ${MAX_CB} cB"
        }
    }

    fun encode(): List<Byte> =
        data + TAIL + 1.toByte()

    companion object {
        private const val MIN_CB = -50
        private const val MAX_CB = 50
        private val TAIL = listOf<Byte>(5, 6, 7, 8, 10, 12, 14, 16, 18, 20)
        val SET_OK = listOf<Byte>(0)

        fun decode(bytes: ByteArray):
            EQBands = bytes
                .asList()
                .also { require(
                    it.size == 10 ||
                    it.size == 20 && it.slice(10 until 20)== TAIL
                ) }
                .slice(0 until 10)
                .let { EQBands(
                    it[0], it[1], it[2], it[3], it[4],
                    it[5], it[6], it[7], it[8], it[9]
                ) }
    }
}
