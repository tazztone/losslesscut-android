package com.tazztone.losslesscut.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.tazztone.losslesscut.domain.engine.AudioWaveformExtractor
import com.tazztone.losslesscut.domain.engine.ILosslessEngine
import com.tazztone.losslesscut.domain.model.*
import com.tazztone.losslesscut.domain.repository.IVideoEditingRepository
import com.tazztone.losslesscut.utils.StorageUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import com.tazztone.losslesscut.domain.di.IoDispatcher
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.inject.Inject
import com.tazztone.losslesscut.domain.cache.IAnalysisCache
import javax.inject.Singleton

@Singleton
@Suppress("TooManyFunctions")
class VideoEditingRepositoryImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engine: ILosslessEngine,
    private val storageUtils: StorageUtils,
    private val waveformExtractor: AudioWaveformExtractor,
    private val analysisCache: IAnalysisCache,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : IVideoEditingRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val sessionIndexMutex = Mutex()
    private val sessionsDir: File by lazy {
        File(context.noBackupFilesDir, "editing_sessions").also { it.mkdirs() }
    }

    override suspend fun createClipFromUri(uri: String): Result<MediaClip> = withContext(ioDispatcher) {
        val uriParsed = Uri.parse(uri)
        engine.getMediaMetadata(uri).map { meta ->
            validateMimeCompatibility(meta.videoMime, meta.audioMime)

            MediaClip(
                uri = uri,
                fileName = storageUtils.getFileName(uriParsed),
                durationMs = meta.durationMs,
                width = meta.width,
                height = meta.height,
                videoMime = meta.videoMime,
                audioMime = meta.audioMime,
                sampleRate = meta.sampleRate,
                channelCount = meta.channelCount,
                fps = meta.fps,
                rotation = meta.rotation,
                isAudioOnly = meta.videoMime == null,
                segments = listOf(TrimSegment(startMs = 0, endMs = meta.durationMs)),
                availableTracks = meta.tracks.map { 
                    MediaTrack(
                        id = it.id,
                        mimeType = it.mimeType,
                        isVideo = it.isVideo,
                        isAudio = it.isAudio,
                        language = it.language,
                        title = it.title,
                        channelCount = it.channelCount,
                        sampleRate = it.sampleRate
                    )
                }
            )
        }
    }

    override suspend fun getKeyframes(uri: String): List<Long> = withContext(ioDispatcher) {
        engine.getKeyframes(uri).getOrElse { emptyList() }
    }

    override suspend fun extractWaveform(
        uri: String,
        trackId: Int?,
        onProgress: ((WaveformResult) -> Unit)?
    ): WaveformResult? {
        return waveformExtractor.extract(uri, trackId = trackId, onProgress = onProgress)
    }

    override suspend fun getFrameAt(uri: String, positionMs: Long, format: String, quality: Int) = withContext(ioDispatcher) {
        engine.getFrameAt(uri, positionMs, format, quality)
    }

    override suspend fun createMediaOutputUri(fileName: String, isAudio: Boolean): String? {
        return storageUtils.createMediaOutputUri(fileName, isAudio)?.toString()
    }

    override suspend fun createImageOutputUri(fileName: String): String? {
        return storageUtils.createImageOutputUri(fileName)?.toString()
    }

    override suspend fun deleteOutput(uri: String): Boolean {
        return storageUtils.deleteOutput(Uri.parse(uri))
    }

    override fun finalizeImage(uri: String) {
        storageUtils.finalizeImage(Uri.parse(uri))
    }

    override fun finalizeVideo(uri: String) {
        storageUtils.finalizeVideo(Uri.parse(uri))
    }

    override fun finalizeAudio(uri: String) {
        storageUtils.finalizeAudio(Uri.parse(uri))
    }

    override suspend fun getFileName(uriString: String): String {
        return storageUtils.getFileName(Uri.parse(uriString))
    }

    override suspend fun executeLosslessCut(
        inputUri: String,
        outputUri: String,
        startMs: Long,
        endMs: Long,
        keepAudio: Boolean,
        keepVideo: Boolean,
        rotationOverride: Int?,
        selectedTracks: List<Int>?
    ) = engine.executeLosslessCut(inputUri, outputUri, startMs, endMs, keepAudio, keepVideo, rotationOverride, selectedTracks)

    override suspend fun executeLosslessMerge(
        outputUri: String,
        clips: List<MediaClip>,
        keepAudio: Boolean,
        keepVideo: Boolean,
        rotationOverride: Int?,
        selectedTracks: List<Int>?
    ) = engine.executeLosslessMerge(outputUri, clips, keepAudio, keepVideo, rotationOverride, selectedTracks)

    // --- Session & Cache Management ---

    override suspend fun saveSession(sessionId: String, clips: List<MediaClip>): Result<Unit> = withContext(ioDispatcher) {
        if (clips.isEmpty()) return@withContext Result.success(Unit)
        try {
            sessionIndexMutex.withLock {
                val sessionFile = resolveSessionFile(sessionId)
                    ?: return@withContext Result.failure(IllegalArgumentException("Invalid session ID"))
                val temporaryFile = File(sessionsDir, "${sessionFile.name}.tmp")
                try {
                    temporaryFile.writeText(json.encodeToString(clips))
                    Files.move(temporaryFile.toPath(), sessionFile.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporaryFile.toPath(), sessionFile.toPath(), REPLACE_EXISTING)
                } finally {
                    if (temporaryFile.exists()) temporaryFile.delete()
                }
                val summary = SessionSummary(
                    uri = clips.first().uri,
                    fileName = clips.first().fileName,
                    clipCount = clips.size,
                    updatedAtEpochMs = System.currentTimeMillis(),
                    sessionId = sessionId
                )
                val updated = buildList {
                    add(summary)
                    addAll(readSessionIndex().filterNot { normalizedSessionId(it) == summary.sessionId })
                }.take(MAX_RECENT_SESSIONS)
                if (!writeSessionIndex(updated)) {
                    throw IOException("Failed to update recent session index")
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("VideoEditingRepositoryImpl", "Failed to save session", e)
            Result.failure(e)
        }
    }

    override suspend fun restoreSession(sessionId: String): SessionRestoreResult? = withContext(ioDispatcher) {
        try {
            val sessionFile = resolveSessionFile(sessionId) ?: return@withContext null
            if (!sessionFile.exists()) return@withContext null
            
            val jsonText = sessionFile.readText()
            val restoredClips: List<MediaClip> = try {
                json.decodeFromString(jsonText)
            } catch (e: SerializationException) {
                Log.e("VideoEditingRepositoryImpl", "Corrupt session payload, pruning entry", e)
                deleteSession(sessionId)
                return@withContext null
            } catch (e: IllegalArgumentException) {
                Log.e("VideoEditingRepositoryImpl", "Invalid session payload, pruning entry", e)
                deleteSession(sessionId)
                return@withContext null
            }
            
            kotlinx.coroutines.coroutineScope {
                val restored = restoredClips.map { clip ->
                    async {
                        val isValid = try {
                            val clipUri = Uri.parse(clip.uri)
                            val authority = clipUri.authority
                            val isExternalContentUri = clipUri.scheme == "content" &&
                                !authority.isNullOrBlank() &&
                                authority != context.packageName &&
                                !authority.startsWith("${context.packageName}.")
                            if (!isExternalContentUri) {
                                false
                            } else {
                                context.contentResolver.openFileDescriptor(clipUri, "r")?.use { true } == true
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            false
                        }
                        if (isValid) clip else null
                    }
                }.awaitAll()
                SessionRestoreResult(
                    clips = restored.filterNotNull(),
                    missingUris = restoredClips.zip(restored).mapNotNull { (clip, restoredClip) ->
                        if (restoredClip == null) clip.uri else null
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("VideoEditingRepositoryImpl", "Failed to restore session", e)
            null
        }
    }

    override suspend fun hasSavedSession(sessionId: String): Boolean = withContext(ioDispatcher) {
        resolveSessionFile(sessionId)?.exists() == true
    }

    override suspend fun listSavedSessions(): List<SessionSummary> = withContext(ioDispatcher) {
        sessionIndexMutex.withLock {
            readSessionIndex()
                .filter { resolveSessionFile(normalizedSessionId(it))?.exists() == true }
                .sortedByDescending { it.updatedAtEpochMs }
        }
    }

    override suspend fun deleteSession(sessionId: String): Unit = withContext(ioDispatcher) {
        sessionIndexMutex.withLock {
            resolveSessionFile(sessionId)?.delete()
            if (!writeSessionIndex(readSessionIndex().filterNot { normalizedSessionId(it) == sessionId })) {
                Log.w("VideoEditingRepositoryImpl", "Failed to update recent session index after delete")
            }
        }
    }

    override suspend fun getWaveform(
        clip: MediaClip,
        trackId: Int?,
        onProgress: ((WaveformResult) -> Unit)?
    ): WaveformResult? = withContext(ioDispatcher) {
        val cached = analysisCache.getWaveform(clip, trackId)
        if (cached != null) {
            return@withContext cached
        }

        val extracted = extractWaveform(clip.uri, trackId, onProgress)
        if (extracted != null) {
            analysisCache.saveWaveform(clip, extracted, trackId)
        }
        extracted
    }

    override suspend fun writeSnapshot(bitmap: ByteArray, outputUri: String): Boolean = withContext(ioDispatcher) {
        try {
            val uriParsed = Uri.parse(outputUri)
            context.contentResolver.openOutputStream(uriParsed)?.use { outputStream ->
                outputStream.write(bitmap)
                true
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("VideoEditingRepositoryImpl", "Failed to write snapshot", e)
            false
        }
    }

    private fun getSessionId(uriString: String): String {
        return HashUtils.sha256(uriString)
    }

    private fun readSessionIndex(): List<SessionSummary> {
        val indexFile = File(sessionsDir, SESSION_INDEX_FILE)
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<SessionSummary>>(indexFile.readText())
                .map { summary ->
                    if (summary.sessionId.isEmpty()) {
                        summary.copy(sessionId = getSessionId(summary.uri))
                    } else {
                        summary
                    }
                }
        }.getOrElse {
            Log.w("VideoEditingRepositoryImpl", "Failed to read recent session index", it)
            emptyList()
        }
    }

    private fun writeSessionIndex(sessions: List<SessionSummary>): Boolean {
        val indexFile = File(sessionsDir, SESSION_INDEX_FILE)
        val temporaryFile = File(sessionsDir, "$SESSION_INDEX_FILE.tmp")
        return try {
            temporaryFile.writeText(json.encodeToString(sessions))
            try {
                Files.move(temporaryFile.toPath(), indexFile.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporaryFile.toPath(), indexFile.toPath(), REPLACE_EXISTING)
            }
            true
        } catch (e: Exception) {
            Log.e("VideoEditingRepositoryImpl", "Failed to write recent session index", e)
            false
        } finally {
            if (temporaryFile.exists()) temporaryFile.delete()
        }
    }

    private fun resolveSessionFile(sessionId: String): File? {
        if (!SESSION_ID_REGEX.matches(sessionId)) return null
        val candidate = File(sessionsDir, "session_$sessionId.json")
        val basePath = sessionsDir.canonicalPath + File.separator
        return candidate.takeIf { it.canonicalPath.startsWith(basePath) }
    }

    private fun normalizedSessionId(summary: SessionSummary): String {
        return summary.sessionId.ifEmpty { getSessionId(summary.uri) }
    }

    private fun validateMimeCompatibility(videoMime: String?, audioMime: String?) {
        val allowedAudio = setOf(
            "audio/mp4a-latm",
            "audio/aac",
            "audio/mp4",
            "audio/3gpp",
            "audio/amr-wb"
        )
        val isAudioSupported = audioMime == null || allowedAudio.contains(audioMime.lowercase())
        require(isAudioSupported) {
            if (videoMime == null) {
                "Unsupported audio format: $audioMime. Only AAC/M4A is supported for lossless remuxing."
            } else {
                "Unsupported audio format inside video: $audioMime. Lossless remuxing requires AAC."
            }
        }

        val allowedVideo = setOf(
            "video/avc",
            "video/hevc",
            "video/3gpp",
            "video/mp4v-es",
            "video/mp4"
        )
        val isVideoSupported = videoMime == null || allowedVideo.contains(videoMime.lowercase())
        require(isVideoSupported) {
            "Unsupported video format: $videoMime. Lossless remuxing requires H.264 or H.265."
        }
    }

    private companion object {
        const val SESSION_INDEX_FILE = "sessions_index.json"
        const val MAX_RECENT_SESSIONS = 5
        val SESSION_ID_REGEX = Regex("^[A-Za-z0-9_-]+$")
    }
}
