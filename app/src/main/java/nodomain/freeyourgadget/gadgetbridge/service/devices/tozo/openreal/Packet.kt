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
