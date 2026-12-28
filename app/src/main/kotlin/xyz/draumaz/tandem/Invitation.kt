package xyz.draumaz.tandem

import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

private val btAddress = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

/** The QR contains no network credentials. The listener's lifetime enforces expiry
 * even if the offline phone doesn't have the right wall clock time. */
class Invitation(val address: String, private val secret: String = pairingCode()) {
    init {
        require(address.matches(btAddress) && address !in setOf(
            "02:00:00:00:00:00", "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF"))
        require(validCode(secret))
    }

    fun protocol() = Protocol(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
    fun matrix() = QRCodeWriter().encode("HP1/$address/$secret", BarcodeFormat.QR_CODE, 480, 480)

    companion object {
        fun parse(text: String): Invitation? {
            if (text.length != 42 || !text.startsWith("HP1/") || text[21] != '/') return null
            return try { Invitation(text.substring(4, 21), text.substring(22)) }
            catch (_: IllegalArgumentException) { null }
        }
    }
}

/** Kept only in memory during setup. Never include credentials in toString or error messages. */
class Profile(val ssid: String, val password: String, val sae: Boolean, val hidden: Boolean) {
    init {
        require(ssid.isNotBlank() && ssid.toByteArray().size <= 32)
        require(password.toByteArray().size in (if (sae) 1 else 8)..63 && password != "*")
        require(listOf(ssid, password).none { value -> value.any { it.isISOControl() } })
    }

    private fun field(value: String) = Base64.getEncoder().encodeToString(value.toByteArray())
    fun encode() = listOf(field(ssid), field(password), sae, hidden).joinToString(":")

    companion object {
        fun decode(data: String): Profile {
            val parts = data.split(':')
            require(parts.size == 4)
            fun field(index: Int) = Base64.getDecoder().decode(parts[index]).decodeToString(throwOnInvalidSequence = true)
            return Profile(field(0), field(1), parts[2].toBooleanStrict(), parts[3].toBooleanStrict())
        }
    }
}
