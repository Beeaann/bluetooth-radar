package dev.btradar.domain

/**
 * BLE address classification.
 *
 * Android only reports public-vs-random from API 35 (BluetoothDevice.getAddressType()). For
 * random addresses, the two most significant bits identify the sub-type. On older Android we
 * cannot tell a public address from a random one, so we report [UNKNOWN] plus a bit-pattern hint
 * rather than guessing.
 */
enum class AddressType(val label: String, val description: String, val rotates: Boolean?) {
    PUBLIC(
        "Public",
        "Manufacturer-assigned (IEEE) address. Stable over time.",
        false,
    ),
    RANDOM_STATIC(
        "Random static",
        "Random address that usually stays fixed until the device is reset or power-cycled.",
        false,
    ),
    RANDOM_RESOLVABLE(
        "Resolvable private (rotating)",
        "Privacy address that rotates periodically (commonly ~15 minutes). Only a bonded device " +
            "holding the identity key can link rotations, so the same physical device can appear " +
            "as several separate entries over time.",
        true,
    ),
    RANDOM_NON_RESOLVABLE(
        "Non-resolvable private (rotating)",
        "Temporary random address that cannot be linked to the device's identity. It may change " +
            "often, producing new entries for the same physical device.",
        true,
    ),
    RANDOM_RESERVED(
        "Random (reserved bit pattern)",
        "Reported as random, but the top address bits use a reserved pattern.",
        null,
    ),
    UNKNOWN(
        "Not reported by Android",
        "This Android version does not say whether the address is public or random.",
        null,
    );

    companion object {
        /** Value of BluetoothDevice.ADDRESS_TYPE_PUBLIC / ADDRESS_TYPE_RANDOM. */
        const val REPORTED_PUBLIC = 0
        const val REPORTED_RANDOM = 1

        fun classify(address: String, reportedType: Int?): AddressType = when (reportedType) {
            REPORTED_PUBLIC -> PUBLIC
            REPORTED_RANDOM -> randomSubtype(address) ?: RANDOM_RESERVED
            else -> UNKNOWN
        }

        /** Sub-type implied by the top two bits, *if* the address is random. */
        fun randomSubtype(address: String): AddressType? {
            val msb = address.take(2).toIntOrNull(16) ?: return null
            return when (msb shr 6) {
                0b11 -> RANDOM_STATIC
                0b01 -> RANDOM_RESOLVABLE
                0b00 -> RANDOM_NON_RESOLVABLE
                else -> null
            }
        }
    }
}
