package com.tazztone.losslesscut.ui.compose.loading

import android.content.Context
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LoadingOverlayHostTest {

    @Test
    fun showMakesViewVisibleAndHideDefersGoneUntilExitCompletes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val composeView = ComposeView(context).apply { visibility = View.GONE }
        val host = LoadingOverlayHost(composeView)

        host.show(progress = 25, message = "Working…", accentColorName = "cyan")
        assertEquals(View.VISIBLE, composeView.visibility)

        host.hide()
        assertEquals(
            "Overlay must remain VISIBLE while exit animation runs",
            View.VISIBLE,
            composeView.visibility
        )
    }
}
