package com.tazztone.losslesscut.engine.muxing

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer

/**
 * Main copier loop that reads from MediaExtractor and writes to MuxerWriter.
 */
class ExtractorSampleCopier(
    private val extractor: MediaExtractor,
    private val muxerWriter: MuxerWriter,
    private val timeMapper: SampleTimeMapper
) {

    private class SampleParams(
        val plan: SelectedTrackPlan,
        val buffer: ByteBuffer,
        val size: Int,
        val time: Long,
        val globalOffsetUs: Long
    )

    private class CopyState(
        val lastSampleTimeByMuxerTrack: MutableMap<Int, Long> = mutableMapOf(),
        val trackStartUs: MutableMap<Int, Long> = mutableMapOf(),
        val primaryTrackCache: MutableMap<Int, Boolean> = mutableMapOf(),
        val bufferInfo: MediaCodec.BufferInfo = MediaCodec.BufferInfo(),
        var effectiveStartUs: Long = -1L
    )

    /**
     * Copies samples from [extractor] to [muxerWriter] for the specified time range.
     * @return Track index to last sample time map (relative Us).
     */
    suspend fun copy(
        plan: SelectedTrackPlan,
        startUs: Long,
        endUs: Long,
        buffer: ByteBuffer,
        globalOffsetUs: Long = 0L
    ): Map<Int, Long> {
        val state = CopyState()

        for (extractorTrackIdx in plan.trackMap.keys) {
            extractor.selectTrack(extractorTrackIdx)
        }

        // A previous-sync seek includes the keyframe before an unsnapped cut and
        // silently restores media the timeline discarded. Start at the next
        // sync point and ignore any provider pre-roll that still slips through.
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_NEXT_SYNC)

        var hasMore = true
        while (hasMore) {
            currentCoroutineContext().ensureActive()
            val sampleSize = extractor.readSampleData(buffer, 0)
            val sampleTime = extractor.sampleTime

            if (sampleSize < 0 || sampleTime > endUs) {
                hasMore = false
            } else if (sampleTime < startUs) {
                hasMore = extractor.advance()
            } else {
                val params = SampleParams(
                    plan = plan,
                    buffer = buffer,
                    size = sampleSize,
                    time = sampleTime,
                    globalOffsetUs = globalOffsetUs
                )
                processSample(params, state)
                hasMore = extractor.advance()
            }
        }
        return state.lastSampleTimeByMuxerTrack
    }

    private fun processSample(
        params: SampleParams,
        state: CopyState
    ) {
        val trackIdx = extractor.sampleTrackIndex
        val muxIdx = params.plan.trackMap[trackIdx] ?: return

        if (state.effectiveStartUs == -1L && isPrimaryTrack(trackIdx, state.primaryTrackCache)) {
            state.effectiveStartUs = params.time
        }

        if (state.effectiveStartUs != -1L) {
            val presUs = timeMapper.map(params.time, state.effectiveStartUs, params.globalOffsetUs)
            val startUs = state.trackStartUs.getOrPut(muxIdx) { presUs }
            val finalPresUs = maxOf(startUs, presUs)

            writeSample(muxIdx, params.buffer, params.size, finalPresUs, state.bufferInfo)

            val relativeTime = finalPresUs - params.globalOffsetUs
            val currentMax = state.lastSampleTimeByMuxerTrack[muxIdx] ?: 0L
            state.lastSampleTimeByMuxerTrack[muxIdx] = maxOf(currentMax, relativeTime)
        }
    }

    private fun isPrimaryTrack(trackIdx: Int, cache: MutableMap<Int, Boolean>): Boolean {
        return cache.getOrPut(trackIdx) {
            val format = extractor.getTrackFormat(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            mime.startsWith("video/") || mime.startsWith("audio/")
        }
    }

    private fun writeSample(
        muxerTrack: Int,
        buffer: ByteBuffer,
        sampleSize: Int,
        presentationTimeUs: Long,
        bufferInfo: MediaCodec.BufferInfo
    ) {
        bufferInfo.presentationTimeUs = presentationTimeUs
        bufferInfo.offset = 0
        bufferInfo.size = sampleSize
        
        var flags = 0
        if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        bufferInfo.flags = flags

        muxerWriter.ensureStarted()
        muxerWriter.writeSampleData(muxerTrack, buffer, bufferInfo)
    }
}
