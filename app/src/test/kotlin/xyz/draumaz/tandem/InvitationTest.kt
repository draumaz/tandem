package xyz.draumaz.tandem

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.*
import java.util.concurrent.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class InvitationTest {
    private val address = "22:33:44:55:66:77"

    private fun scan(invite: Invitation): String {
        val m = invite.matrix()
        val pixels = IntArray(m.width * m.height) { i -> if (m[i % m.width, i / m.width]) 0 else -1 }
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(
            RGBLuminanceSource(m.width, m.height, pixels)))).text
    }

    @Test fun offlineQrRoundTrip() {
        val qr = scan(Invitation(address))
        assertEquals(address, Invitation.parse(qr)?.address)
        assertNull(Invitation.parse("WIFI:S:unrelated;;"))
        assertNull(Invitation.parse(qr + "/unexpected"))
        assertNull(Invitation.parse(qr.replace("HP1", "HP2")))
        assertNull(Invitation.parse(qr.replace(address, "02:00:00:00:00:00")))
        assertNull(Invitation.parse(qr.dropLast(1) + "0"))
    }

    @Test fun profileSupportsSpecialCharacters() {
        val p = Profile("A:🌱 \"Test\"", "p a:ssw0rd\\!", true, true)
        val decoded = Profile.decode(p.encode())
        assertEquals(p.ssid, decoded.ssid)
        assertEquals(p.password, decoded.password)
        assertTrue(decoded.sae && decoded.hidden)
        assertThrows(IllegalArgumentException::class.java) { Profile("test", "", false, false) }
        assertThrows(IllegalArgumentException::class.java) { Profile.decode(":::") }
    }

    @Test(timeout = 5000) fun handshakeUsesFreshPermanentKeyAfterSaving() {
        val host = Invitation(address)
        val qr = scan(host)
        val client = Invitation.parse(qr)!!
        val incoming = PipedInputStream()
        val outgoing = PipedInputStream()
        val hostOutput = DataOutputStream(PipedOutputStream(incoming))
        val clientOutput = DataOutputStream(PipedOutputStream(outgoing))
        val executor = Executors.newSingleThreadExecutor()
        try {
            val finalKey = executor.submit<String> {
                runBlocking {
                    host.protocol().offer(DataInputStream(outgoing), hostOutput) {
                        Profile("Phone Wi-Fi", "test1234", false, false)
                    }
                }
            }
            val key = runBlocking {
                client.protocol().accept(DataInputStream(incoming), clientOutput) {
                    assertEquals("Phone Wi-Fi", it.ssid)
                    assertEquals("test1234", it.password)
                }
            }
            assertEquals(key, finalKey.get(2, TimeUnit.SECONDS))
            assertFalse(qr.contains(key))
            assertFalse(qr.contains("test1234"))
        } finally { executor.shutdownNow() }
    }

    @Test fun unauthenticatedRequestCannotReadProfile() {
        val input = DataInputStream(ByteArrayInputStream(ByteArray(32)))
        val output = DataOutputStream(ByteArrayOutputStream())
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                Invitation(address).protocol().offer(input, output) { throw AssertionError("Profile accessed") }
            }
        }
    }
}
