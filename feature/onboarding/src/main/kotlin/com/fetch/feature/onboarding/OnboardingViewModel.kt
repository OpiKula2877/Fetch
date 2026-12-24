package com.fetch.feature.onboarding

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.BackupManager
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.engine.MessagingEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class OnboardingStep { WELCOME, NAME, GENERATING, CARD, RESTORE, LINK }

data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val name: String = "",
    val identity: LocalIdentity? = null,
    val restoreUri: Uri? = null,
    val restorePassword: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val restored: Boolean = false,
)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val identity: IdentityRepository,
    private val engine: MessagingEngine,
    private val backup: BackupManager,
) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    fun go(step: OnboardingStep) = _state.update { it.copy(step = step, error = null) }
    fun setName(v: String) = _state.update { it.copy(name = v.take(40), error = null) }
    fun setRestorePassword(v: String) = _state.update { it.copy(restorePassword = v, error = null) }
    fun setRestoreUri(uri: Uri?) = _state.update { it.copy(restoreUri = uri, error = null) }

    fun create() {
        val name = _state.value.name.trim()
        if (name.isEmpty()) {
            _state.update { it.copy(error = "Pick a name") }
            return
        }
        _state.update { it.copy(step = OnboardingStep.GENERATING, busy = true) }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val result = runCatching {
                withContext(Dispatchers.Default) {
                    val id = identity.create(name)
                    identity.passwordKey() // derive once now so the first request is not slow
                    id
                }
            }
            // Let the key animation finish its pass; it is the one moment worth seeing.
            delay((1600 - (System.currentTimeMillis() - started)).coerceAtLeast(0))
            result.onSuccess { id ->
                engine.start()
                _state.update { it.copy(step = OnboardingStep.CARD, identity = id, busy = false) }
            }.onFailure { e ->
                _state.update { it.copy(step = OnboardingStep.NAME, busy = false, error = e.message ?: "Could not create keys") }
            }
        }
    }

    fun restore() {
        val s = _state.value
        val uri = s.restoreUri ?: return _state.update { it.copy(error = "Choose a backup file") }
        if (s.restorePassword.isEmpty()) return _state.update { it.copy(error = "Enter the backup password") }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = runCatching {
                context.contentResolver.openInputStream(uri)?.use { backup.restore(s.restorePassword, it) }
                    ?: error("Cannot open that file")
            }
            _state.update {
                if (result.isSuccess) it.copy(busy = false, restored = true)
                else it.copy(busy = false, error = result.exceptionOrNull()?.message ?: "Restore failed")
            }
        }
    }
}
