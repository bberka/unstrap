package org.openstrap.app.data.settings

import java.security.SecureRandom
import java.util.Locale

/**
 * Local network (LAN) server settings. Off by default; never included in backups so the bearer token stays on this
 * phone.
 */
data class LanServerConfig(
    val enabled: Boolean = false,
    val port: Int = DEFAULT_PORT,
    val token: String = "",
    val allowLiveHeartRate: Boolean = false,
    val mdnsEnabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = false,
) {
    override fun toString(): String =
        "LanServerConfig(enabled=$enabled, port=$port, token=${if (token.isEmpty()) "none" else "…"}, " +
            "allowLiveHeartRate=$allowLiveHeartRate, mdnsEnabled=$mdnsEnabled, wifiOnly=$wifiOnly, chargingOnly=$chargingOnly)"

    companion object {
        const val DEFAULT_PORT = 8443
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        private const val TOKEN_BYTES = 24

        /** Generates a 192-bit URL-safe hex bearer token. */
        fun generateToken(random: SecureRandom = SecureRandom()): String {
            val bytes = ByteArray(TOKEN_BYTES)
            random.nextBytes(bytes)
            return bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
        }
    }
}
