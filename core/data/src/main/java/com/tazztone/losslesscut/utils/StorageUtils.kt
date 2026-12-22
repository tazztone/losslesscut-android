package com.tazztone.losslesscut.utils

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.documentfile.provider.DocumentFile
import com.tazztone.losslesscut.data.AppPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import com.tazztone.losslesscut.domain.di.IoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

sealed class MediaDeletionResult {
    data class Success(val removedUris: List<Uri>) : MediaDeletionResult()
    data class RequiresPermissionPrompt(
        val intentSender: IntentSender,
        val mediaStoreUris: List<Uri>,
        val deferredDocumentUris: List<Uri>
    ) : MediaDeletionResult()
    data class Failed(
        val exception: Throwable,
        val removedUris: List<Uri>,
        val remainingUris: List<Uri>
    ) : MediaDeletionResult()
}

@Singleton
class StorageUtils @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: AppPreferences,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {

    suspend fun getFileName(uri: Uri): String = withContext(ioDispatcher) {
        var name = "video.mp4"
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0) ?: "video.mp4"
                }
            }
        name
    }


    suspend fun createMediaOutputUri(fileName: String, isAudioOnly: Boolean, suffix: String? = null): Uri? {
        val safeInputName = sanitizeFileName(fileName, if (isAudioOnly) "audio.m4a" else "video.mp4")
        val baseName = safeInputName.substringBeforeLast(".")
        val extension = safeInputName.substringAfterLast(".", if (isAudioOnly) "m4a" else "mp4")
        val safeSuffix = suffix?.let { sanitizeFileName(it, "") }
        val finalFileName = if (!safeSuffix.isNullOrEmpty()) "${baseName}${safeSuffix}.${extension}" else safeInputName
        val mimeType = if (isAudioOnly) "audio/mp4" else "video/mp4"

        val customUriString = preferences.customOutputUriFlow.first()
        if (customUriString != null) {
            val customUri = Uri.parse(customUriString)
            val parentDoc = DocumentFile.fromTreeUri(context, customUri)
            if (parentDoc == null || !parentDoc.exists() || !parentDoc.canWrite()) return null
            return try {
                parentDoc.createFile(mimeType, finalFileName)?.uri
            } catch (_: SecurityException) {
                null
            }
        }

        val resolver = context.contentResolver
        val collection = if (isAudioOnly) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
        }

        val relativePath = if (isAudioOnly) {
            Environment.DIRECTORY_MUSIC + "/LosslessCut"
        } else {
            Environment.DIRECTORY_MOVIES + "/LosslessCut"
        }

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, finalFileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        return safeInsert(resolver, collection, contentValues)
    }

    fun finalizeVideo(uri: Uri) {
        finalizeMedia(uri)
    }

    fun finalizeAudio(uri: Uri) {
        finalizeMedia(uri)
    }

    private fun finalizeMedia(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val updatedDetails = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            try {
                resolver.update(uri, updatedDetails, null, null)
            } catch (e: UnsupportedOperationException) {
                Log.d("StorageUtils", "Skipping IS_PENDING update for non-MediaStore URI from ${uri.authority}", e)
            } catch (e: SecurityException) {
                Log.w("StorageUtils", "No permission to finalize URI from ${uri.authority}", e)
            }
        }
    }

    suspend fun createImageOutputUri(fileName: String): Uri? {
        val safeFileName = sanitizeFileName(fileName, "snapshot.png")
        val customUriString = preferences.customOutputUriFlow.first()
        if (customUriString != null) {
            val customUri = Uri.parse(customUriString)
            val parentDoc = DocumentFile.fromTreeUri(context, customUri)
            if (parentDoc == null || !parentDoc.exists() || !parentDoc.canWrite()) return null
            val mimeType = if (safeFileName.endsWith(".jpeg", ignoreCase = true) || safeFileName.endsWith(".jpg", ignoreCase = true)) "image/jpeg" else "image/png"
            return try {
                parentDoc.createFile(mimeType, safeFileName)?.uri
            } catch (_: SecurityException) {
                null
            }
        }

        val resolver = context.contentResolver
        val imageCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val mimeType = if (safeFileName.endsWith(".jpeg", ignoreCase = true) || safeFileName.endsWith(".jpg", ignoreCase = true)) "image/jpeg" else "image/png"

        val newImageDetails = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, safeFileName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/LosslessCut")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        return safeInsert(resolver, imageCollection, newImageDetails)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun deleteOutput(uri: Uri): Boolean = withContext(ioDispatcher) {
        try {
            context.contentResolver.delete(uri, null, null) > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("StorageUtils", "Failed to delete output URI from ${uri.authority}", e)
            false
        }
    }

    fun finalizeImage(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val updatedDetails = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            try {
                resolver.update(uri, updatedDetails, null, null)
            } catch (e: UnsupportedOperationException) {
                Log.d("StorageUtils", "Skipping IS_PENDING update for non-MediaStore URI from ${uri.authority}", e)
            } catch (e: SecurityException) {
                Log.w("StorageUtils", "No permission to finalize URI from ${uri.authority}", e)
            }
        }
    }

    suspend fun deleteOriginalMedia(uri: Uri): MediaDeletionResult = deleteOriginalMedia(listOf(uri))

    suspend fun deleteOriginalMedia(uris: List<Uri>): MediaDeletionResult = withContext(ioDispatcher) {
        val distinctUris = uris.distinct()
        if (distinctUris.isEmpty()) return@withContext MediaDeletionResult.Success(emptyList())
        val (documentUris, mediaStoreUris) = distinctUris.partition { DocumentsContract.isDocumentUri(context, it) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mediaStoreUris.isNotEmpty()) {
            return@withContext createTrashRequestResult(mediaStoreUris, documentUris, distinctUris)
        }

        val orderedUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mediaStoreUris + documentUris
        } else {
            documentUris + mediaStoreUris
        }
        deleteUris(orderedUris)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun createTrashRequestResult(
        mediaStoreUris: List<Uri>,
        documentUris: List<Uri>,
        allUris: List<Uri>
    ): MediaDeletionResult = try {
        val intentSender = MediaStore.createTrashRequest(context.contentResolver, mediaStoreUris, true).intentSender
        MediaDeletionResult.RequiresPermissionPrompt(
            intentSender = intentSender,
            mediaStoreUris = mediaStoreUris,
            deferredDocumentUris = documentUris
        )
    } catch (e: SecurityException) {
        MediaDeletionResult.Failed(e, emptyList(), allUris)
    } catch (e: IllegalArgumentException) {
        MediaDeletionResult.Failed(e, emptyList(), allUris)
    } catch (e: UnsupportedOperationException) {
        MediaDeletionResult.Failed(e, emptyList(), allUris)
    } catch (e: ClassCastException) {
        MediaDeletionResult.Failed(e, emptyList(), allUris)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deleteUris(orderedUris: List<Uri>): MediaDeletionResult {
        val removedUris = mutableListOf<Uri>()

        for ((index, uri) in orderedUris.withIndex()) {
            try {
                val removed = if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } else {
                    context.contentResolver.delete(uri, null, null) > 0
                }
                if (!removed) {
                    return MediaDeletionResult.Failed(
                        IOException("Failed to delete media item from ${uri.authority ?: "storage provider"}"),
                        removedUris.toList(),
                        orderedUris.drop(index)
                    )
                }
                removedUris += uri
            } catch (e: CancellationException) {
                throw e
            } catch (e: RecoverableSecurityException) {
                return MediaDeletionResult.RequiresPermissionPrompt(
                    intentSender = e.userAction.actionIntent.intentSender,
                    mediaStoreUris = listOf(uri),
                    deferredDocumentUris = orderedUris.drop(index + 1)
                )
            } catch (e: Exception) {
                return MediaDeletionResult.Failed(e, removedUris.toList(), orderedUris.drop(index))
            }
        }
        return MediaDeletionResult.Success(removedUris)
    }

    private fun sanitizeFileName(rawName: String, fallback: String): String {
        val cleaned = rawName
            .replace(Regex("[/\\\\\\p{Cntrl}:*?\"<>|]"), "_")
            .replace("..", "_")
            .trim(' ', '.')
        return cleaned.ifEmpty { fallback }
    }

    private fun safeInsert(
        resolver: android.content.ContentResolver,
        collection: Uri,
        values: ContentValues
    ): Uri? = try {
        resolver.insert(collection, values)
    } catch (e: SecurityException) {
        Log.w("StorageUtils", "No permission to insert into ${collection.authority}", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.w("StorageUtils", "Invalid insert arguments for ${collection.authority}", e)
        null
    } catch (e: IllegalStateException) {
        Log.w("StorageUtils", "MediaStore unavailable for ${collection.authority}", e)
        null
    }
}
