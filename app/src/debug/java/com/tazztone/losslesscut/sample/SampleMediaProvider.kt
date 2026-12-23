package com.tazztone.losslesscut.sample

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class SampleMediaType {
    VIDEO,
    AUDIO
}

/**
 * Debug-only provider that copies tiny pre-built MP4/M4A assets into MediaStore
 * so both video and audio editor flows open instantly without external files or
 * fragile on-device MediaCodec encoding.
 */
object SampleMediaProvider {
    val isAvailable: Boolean = true

    private const val TAG = "SampleMediaProvider"
    private const val COPY_BUFFER_BYTES = 16 * 1024

    private data class SampleSpec(
        val assetName: String,
        val displayName: String,
        val mimeType: String,
        val collection: Uri,
        val relativePath: String
    )

    private fun specFor(type: SampleMediaType): SampleSpec = when (type) {
        SampleMediaType.VIDEO -> SampleSpec(
            assetName = "sample_demo.mp4",
            displayName = "sample_demo.mp4",
            mimeType = "video/mp4",
            collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            relativePath = Environment.DIRECTORY_MOVIES + "/LosslessCut"
        )
        SampleMediaType.AUDIO -> SampleSpec(
            assetName = "sample_audio.m4a",
            displayName = "sample_audio.m4a",
            mimeType = "audio/mp4",
            collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            relativePath = Environment.DIRECTORY_MUSIC + "/LosslessCut"
        )
    }

    suspend fun getOrCreateSampleMedia(context: Context, type: SampleMediaType): Uri? {
        val spec = specFor(type)
        currentCoroutineContext().ensureActive()
        findExistingSample(context, spec)?.let { return it }
        return stageAssetIntoMediaStore(context, spec)
    }

    private fun findExistingSample(context: Context, spec: SampleSpec): Uri? {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.IS_PENDING
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf(spec.displayName, "${spec.relativePath}%")

        return try {
            context.contentResolver.query(spec.collection, projection, selection, selectionArgs, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val pendingCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_PENDING)
                while (cursor.moveToNext()) {
                    val isPending = cursor.getInt(pendingCol) != 0
                    val size = cursor.getLong(sizeCol)
                    if (!isPending && size > 0L) {
                        val candidate = ContentUris.withAppendedId(spec.collection, cursor.getLong(idCol))
                        val readable = try {
                            context.contentResolver.openFileDescriptor(candidate, "r")?.use { true } == true
                        } catch (_: Exception) {
                            false
                        }
                        if (readable) return candidate
                    }
                }
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed querying existing sample ${spec.displayName}", e)
            null
        }
    }

    private suspend fun stageAssetIntoMediaStore(context: Context, spec: SampleSpec): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, spec.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, spec.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, spec.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val outputUri = try {
            resolver.insert(spec.collection, values)
        } catch (e: Exception) {
            Log.e(TAG, "Failed inserting MediaStore row for ${spec.displayName}", e)
            null
        } ?: return null

        var succeeded = false
        try {
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            context.assets.open(spec.assetName).use { input ->
                val output = resolver.openOutputStream(outputUri, "w")
                    ?: error("Failed to open output stream for ${spec.displayName}")
                output.use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }

            val finalizeValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(outputUri, finalizeValues, null, null)
            succeeded = true
            return outputUri
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed staging sample asset ${spec.assetName}", e)
            return null
        } finally {
            if (!succeeded) {
                try {
                    resolver.delete(outputUri, null, null)
                } catch (_: Exception) {
                    // Best-effort cleanup of incomplete pending row.
                }
            }
        }
    }
}
