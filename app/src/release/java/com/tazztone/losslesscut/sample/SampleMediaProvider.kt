package com.tazztone.losslesscut.sample

import android.content.Context
import android.net.Uri

enum class SampleMediaType {
    VIDEO,
    AUDIO
}

/**
 * Release no-op stub so sample media assets and logic stay out of production APKs.
 */
object SampleMediaProvider {
    val isAvailable: Boolean = false

    suspend fun getOrCreateSampleMedia(context: Context, type: SampleMediaType): Uri? = null
}
