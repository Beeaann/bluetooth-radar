package dev.btradar.domain

import java.util.Locale

/** Pure-Kotlin decoding of advertising payloads. No Android dependencies, so it is unit tested. */
object AdvertisementDecoder {

    private const val BASE_UUID_SUFFIX = "-0000-1000-8000-00805f9b34fb"

    data class AdStructure(val type: Int, val typeName: String, val dataHex: String)

    data class IBeacon(val uuid: String, val major: Int, val minor: Int, val measuredPower: Int)

    // ---------------------------------------------------------------- hex helpers

    fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.filter { !it.isWhitespace() }
        require(clean.length % 2 == 0) { "Odd-length hex" }
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** "0215ab" -> "02 15 AB" for display. */
    fun prettyHex(hex: String): String =
        hex.uppercase(Locale.US).chunked(2).joinToString(" ")

    private val HEX = "0123456789abcdef".toCharArray()

    // ---------------------------------------------------------------- AD structures

    /**
     * Splits a raw advertisement into AD structures. Stops at the first zero length byte, which is
     * where Android's zero padding of legacy advertisements begins.
     */
    fun parseAdStructures(raw: ByteArray): List<AdStructure> {
        val out = mutableListOf<AdStructure>()
        var i = 0
        while (i < raw.size) {
            val len = raw[i].toInt() and 0xFF
            // A structure occupies raw[i+1 .. i+len]; stop on padding or truncation.
            if (len == 0 || i + len >= raw.size) break
            val type = raw[i + 1].toInt() and 0xFF
            val data = raw.copyOfRange(i + 2, i + 1 + len)
            out += AdStructure(type, AssignedNumbers.adTypes[type] ?: "Type 0x%02X".format(type), toHex(data))
            i += len + 1
        }
        return out
    }

    /** Length of the meaningful prefix of a zero-padded raw advertisement. */
    fun significantLength(raw: ByteArray): Int {
        var i = 0
        while (i < raw.size) {
            val len = raw[i].toInt() and 0xFF
            if (len == 0 || i + len >= raw.size) break
            i += len + 1
        }
        return i
    }

    // ---------------------------------------------------------------- flags / appearance

    fun decodeFlags(flags: Int): List<String> = buildList {
        if (flags and 0x01 != 0) add("LE Limited Discoverable")
        if (flags and 0x02 != 0) add("LE General Discoverable")
        if (flags and 0x04 != 0) add("BR/EDR Not Supported")
        if (flags and 0x08 != 0) add("Simultaneous LE + BR/EDR (Controller)")
        if (flags and 0x10 != 0) add("Simultaneous LE + BR/EDR (Host)")
        if (isEmpty()) add("None set")
    }

    /** Appearance from the raw AD structures (type 0x19, little-endian uint16). */
    fun appearance(structures: List<AdStructure>): String? {
        val s = structures.firstOrNull { it.type == 0x19 } ?: return null
        val b = fromHex(s.dataHex)
        if (b.size < 2) return null
        val value = (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
        val category = AssignedNumbers.appearanceCategories[value shr 6] ?: "Category ${value shr 6}"
        return "%s (0x%04X)".format(category, value)
    }

    // ---------------------------------------------------------------- UUIDs

    /** Returns the 16-bit alias if [uuid] is on the Bluetooth base UUID, else null. */
    fun shortUuid(uuid: String): Int? {
        val u = uuid.lowercase(Locale.US)
        if (u.length != 36 || !u.startsWith("0000") || !u.endsWith(BASE_UUID_SUFFIX)) return null
        return u.substring(4, 8).toIntOrNull(16)
    }

    fun formatUuid(uuid: String): String =
        shortUuid(uuid)?.let { "0x%04X".format(it) } ?: uuid.uppercase(Locale.US)

    fun serviceName(uuid: String): String? = shortUuid(uuid)?.let { AssignedNumbers.services[it] }

    // ---------------------------------------------------------------- vendor formats

    fun decodeIBeacon(entry: ManufacturerEntry): IBeacon? {
        if (entry.companyId != 0x004C) return null
        val b = runCatching { fromHex(entry.dataHex) }.getOrNull() ?: return null
        if (b.size < 23 || b[0].toInt() != 0x02 || b[1].toInt() != 0x15) return null
        val u = toHex(b.copyOfRange(2, 18))
        val uuid = "${u.substring(0, 8)}-${u.substring(8, 12)}-${u.substring(12, 16)}-" +
            "${u.substring(16, 20)}-${u.substring(20)}"
        val major = ((b[18].toInt() and 0xFF) shl 8) or (b[19].toInt() and 0xFF)
        val minor = ((b[20].toInt() and 0xFF) shl 8) or (b[21].toInt() and 0xFF)
        return IBeacon(uuid.uppercase(Locale.US), major, minor, b[22].toInt())
    }

    /** Apple manufacturer data is a sequence of (type, length, payload) TLVs. */
    fun decodeAppleContinuity(entry: ManufacturerEntry): List<String> {
        if (entry.companyId != 0x004C) return emptyList()
        val b = runCatching { fromHex(entry.dataHex) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<String>()
        var i = 0
        while (i + 1 < b.size) {
            val type = b[i].toInt() and 0xFF
            val len = b[i + 1].toInt() and 0xFF
            out += AssignedNumbers.appleContinuityTypes[type] ?: "Type 0x%02X".format(type)
            i += 2 + len
        }
        return out
    }

    /** Human readable summary of an Eddystone frame (service data on 0xFEAA). */
    fun decodeEddystone(entry: ServiceDataEntry): String? {
        if (shortUuid(entry.uuid) != 0xFEAA) return null
        val b = runCatching { fromHex(entry.dataHex) }.getOrNull() ?: return null
        if (b.isEmpty()) return null
        return when (b[0].toInt() and 0xFF) {
            0x00 -> if (b.size >= 18) {
                "UID  namespace ${toHex(b.copyOfRange(2, 12)).uppercase(Locale.US)}  " +
                    "instance ${toHex(b.copyOfRange(12, 18)).uppercase(Locale.US)}  tx@0m ${b[1].toInt()} dBm"
            } else "UID (truncated)"
            0x10 -> if (b.size >= 3) "URL  ${decodeEddystoneUrl(b)}  tx@0m ${b[1].toInt()} dBm" else "URL (truncated)"
            0x20 -> if (b.size >= 14 && b[1].toInt() == 0) {
                val mv = u16(b, 2)
                val tempRaw = ((b[4].toInt() shl 8) or (b[5].toInt() and 0xFF)).toShort().toInt()
                val temp = if (tempRaw == -0x8000) "n/a" else "%.1f °C".format(tempRaw / 256.0)
                "TLM  battery ${if (mv == 0) "n/a" else "$mv mV"}  temp $temp  " +
                    "adv count ${u32(b, 6)}  uptime ${u32(b, 10) / 10} s"
            } else "TLM (encrypted or truncated)"
            0x30 -> "EID (ephemeral identifier)"
            else -> "Unknown frame 0x%02X".format(b[0].toInt() and 0xFF)
        }
    }

    fun decodeEddystoneUrl(frame: ByteArray): String {
        val schemes = listOf("http://www.", "https://www.", "http://", "https://")
        val expansions = listOf(
            ".com/", ".org/", ".edu/", ".net/", ".info/", ".biz/", ".gov/",
            ".com", ".org", ".edu", ".net", ".info", ".biz", ".gov",
        )
        val sb = StringBuilder(schemes.getOrElse(frame[2].toInt() and 0xFF) { "?" })
        for (i in 3 until frame.size) {
            val c = frame[i].toInt() and 0xFF
            if (c < expansions.size) sb.append(expansions[c]) else if (c in 0x21..0x7E) sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)

    // ---------------------------------------------------------------- summaries

    /** Best guess at the vendor for list display, with its source made explicit. */
    fun manufacturerLabel(device: BleDevice): String? {
        device.manufacturerData.firstOrNull()?.let { m ->
            return AssignedNumbers.companyName(m.companyId) ?: "Company 0x%04X".format(m.companyId)
        }
        (device.serviceUuids + device.serviceData.map { it.uuid }).forEach { uuid ->
            shortUuid(uuid)?.let { AssignedNumbers.serviceOwners[it] }?.let { return "$it (service UUID)" }
        }
        return null
    }

    fun phyName(phy: Int?): String? = when (phy) {
        null -> null
        1 -> "LE 1M"
        2 -> "LE 2M"
        3 -> "LE Coded"
        else -> "PHY $phy"
    }
}
