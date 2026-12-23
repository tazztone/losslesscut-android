package com.tazztone.losslesscut.engine.muxing

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject

/**
 * Handles setting data sources for MediaExtractor and MediaMetadataRetriever,
 * dealing with Android SAF Uri challenges.
 */
class MediaDataSource @Inject constructor(@param:ApplicationContext private val context: Context) {

    fun setExtractorSource(extractor: MediaExtractor, uriString: String) {
        val uri = Uri.parse(uriString)
        try {
            extractor.setDataSource(context, uri, null)
        } catch (e: SecurityException) {
            throw e
        } catch (e: IOException) {
            Log.e(TAG, "MediaExtractor failed for authority: ${uri.authority}, trying FileDescriptor", e)
            openExtractorViaDescriptor(extractor, uri, e)
        } catch (@Suppress("TooGenericExceptionCaught") e: RuntimeException) {
            // OEM extractors can throw arbitrary RuntimeExceptions for SAF URIs; fall back to FD.
            Log.e(TAG, "MediaExtractor runtime failure for authority: ${uri.authority}, trying FileDescriptor", e)
            openExtractorViaDescriptor(extractor, uri, e)
        }
    }

    private fun openExtractorViaDescriptor(extractor: MediaExtractor, uri: Uri, cause: Exception) {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            extractor.setDataSource(pfd.fileDescriptor)
        } ?: throw IOException("Could not open FileDescriptor", cause)
    }

    fun setRetrieverSource(retriever: MediaMetadataRetriever, uriString: String) {
        val uri = Uri.parse(uriString)
        try {
            retriever.setDataSource(context, uri)
        } catch (e: SecurityException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: RuntimeException) {
            // MediaMetadataRetriever throws IllegalArgumentException or native RuntimeException on SAF URIs.
            Log.e(TAG, "MediaMetadataRetriever failed for authority: ${uri.authority}, trying FileDescriptor", e)
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                retriever.setDataSource(pfd.fileDescriptor)
            } ?: throw IOException("Could not open FileDescriptor", e)
        }
    }

    companion object {
        private const val TAG = "MediaDataSource"
    }
}
