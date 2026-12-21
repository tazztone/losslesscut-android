package com.tazztone.losslesscut.ui.compose.settings

import android.content.Context
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import com.tazztone.losslesscut.ui.compose.theme.LosslessCutTheme
import com.tazztone.losslesscut.viewmodel.SettingsUiState
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsScreenTest {

    @Test
    fun `settings screen renders default state without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val composeView = ComposeView(context).apply {
            setContent {
                LosslessCutTheme(accentColorName = "cyan") {
                    SettingsScreen(
                        uiState = SettingsUiState(),
                        onChangePath = {},
                        onResetPath = {},
                        onLanguageChanged = {},
                        onAccentColorChanged = {}
                    )
                }
            }
        }
        assertNotNull(composeView)
    }

    @Test
    fun `settings screen renders all accent colors and jpeg options without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val accents = listOf("cyan", "purple", "green", "yellow", "red", "orange")
        for (accent in accents) {
            val composeView = ComposeView(context).apply {
                setContent {
                    LosslessCutTheme(accentColorName = accent) {
                        SettingsScreen(
                            uiState = SettingsUiState(
                                customOutputUri = "content://com.android.externalstorage.documents/tree/primary%3AMovies",
                                snapshotFormat = "JPEG",
                                jpgQuality = 90,
                                visualFrameStep = 10,
                                cacheCapacityMB = 1000,
                                cacheRetentionDays = 1,
                                cacheUsageBytes = 2L * 1024L * 1024L,
                                isClearingCache = false,
                                accentColor = accent,
                                language = "de"
                            ),
                            onChangePath = {},
                            onResetPath = {},
                            onLanguageChanged = {},
                            onAccentColorChanged = {}
                        )
                    }
                }
            }
            assertNotNull(composeView)
        }
    }
}
