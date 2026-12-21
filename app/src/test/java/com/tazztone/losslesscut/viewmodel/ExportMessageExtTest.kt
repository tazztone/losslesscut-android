package com.tazztone.losslesscut.viewmodel

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tazztone.losslesscut.domain.usecase.ExportUseCase.ExportMessage
import com.tazztone.losslesscut.util.asString
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExportMessageExtTest {

    @Test
    fun failureWithCleanupResolvesNestedUiTextInEnglish() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val message = ExportMessage.FailureWithCleanup(
            base = ExportMessage.MergeFailed("boom"),
            cleanupDetails = "content://out"
        )

        assertEquals(
            "Merge failed: boom\nFailed to clean up output: content://out",
            message.toUiText("").asString(context)
        )
    }

    @Test
    @Config(qualifiers = "de")
    fun failureWithCleanupResolvesNestedUiTextInGerman() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val message = ExportMessage.FailureWithCleanup(
            base = ExportMessage.MergeFailed("boom"),
            cleanupDetails = "content://out"
        )

        assertEquals(
            "Zusammenfügen fehlgeschlagen: boom\nBereinigung der Ausgabe fehlgeschlagen: content://out",
            message.toUiText("").asString(context)
        )
    }
}
