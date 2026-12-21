package com.tazztone.losslesscut.ui.compose.loading

import android.view.View
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.tazztone.losslesscut.ui.compose.theme.LosslessCutTheme
import kotlinx.coroutines.flow.MutableStateFlow

data class LoadingOverlayUiState(
    val isVisible: Boolean = false,
    val progress: Int = 0,
    val message: String? = null,
    val accentColorName: String? = null
)

/**
 * Keeps a single Compose composition mounted inside XML hosts so AnimatedVisibility
 * runs smoothly without calling setContent{} on every editor state emission.
 */
class LoadingOverlayHost(private val composeView: ComposeView) {

    private val state = MutableStateFlow(LoadingOverlayUiState())

    init {
        composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        composeView.setContent {
            val uiState by state.collectAsState()
            LosslessCutTheme(accentColorName = uiState.accentColorName) {
                LoadingOverlay(
                    progress = uiState.progress,
                    message = uiState.message,
                    isVisible = uiState.isVisible,
                    onHidden = {
                        if (!state.value.isVisible && composeView.visibility != View.GONE) {
                            composeView.visibility = View.GONE
                        }
                    }
                )
            }
        }
    }

    fun show(progress: Int, message: String?, accentColorName: String?) {
        state.value = LoadingOverlayUiState(
            isVisible = true,
            progress = progress,
            message = message,
            accentColorName = accentColorName
        )
        composeView.visibility = View.VISIBLE
    }

    fun hide() {
        val current = state.value
        if (current.isVisible) {
            state.value = current.copy(isVisible = false)
        }
    }
}
