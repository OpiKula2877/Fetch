package com.fetch.feature.lock

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.BackupManager
import com.fetch.core.data.LockRepository
import com.fetch.core.data.PinResult
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.PinDots
import com.fetch.core.designsystem.PinPad
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class LockState(
    val entered: String = "",
    val errorKey: Int = 0,
    val message: String = "Enter PIN",
    val checking: Boolean = false,
    val biometric: Boolean = false,
    val wiped: Boolean = false,
)

@HiltViewModel
class LockViewModel @Inject constructor(
    private val lock: LockRepository,
    private val backup: BackupManager,
    settings: SettingsStore,
) : ViewModel() {
    private val _state = MutableStateFlow(LockState())
    val state: StateFlow<LockState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settings.settings.collect { s -> _state.update { it.copy(biometric = s.appLockBiometric) } }
        }
    }

    fun digit(d: Char) {
        val s = _state.value
        if (s.checking || s.entered.length >= MAX) return
        val next = s.entered + d
        _state.update { it.copy(entered = next) }
        if (next.length == lock.pinLength) check(next)
    }

    val pinLength: Int get() = lock.pinLength

    fun delete() = _state.update { it.copy(entered = it.entered.dropLast(1)) }

    fun biometricOk() = lock.unlockWithBiometric()

    private fun check(pin: String) {
        _state.update { it.copy(checking = true) }
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { lock.submit(pin) }
            when (r) {
                PinResult.UNLOCKED -> _state.update { LockState(biometric = it.biometric) }
                PinResult.PANIC -> {
                    withContext(Dispatchers.IO) { backup.wipeEverything() }
                    _state.update { it.copy(wiped = true) }
                }
                PinResult.LOCKED_OUT -> lockedOut()
                PinResult.WRONG -> {
                    fail()
                    if (lock.lockoutRemainingMs > 0) lockedOut()
                }
            }
        }
    }

    private fun fail() = _state.update { it.copy(entered = "", errorKey = it.errorKey + 1, checking = false, message = "Wrong PIN") }

    private suspend fun lockedOut() {
        _state.update { it.copy(entered = "", errorKey = it.errorKey + 1, checking = true) }
        while (lock.lockoutRemainingMs > 0) {
            _state.update { it.copy(message = "Too many tries · wait ${lock.lockoutRemainingMs / 1000 + 1}s") }
            delay(500)
        }
        _state.update { it.copy(checking = false, message = "Enter PIN") }
    }

    private companion object { const val MAX = 8 }
}

/** Full-screen lock. [onWiped] runs after the panic PIN erased everything. */
@Composable
fun LockScreen(onWiped: () -> Unit, vm: LockViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val length = vm.pinLength
    val context = LocalContext.current
    val c = Fetch.colors
    LaunchedEffect(state.wiped) { if (state.wiped) onWiped() }

    val activity = context as? FragmentActivity
    val canBio = remember(activity) {
        activity != null && BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    }
    val prompt: () -> Unit = {
        if (activity != null) {
            val p = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = vm.biometricOk()
                },
            )
            p.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock Fetch")
                    .setNegativeButtonText("Use PIN")
                    .setAllowedAuthenticators(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
                    .build(),
            )
        }
    }
    LaunchedEffect(state.biometric, canBio) { if (state.biometric && canBio) prompt() }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("lock"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Text("FETCH", style = Fetch.type.wordmark, color = c.text)
        Spacer(Modifier.height(6.dp))
        Text("// locked", style = Fetch.type.meta, color = c.textMuted)
        Spacer(Modifier.height(40.dp))
        PinDots(length = length, filled = state.entered.length, errorKey = state.errorKey)
        Spacer(Modifier.height(16.dp))
        Text(state.message, style = Fetch.type.small, color = if (state.errorKey > 0 && state.message != "Enter PIN") c.danger else c.textSecondary)
        Spacer(Modifier.weight(1f))
        PinPad(
            onDigit = vm::digit,
            onDelete = vm::delete,
            extra = if (state.biometric && canBio) {
                { IconBtn(FetchIcons.Fingerprint, "Unlock with biometrics", prompt, tint = c.text, size = 56.dp, iconSize = 24.dp) }
            } else null,
        )
        Spacer(Modifier.height(32.dp))
    }
}
