package com.tazztone.losslesscut.domain.usecase

import com.tazztone.losslesscut.domain.di.IoDispatcher
import com.tazztone.losslesscut.domain.model.*
import com.tazztone.losslesscut.domain.repository.IVideoEditingRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import javax.inject.Inject

public class ExportUseCase @Inject constructor(
    private val repository: IVideoEditingRepository,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {
    public sealed interface ExportMessage {
        public data object MergingSegments : ExportMessage
        public data class SavingSegment(val index: Int, val total: Int) : ExportMessage
        public data object NoClipsToExport : ExportMessage
        public data object InvalidSelectedClip : ExportMessage
        public data object NoTracksToMerge : ExportMessage
        public data object NoTracksToCut : ExportMessage
        public data object CreateOutputFailed : ExportMessage
        public data class CreateSegmentOutputFailed(val index: Int) : ExportMessage
        public data class SegmentFailed(val index: Int, val reason: String) : ExportMessage
        public data class MergeFailed(val reason: String) : ExportMessage
        public data class UnknownError(val reason: String) : ExportMessage
        public data class FailureWithCleanup(
            val base: ExportMessage,
            val cleanupDetails: String
        ) : ExportMessage
    }

    public sealed class Result {
        public data class Success(
            val count: Int,
            val outputUris: List<String> = emptyList(),
            val deleteOriginalAfterExport: Boolean = false,
            val sourceUris: List<String> = emptyList()
        ) : Result()
        public data class Failure(
            val error: String,
            val messageKey: ExportMessage? = null
        ) : Result()
        public data class Progress(
            val percentage: Int,
            val message: String,
            val messageKey: ExportMessage? = null
        ) : Result()
    }

    public data class Params(
        val clips: List<MediaClip>,
        val selectedClipIndex: Int,
        val keepAudio: Boolean,
        val keepVideo: Boolean,
        val rotationOverride: Int?,
        val mergeSegments: Boolean,
        val selectedTracks: List<Int>? = null,
        val deleteOriginalAfterExport: Boolean = false
    )

    public fun execute(params: Params): Flow<Result> = flow {
        try {
            if (params.clips.isEmpty()) {
                emit(Result.Failure("No clips to export", ExportMessage.NoClipsToExport))
                return@flow
            }
            if (params.selectedClipIndex !in params.clips.indices) {
                emit(Result.Failure("Selected clip index is invalid", ExportMessage.InvalidSelectedClip))
                return@flow
            }
            if (params.mergeSegments) {
                mergeSegments(params).collect { emit(it) }
            } else {
                cutSegments(params).collect { emit(it) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "Unknown export error"
            emit(Result.Failure(msg, ExportMessage.UnknownError(msg)))
        }
    }.flowOn(ioDispatcher)

    private fun mergeSegments(params: Params): Flow<Result> = flow {
        val segments = params.clips.flatMap { clip ->
            clip.segments.filter { it.action == SegmentAction.KEEP }
                .map { seg -> clip.copy(segments = listOf(seg)) }
        }

        if (segments.isEmpty()) {
            emit(Result.Failure("No tracks found to merge", ExportMessage.NoTracksToMerge))
            return@flow
        }

        emit(Result.Progress(0, "Merging segments...", ExportMessage.MergingSegments))
        
        val firstClip = params.clips.first()
        val extension = if (!params.keepVideo) "m4a" else "mp4"
        val baseName = firstClip.fileName.substringBeforeLast(".")
        val outputUri = repository.createMediaOutputUri("${baseName}_merged.$extension", !params.keepVideo)

        if (outputUri == null) {
            emit(Result.Failure("Failed to create output file", ExportMessage.CreateOutputFailed))
            return@flow
        }

        try {
            val result = repository.executeLosslessMerge(
                outputUri, segments, params.keepAudio, params.keepVideo,
                params.rotationOverride, params.selectedTracks
            )

            val sourceUris = params.clips.map { it.uri }.distinct()
            result.fold(
                onSuccess = {
                    emit(
                        Result.Success(
                            count = 1,
                            outputUris = listOf(outputUri),
                            deleteOriginalAfterExport = params.deleteOriginalAfterExport,
                            sourceUris = sourceUris
                        )
                    )
                },
                onFailure = {
                    val reason = it.message ?: "Unknown merge error"
                    emit(failureWithCleanup(reason, listOf(outputUri), ExportMessage.MergeFailed(reason)))
                }
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            cleanupOutputs(listOf(outputUri))
            throw e
        } catch (e: Exception) {
            cleanupOutputs(listOf(outputUri))
            throw e
        }
    }

    private fun cutSegments(params: Params): Flow<Result> = flow {
        val selectedClip = params.clips[params.selectedClipIndex]
        val segments = selectedClip.segments.filter { it.action == SegmentAction.KEEP }

        if (segments.isEmpty()) {
            emit(Result.Failure("No tracks found to cut", ExportMessage.NoTracksToCut))
            return@flow
        }

        var successCount = 0
        val outputUris = mutableListOf<String>()
        val createdOutputUris = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var lastMessageKey: ExportMessage? = null

        try {
            for ((index, segment) in segments.withIndex()) {
                currentCoroutineContext().ensureActive()
                val progress = ((index.toFloat() / segments.size) * 100).toInt()
                emit(
                    Result.Progress(
                        progress,
                        "Saving segment ${index + 1} of ${segments.size}",
                        ExportMessage.SavingSegment(index + 1, segments.size)
                    )
                )

                val segmentOutcome = cutSingleSegment(selectedClip, segment, index + 1, params, createdOutputUris)
                if (segmentOutcome.outputUri != null) {
                    outputUris.add(segmentOutcome.outputUri)
                    successCount++
                } else {
                    segmentOutcome.error?.let(errors::add)
                    lastMessageKey = segmentOutcome.messageKey
                }
            }

            if (errors.isEmpty() && successCount > 0) {
                emit(
                    Result.Success(
                        count = successCount,
                        outputUris = outputUris,
                        deleteOriginalAfterExport = params.deleteOriginalAfterExport,
                        sourceUris = listOf(selectedClip.uri)
                    )
                )
            } else if (errors.isNotEmpty()) {
                val key = if (errors.size == 1) lastMessageKey else null
                emit(failureWithCleanup(errors.joinToString("\n"), createdOutputUris, key))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            cleanupOutputs(createdOutputUris)
            throw e
        } catch (e: Exception) {
            cleanupOutputs(createdOutputUris)
            throw e
        }
    }

    private data class SegmentCutOutcome(
        val outputUri: String? = null,
        val error: String? = null,
        val messageKey: ExportMessage? = null
    )

    private suspend fun cutSingleSegment(
        selectedClip: MediaClip,
        segment: TrimSegment,
        oneBasedIndex: Int,
        params: Params,
        createdOutputUris: MutableList<String>
    ): SegmentCutOutcome {
        val extension = if (!params.keepVideo) "m4a" else "mp4"
        val timeSuffix = "_${TimeUtils.formatFilenameDuration(segment.startMs)}" +
            "-${TimeUtils.formatFilenameDuration(segment.endMs)}"
        val baseName = selectedClip.fileName.substringBeforeLast(".")
        val outputUri = repository.createMediaOutputUri("$baseName$timeSuffix.$extension", !params.keepVideo)
            ?: return SegmentCutOutcome(
                error = "Failed to create output file for segment $oneBasedIndex",
                messageKey = ExportMessage.CreateSegmentOutputFailed(oneBasedIndex)
            )
        createdOutputUris.add(outputUri)

        val result = repository.executeLosslessCut(
            selectedClip.uri, outputUri, segment.startMs, segment.endMs,
            params.keepAudio, params.keepVideo,
            params.rotationOverride ?: selectedClip.rotation, params.selectedTracks
        )
        return result.fold(
            onSuccess = { SegmentCutOutcome(outputUri = outputUri) },
            onFailure = {
                val reason = it.message ?: "Unknown error"
                SegmentCutOutcome(
                    error = "Segment $oneBasedIndex failed: ${it.message}",
                    messageKey = ExportMessage.SegmentFailed(oneBasedIndex, reason)
                )
            }
        )
    }

    private suspend fun failureWithCleanup(
        message: String,
        outputUris: List<String>,
        messageKey: ExportMessage? = null
    ): Result.Failure {
        val cleanupFailures = cleanupOutputs(outputUris)
        return if (cleanupFailures.isEmpty()) {
            Result.Failure(message, messageKey)
        } else {
            val details = cleanupFailures.joinToString()
            Result.Failure(
                error = "$message\nFailed to clean up output: $details",
                messageKey = messageKey?.let { ExportMessage.FailureWithCleanup(it, details) }
            )
        }
    }

    private suspend fun cleanupOutputs(outputUris: List<String>): List<String> = withContext(NonCancellable) {
        outputUris.distinct().filterNot { repository.deleteOutput(it) }
    }
}
