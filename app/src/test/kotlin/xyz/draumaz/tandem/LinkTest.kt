package xyz.draumaz.tandem

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.concurrent.*
import javax.crypto.spec.SecretKeySpec

class LinkTest {
    private fun key(n: Int) = SecretKeySpec(ByteArray(32) { n.toByte() }, "HmacSHA256")

    @Test fun codeFormat() {
        repeat(100) { assertTrue(validCode(pairingCode())) }
        assertFalse(validCode("1".repeat(20)))
        assertFalse(validCode("short"))
    }

    @Test fun manualHotspotCannotBeStopped() {
        val session = Sessions()
        assertEquals("OFF", session.status())
        session.observe(true)
        assertEquals("EXTERNAL", session.status())
        assertFalse(session.canStop(""))
        assertFalse(session.canStop("forged"))
    }

    @Test fun restartInvalidatesOwnership() {
        val session = Sessions()
        session.observe(true)
        session.claim("first")
        session.observe(true)
        assertTrue(session.canStop("first"))
        session.observe(false)
        session.observe(true)
        assertFalse(session.canStop("first"))
        session.claim("next")
        assertFalse(session.canStop("first"))
        assertTrue(session.canStop("next"))
    }

    private fun exchange(command: String, otherKey: Int = 1, handle: (String) -> String): String {
        val client = PipedInputStream()
        val server = PipedInputStream()
        val replies = DataOutputStream(PipedOutputStream(client))
        val requests = DataOutputStream(PipedOutputStream(server))
        val worker = Executors.newSingleThreadExecutor()
        try {
            val future = worker.submit {
                replies.use {
                    Protocol(key(1)).serve(DataInputStream(server), replies, handle)
                }
            }
            val reply = requests.use {
                Protocol(key(otherKey)).call(DataInputStream(client), requests, pairingCode() + " " + command)
            }
            future.get(2, TimeUnit.SECONDS)
            return reply
        } finally {
            client.close()
            server.close()
            worker.shutdownNow()
        }
    }

    @Test(timeout = 5000) fun roundTrip() {
        for (command in listOf("START", "STOP 0f65e8db-ecb3-45a8-a58f-fd441fc91123", "STATUS")) {
            assertEquals("OFF", exchange(command) { assertEquals(command, it); "OFF" })
        }
    }

    @Test(timeout = 5000) fun wrongKeyRejectedBeforeExecution() {
        var handled = false
        assertThrows(IllegalArgumentException::class.java) {
            exchange("START", 2) { handled = true; "OFF" }
        }
        assertFalse(handled)
    }

    @Test(timeout = 5000) fun malformedCommandIsNotDispatched() {
        var handled = false
        assertThrows(EOFException::class.java) {
            exchange("STOP") { handled = true; "OFF" }
        }
        assertFalse(handled)
    }

    @Test fun truncatedAndOversizedMessagesRejected() {
        for (bytes in listOf(byteArrayOf(0, 4, 65), byteArrayOf(2, 1))) {
            assertThrows(Exception::class.java) {
                Protocol(key(1)).serve(DataInputStream(bytes.inputStream()),
                    DataOutputStream(ByteArrayOutputStream())) { throw AssertionError() }
            }
        }
    }
}
