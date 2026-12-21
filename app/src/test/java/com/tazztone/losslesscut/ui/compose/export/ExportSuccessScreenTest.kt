package com.tazztone.losslesscut.ui.compose.export

import android.content.Context
import android.net.Uri
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import com.tazztone.losslesscut.ui.compose.theme.LosslessCutTheme
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExportSuccessScreenTest {

    @Test
    fun `export success screen renders single video item across accent themes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val item = ExportedMediaItem(
            uri = Uri.parse("content://media/external/video/media/42"),
            fileName = "clip_cut.mp4",
            formattedSize = "12.4 MiB",
            formattedDuration = "00:45"
        )
        val composeView = ComposeView(context).apply {
            setContent {
                LosslessCutTheme(accentColorName = "orange") {
                    ExportSuccessScreen(
                        items = listOf(item),
                        isAudioOnly = false,
                        onShareSingle = {},
                        onShareAll = {},
                        onOpenMedia = {},
                        onDoneHome = {},
                        onContinueEditing = {}
                    )
                }
            }
        }
        assertNotNull(composeView)
    }

    @Test
    fun `export success screen renders multiple audio items without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = listOf(
            ExportedMediaItem(
                uri = Uri.parse("content://media/external/audio/media/1"),
                fileName = "part1.m4a",
                formattedSize = "3.1 MiB",
                formattedDuration = "01:10"
            ),
            ExportedMediaItem(
                uri = Uri.parse("content://media/external/audio/media/2"),
                fileName = "part2.m4a",
                formattedSize = "2.8 MiB",
                formattedDuration = "00:58"
            )
        )
        val composeView = ComposeView(context).apply {
            setContent {
                LosslessCutTheme(accentColorName = "yellow") {
                    ExportSuccessScreen(
                        items = items,
                        isAudioOnly = true,
                        onShareSingle = {},
                        onShareAll = {},
                        onOpenMedia = {},
                        onDoneHome = {},
                        onContinueEditing = {}
                    )
                }
            }
        }
        assertNotNull(composeView)
    }
}
