package com.fetch.core.data

import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.ctEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class PinResult { UNLOCKED, PANIC, WRONG, LOCKED_OUT }

/**
 * App lock with an Argon2id-hashed PIN and an optional panic PIN.
 * After 5 wrong attempts the lock refuses for 30 s, doubling each time.
 */
@Singleton
class LockRepository @Inject constructor(private val vault: KeyVault) {
    private val _locked = MutableStateFlow(hasPin)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var failures = 0
    private var lockedUntil = 0L
    @Volatile var backgroundedAt: Long? = null

    val hasPin: Boolean get() = vault.contains(PIN)
    val hasPanicPin: Boolean get() = vault.contains(PANIC)

    fun setPin(pin: String) {
        require(pin.length >= 4 && pin.all(Char::isDigit)) { "Use at least 4 digits" }
        vault.put(PIN, hash(pin))
        vault.put(PIN_LEN, byteArrayOf(pin.length.toByte()))
        if (hasPanicPin) vault.remove(PANIC)
    }

    /** PIN length, so the lock can check as soon as the last digit is typed. */
    val pinLength: Int get() = vault.get(PIN_LEN)?.firstOrNull()?.toInt() ?: 4

    fun clearPin() {
        vault.remove(PIN)
        vault.remove(PIN_LEN)
        vault.remove(PANIC)
        _locked.value = false
    }

    fun setPanicPin(pin: String) {
        require(pin.length >= 4 && pin.all(Char::isDigit)) { "Use at least 4 digits" }
        require(pin.length == pinLength) { "Use the same number of digits as your PIN" }
        require(!matches(PIN, pin)) { "The panic PIN must differ from your PIN" }
        vault.put(PANIC, hash(pin))
    }

    fun clearPanicPin() = vault.remove(PANIC)

    fun lock() {
        if (hasPin) _locked.value = true
    }

    fun unlockWithBiometric() {
        failures = 0
        _locked.value = false
    }

    fun submit(pin: String, now: Long = System.currentTimeMillis()): PinResult {
        if (now < lockedUntil) return PinResult.LOCKED_OUT
        if (matches(PANIC, pin)) return PinResult.PANIC
        if (matches(PIN, pin)) {
            failures = 0
            _locked.value = false
            return PinResult.UNLOCKED
        }
        failures++
        if (failures >= 5) lockedUntil = now + 30_000L * (1L shl (failures - 5).coerceAtMost(6))
        return PinResult.WRONG
    }

    val lockoutRemainingMs: Long get() = (lockedUntil - System.currentTimeMillis()).coerceAtLeast(0)

    /** Called when the app returns to the foreground. */
    fun onForeground(delaySeconds: Long, now: Long = System.currentTimeMillis()) {
        val bg = backgroundedAt ?: return
        backgroundedAt = null
        if (hasPin && now - bg >= delaySeconds * 1000) _locked.value = true
    }

    private fun matches(key: String, pin: String): Boolean {
        val stored = vault.get(key) ?: return false
        val salt = stored.copyOfRange(0, 16)
        return hash(pin, salt).ctEquals(stored)
    }

    private fun hash(pin: String, salt: ByteArray = Rand.bytes(16)): ByteArray =
        salt + Kdf.argon2id(pin.toByteArray(), salt, memoryKiB = 16 * 1024, iterations = 2)

    private companion object {
        const val PIN = "lock_pin"
        const val PANIC = "lock_panic"
        const val PIN_LEN = "lock_pin_len"
    }
}
