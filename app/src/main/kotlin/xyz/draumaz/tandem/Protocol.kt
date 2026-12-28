package xyz.draumaz.tandem

import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKey

private val random = SecureRandom()
private const val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
fun pairingCode() = List(20) { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
fun validCode(code: String) = code.length == 20 && code.all { it in alphabet }

/** A fresh challenge prevents replay even when the same START is retried after a lost response. */
class Protocol(private val key: SecretKey) {
    private fun tag(vararg fields: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        return mac.doFinal(fields.joinToString("\u0000").toByteArray())
    }

    private fun read(input: DataInputStream): String {
        val size = input.readUnsignedShort()
        require(size in 1..512)
        return ByteArray(size).also { input.readFully(it) }.decodeToString(throwOnInvalidSequence = true)
    }

    private fun send(out: DataOutputStream, text: String, signature: ByteArray) {
        val data = text.toByteArray()
        require(data.size in 1..512)
        out.writeShort(data.size)
        out.write(data)
        out.write(signature)
        out.flush()
    }

    private fun verify(input: DataInputStream, expected: ByteArray) {
        val actual = ByteArray(32)
        input.readFully(actual)
        require(MessageDigest.isEqual(actual, expected)) { "Pairing code mismatch" }
    }

    fun serve(input: DataInputStream, out: DataOutputStream, handle: (String) -> String) {
        val nonce = pairingCode()
        send(out, nonce, tag("hp1", nonce))
        val request = read(input)
        verify(input, tag("request", nonce, request))
        require(request.matches(Regex("[A-Z2-9]{20} (STATUS|START|STOP [a-f0-9-]{36})")))
        val answer = handle(request.substringAfter(' '))
        send(out, answer, tag("reply", nonce, request, answer))
    }

    fun call(input: DataInputStream, out: DataOutputStream, request: String): String {
        val nonce = read(input)
        verify(input, tag("hp1", nonce))
        send(out, request, tag("request", nonce, request))
        val answer = read(input)
        verify(input, tag("reply", nonce, request, answer))
        return answer
    }

    // Setup runs on a separate, bonded and encrypted RFCOMM socket. The QR key
    // authenticates only this exchange. A fresh key is used for all later requests.
    suspend fun offer(input: DataInputStream, out: DataOutputStream, approve: suspend () -> Profile): String {
        val nonce = pairingCode()
        send(out, nonce, tag("invite", nonce))
        verify(input, tag("accept", nonce))
        val profile = approve()
        val permanent = pairingCode()
        val payload = permanent + " " + profile.encode()
        send(out, payload, tag("profile", nonce, payload))
        verify(input, tag("saved", nonce, permanent))
        return permanent
    }

    suspend fun accept(input: DataInputStream, out: DataOutputStream, save: suspend (Profile) -> Unit): String {
        val nonce = read(input)
        verify(input, tag("invite", nonce))
        out.write(tag("accept", nonce))
        out.flush()
        val payload = read(input)
        verify(input, tag("profile", nonce, payload))
        val permanent = payload.substringBefore(' ')
        require(validCode(permanent))
        save(Profile.decode(payload.substringAfter(' ')))
        out.write(tag("saved", nonce, permanent))
        out.flush()
        return permanent
    }
}
