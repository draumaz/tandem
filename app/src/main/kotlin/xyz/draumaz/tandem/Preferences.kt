package xyz.draumaz.tandem

import android.content.Context
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.first

val Context.store by preferencesDataStore("device")

data class Setup(
    val host: Boolean, val address: String, val name: String,
    val ssid: String, val listening: Boolean, val session: String = ""
)

private val role = booleanPreferencesKey("host")
private val address = stringPreferencesKey("address")
private val name = stringPreferencesKey("name")
private val ssid = stringPreferencesKey("ssid")
private val listening = booleanPreferencesKey("listening")
private val session = stringPreferencesKey("session")

fun Preferences.setup(): Setup? = this[role]?.let {
    Setup(it, this[address]!!, this[name]!!, this[ssid].orEmpty(),
        this[listening] == true, this[session].orEmpty())
}

suspend fun Context.loadSetup() = store.data.first().setup()

suspend fun Context.save(s: Setup) {
    store.edit {
        it[role] = s.host
        it[address] = s.address
        it[name] = s.name
        it[ssid] = s.ssid
        it[listening] = s.listening
        it[session] = s.session
    }
}

object PairKey {
    private const val alias = "tandem-v1"
    private fun vault() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun import(code: String) {
        require(validCode(code))
        val digest = MessageDigest.getInstance("SHA-256").digest(code.toByteArray())
        val key = SecretKeySpec(digest, "HmacSHA256")
        val policy = KeyProtection.Builder(KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setDigests(KeyProperties.DIGEST_SHA256).build()
        vault().setEntry(alias, KeyStore.SecretKeyEntry(key), policy)
    }

    fun get() = vault().getKey(alias, null) as? SecretKey ?: error("Pair again on both devices")
    fun clear() = vault().deleteEntry(alias)
}
