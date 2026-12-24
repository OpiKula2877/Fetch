package androidx.hilt.navigation.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel

/** Makes the models of the account on screen. */
val LocalModels = staticCompositionLocalOf<ViewModelProvider.Factory> { error("No account here") }

@Composable
inline fun <reified T : ViewModel> hiltViewModel(key: String? = null): T = viewModel(key = key, factory = LocalModels.current)
