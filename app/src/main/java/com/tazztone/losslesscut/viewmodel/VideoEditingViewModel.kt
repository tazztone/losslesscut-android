package com.tazztone.losslesscut.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tazztone.losslesscut.R
import com.tazztone.losslesscut.data.AppPreferences
import com.tazztone.losslesscut.domain.model.MediaClip
import com.tazztone.losslesscut.domain.model.MediaTrack
import com.tazztone.losslesscut.domain.model.SegmentAction
import com.tazztone.losslesscut.domain.model.TrimSegment
import com.tazztone.losslesscut.domain.model.UiText
import com.tazztone.losslesscut.domain.repository.IVideoEditingRepository
import com.tazztone.losslesscut.domain.di.IoDispatcher
import com.tazztone.losslesscut.domain.usecase.ClipManagementUseCase
import com.tazztone.losslesscut.domain.usecase.ExportUseCase
import com.tazztone.losslesscut.domain.usecase.ExtractSnapshotUseCase
import com.tazztone.losslesscut.domain.model.FrameAnalysis
import com.tazztone.losslesscut.domain.model.VisualDetectionConfig
import com.tazztone.losslesscut.domain.model.VisualStrategy
import com.tazztone.losslesscut.domain.usecase.VisualSegmentFilter
import com.tazztone.losslesscut.domain.usecase.SessionUseCase
import com.tazztone.losslesscut.domain.usecase.SilenceDetectionUseCase
import com.tazztone.losslesscut.domain.usecase.SegmentDetectorUseCase
import com.tazztone.losslesscut.domain.usecase.VisualDetectionListener
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
@Suppress("LargeClass")
class VideoEditingViewModel @Inject constructor(
    private val repository: IVideoEditingRepository,
    private val preferences: AppPreferences,
    private val useCases: VideoEditingUseCases,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : ViewModel() {

    private val _uiState = MutableStateFlow<VideoEditingUiState>(VideoEditingUiState.Initial)
    val uiState: StateFlow<VideoEditingUiState> = _uiState.asStateFlow()


    private val _uiEvents = Channel<VideoEditingEvent>(Channel.BUFFERED)
    val uiEvents: Flow<VideoEditingEvent> = _uiEvents.receiveAsFlow()

    private val _isDirty = MutableStateFlow(false)
    val isDirty: StateFlow<Boolean> = _isDirty.asStateFlow()

    fun clearDirty() {
        editingSession.clearDirty()
        _isDirty.value = false
    }

    private val _waveformData = MutableStateFlow<FloatArray?>(null)
    val waveformData: StateFlow<FloatArray?> = _waveformData.asStateFlow()

    private val _detectionPreviewRanges = MutableStateFlow<List<LongRange>>(emptyList())
    val detectionPreviewRanges: StateFlow<List<LongRange>> = _detectionPreviewRanges.asStateFlow()

    private val _visualDetectionProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val visualDetectionProgress: StateFlow<Pair<Int, Int>?> = _visualDetectionProgress.asStateFlow()
    val defaultVisualFrameStepFlow: Flow<Int> = preferences.defaultVisualFrameStepFlow

    private val _rawSilencePreviewRanges = MutableStateFlow<SilenceDetectionUseCase.DetectionResult?>(null)
    val rawSilencePreviewRanges: StateFlow<SilenceDetectionUseCase.DetectionResult?> =
        _rawSilencePreviewRanges.asStateFlow()

    private var hintsDismissed = false

    fun onUserInteraction() {
        if (hintsDismissed) return
        hintsDismissed = true
        viewModelScope.launch {
            _uiEvents.send(VideoEditingEvent.DismissHints)
        }
    }

    private val _sessionExists = MutableStateFlow(false)
    val sessionExists: StateFlow<Boolean> = _sessionExists.asStateFlow()

    private var currentPlaybackSpeed = 1.0f
    private var isPitchCorrectionEnabled = false

    private var editingSession: com.tazztone.losslesscut.domain.session.EditingSession =
        com.tazztone.losslesscut.domain.session.EditingSession()
    private var editingSessionId: String = ""
    private var sessionSaveJob: Job? = null
    @Volatile
    private var exportJob: Job? = null
    private var pendingOriginalDeletion: PendingOriginalDeletion? = null

    private val currentClips get() = editingSession.currentSnapshot.clips
    private val selectedClipIndex get() = editingSession.currentSnapshot.selectedClipIndex
    private val selectedSegmentId get() = editingSession.currentSnapshot.selectedSegmentId
    private var currentKeyframes: List<Long> = emptyList()
    
    private val exportController = ExportController(
        useCases.exportUseCase, useCases.snapshotUseCase, preferences
    )
    private val waveformController = WaveformController(
        repository, useCases.silenceDetectionUseCase, ioDispatcher
    )
    val waveformMaxAmplitude: StateFlow<Float> = waveformController.maxAmplitude
    private val stateMutex = Mutex()
    private val isExporting = AtomicBoolean(false)
    private val sessionGeneration = AtomicLong(0L)
    private val visualRequestGeneration = AtomicLong(0L)
    @Volatile
    private var visualRequestClipId: UUID? = null
    
    private val keyframeCache = object : LinkedHashMap<String, List<Long>>(
        KEYFRAME_CACHE_INITIAL_CAPACITY,
        KEYFRAME_CACHE_LOAD_FACTOR,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Long>>?): Boolean {
            return size > MAX_KEYFRAME_CACHE_ENTRIES
        }
    }
    init {
        // Collect reactive state from controllers
        viewModelScope.launch {
            exportController.isSnapshotInProgress
                .collect {
                    updateStateInternal()
                }
        }
        viewModelScope.launch {
            waveformController.waveformData
                .collect { data ->
                    _waveformData.value = data
                    updateStateInternal()
                }
        }
        viewModelScope.launch {
            waveformController.silencePreviewRanges
                .collect { ranges ->
                    _detectionPreviewRanges.value = ranges
                    updateStateInternal()
                }
        }
        viewModelScope.launch {
            waveformController.rawSilencePreviewRanges
                .collect { rawResult ->
                    _rawSilencePreviewRanges.value = rawResult
                }
        }
        viewModelScope.launch {
            waveformController.activeTrackId
                .collect {
                    updateStateInternal()
                }
        }
    }

    // MIN_SEGMENT_DURATION_MS moved to ClipController

    fun setPlaybackParameters(speed: Float, pitchCorrection: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                currentPlaybackSpeed = speed
                isPitchCorrectionEnabled = pitchCorrection
                updateStateInternal()
            }
        }
    }

    fun initialize(uris: List<Uri>, sessionId: String = UUID.randomUUID().toString()) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                try {
                    sessionGeneration.incrementAndGet()
                    cancelPendingSessionSaveLocked()
                    pendingOriginalDeletion = null
                    editingSessionId = sessionId
                    val undoLimit = preferences.undoLimitFlow.first()
                    editingSession = com.tazztone.losslesscut.domain.session.EditingSession(undoLimit)
                    resetInternal()
                    preferences.applyAnalysisCachePolicy()
                    _uiState.value = VideoEditingUiState.Loading(isExport = false)
                    val result = useCases.clipManagementUseCase.createClips(uris.map { it.toString() })
                    val pendingKeyframes = result.fold(
                        onSuccess = { clips ->
                            editingSession.setClips(clips, 0)
                            prepareClipDataLocked(selectedClipIndex)
                        },
                        onFailure = { e ->
                            _uiState.value = VideoEditingUiState.Error(
                                UiText.StringResource(
                                    R.string.error_load_video,
                                    e.message ?: UiText.StringResource(R.string.error_unknown)
                                )
                            )
                            null
                        }
                    )
                    pendingKeyframes
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    _uiState.value = VideoEditingUiState.Error(
                        UiText.StringResource(
                            R.string.error_load_video,
                            e.message ?: UiText.StringResource(R.string.error_unknown)
                        )
                    )
                    null
                }
            }?.let { (clip, generation) -> loadKeyframesIfNeeded(clip, generation) }
        }
    }

    private fun prepareClipDataLocked(index: Int): Pair<MediaClip, Long>? {
        val clip = currentClips.getOrNull(index) ?: return null
        val cachedKeyframes = keyframeCache[clip.uri]
        currentKeyframes = cachedKeyframes ?: emptyList()

        extractWaveformInternal(clip)
        updateStateInternal()

        return if (cachedKeyframes == null) clip to sessionGeneration.get() else null
    }

    private suspend fun loadKeyframesIfNeeded(clip: MediaClip, generation: Long) {
        val fetched = repository.getKeyframes(clip.uri)
        stateMutex.withLock {
            if (sessionGeneration.get() != generation) return@withLock
            keyframeCache[clip.uri] = fetched
            if (currentClips.getOrNull(selectedClipIndex)?.id == clip.id) {
                currentKeyframes = fetched
                updateStateInternal()
            }
        }
    }

    private fun extractWaveformInternal(clip: MediaClip) {
        viewModelScope.launch(ioDispatcher) {
            val autoExtract = preferences.autoExtractWaveformsFlow.firstOrNull() ?: true
            if (autoExtract) {
                waveformController.extractWaveform(viewModelScope, clip)
            }
        }
    }

    fun selectClip(index: Int) {
        viewModelScope.launch(ioDispatcher) {
            val pendingKeyframes = stateMutex.withLock {
                if (isExporting.get()) return@withLock null
                if (index == selectedClipIndex || index !in currentClips.indices) return@withLock null
                invalidateVisualDetection()
                editingSession.selectClip(index)
                prepareClipDataLocked(selectedClipIndex)
            }
            pendingKeyframes?.let { (clip, generation) -> loadKeyframesIfNeeded(clip, generation) }
        }
    }

    fun addClips(uris: List<Uri>) {
        val generation = sessionGeneration.get()
        viewModelScope.launch(ioDispatcher) {
            val result = useCases.clipManagementUseCase.createClips(uris.map { it.toString() })
            result.fold(
                onSuccess = { newClips ->
                    stateMutex.withLock {
                        if (sessionGeneration.get() != generation || isExporting.get()) return@withLock
                        val updated = currentClips + newClips
                        editingSession.updateClipsList(updated, selectedClipIndex)
                        markDirty()
                        updateStateInternal()
                    }
                },
                onFailure = { e ->
                    _uiEvents.send(
                        VideoEditingEvent.ShowToast(
                            UiText.StringResource(
                                R.string.error_load_video,
                                e.message ?: UiText.StringResource(R.string.error_unknown)
                            )
                        )
                    )
                }
            )
        }
    }

    fun removeClip(index: Int) {
        viewModelScope.launch(ioDispatcher) {
            val pendingKeyframes = stateMutex.withLock {
                if (isExporting.get()) return@withLock null
                if (currentClips.size <= 1) {
                    _uiEvents.send(
                        VideoEditingEvent.ShowToast(
                            UiText.StringResource(R.string.error_cannot_delete_last)
                        )
                    )
                    return@withLock null
                }
                if (index !in currentClips.indices) return@withLock null
                invalidateVisualDetection()
                val newList = currentClips.toMutableList()
                newList.removeAt(index)
                val newIndex = when {
                    index < selectedClipIndex -> selectedClipIndex - 1
                    selectedClipIndex >= newList.size -> newList.size - 1
                    else -> selectedClipIndex
                }
                editingSession.updateClipsList(newList, newIndex)
                markDirty()
                prepareClipDataLocked(selectedClipIndex)
            }
            pendingKeyframes?.let { (clip, generation) -> loadKeyframesIfNeeded(clip, generation) }
        }
    }

    fun setPendingOriginalDeletion(mediaStoreUris: List<Uri>, deferredDocumentUris: List<Uri>) {
        pendingOriginalDeletion = PendingOriginalDeletion(
            mediaStoreUris = mediaStoreUris,
            deferredDocumentUris = deferredDocumentUris
        )
    }

    fun consumePendingOriginalDeletion(): PendingOriginalDeletion? {
        val pending = pendingOriginalDeletion
        pendingOriginalDeletion = null
        return pending
    }

    fun onOriginalClipsDeleted(deletedUris: List<Uri>) {
        if (deletedUris.isEmpty()) return
        val deletedUriStrings = deletedUris.map { it.toString() }.toSet()
        viewModelScope.launch(ioDispatcher) {
            var pendingKeyframes: Pair<MediaClip, Long>? = null
            val sessionToDelete = stateMutex.withLock {
                val remainingClips = currentClips.filterNot { it.uri in deletedUriStrings }
                if (remainingClips.isEmpty()) {
                    sessionGeneration.incrementAndGet()
                    cancelPendingSessionSaveLocked()
                    pendingOriginalDeletion = null
                    val oldSessionId = editingSessionId
                    editingSessionId = ""
                    resetInternal()
                    editingSession = com.tazztone.losslesscut.domain.session.EditingSession()
                    oldSessionId
                } else {
                    invalidateVisualDetection()
                    val newIndex = if (selectedClipIndex >= remainingClips.size) remainingClips.size - 1 else selectedClipIndex
                    editingSession.updateClipsList(remainingClips, newIndex)
                    markDirty()
                    pendingKeyframes = prepareClipDataLocked(newIndex)
                    null
                }
            }
            pendingKeyframes?.let { (clip, generation) -> loadKeyframesIfNeeded(clip, generation) }
            if (sessionToDelete != null) {
                if (sessionToDelete.isNotEmpty()) {
                    useCases.sessionUseCase.deleteSession(sessionToDelete)
                }
                _uiEvents.send(VideoEditingEvent.CloseEditor)
            }
        }
    }


    fun reorderClips(from: Int, to: Int) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                val success = editingSession.reorderClips(from, to)
                if (success) {
                    markDirty()
                    updateStateInternal()
                }
            }
        }
    }

    fun selectSegment(id: UUID?) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                editingSession.selectSegment(id)
                updateStateInternal()
            }
        }
    }

    fun splitSegmentAt(positionMs: Long) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                val success = editingSession.splitSegmentAt(positionMs)
                if (!success) {
                    _uiEvents.send(VideoEditingEvent.ShowToast(UiText.StringResource(R.string.error_segment_too_small_split))) 
                    return@withLock
                }
                markDirty()
                updateStateInternal()
            }
        }
    }

    fun markSegmentDiscarded(id: UUID) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                val success = editingSession.toggleSegmentDiscard(id)
                if (!success) {
                    _uiEvents.send(
                        VideoEditingEvent.ShowToast(
                            UiText.StringResource(R.string.error_cannot_discard_last)
                        )
                    )
                    return@withLock
                }
                markDirty()
                updateStateInternal()
            }
        }
    }

    fun setInPoint(positionMs: Long) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                val clip = editingSession.currentSnapshot.selectedClip ?: return@withLock
                // The export engine is lossless in every mode, so never allow a
                // boundary before the requested content to reintroduce pre-roll.
                val effectivePos = snapLosslessStart(positionMs).coerceIn(0L, clip.durationMs)

                val containingSeg = clip.segments.find { effectivePos >= it.startMs && effectivePos < it.endMs }
                if (containingSeg != null) {
                    editingSession.selectSegment(containingSeg.id)
                    editingSession.updateSegmentBounds(containingSeg.id, effectivePos, containingSeg.endMs)
                    editingSession.finishSegmentBoundsEdit()
                    markDirty()
                    updateStateInternal()
                    _uiEvents.send(VideoEditingEvent.SeekToPosition(effectivePos))
                } else {
                    val nextSeg = clip.segments.find { it.startMs > effectivePos }
                    if (nextSeg != null) {
                        editingSession.selectSegment(nextSeg.id)
                        editingSession.updateSegmentBounds(nextSeg.id, effectivePos, nextSeg.endMs)
                        editingSession.finishSegmentBoundsEdit()
                        markDirty()
                        updateStateInternal()
                        _uiEvents.send(VideoEditingEvent.SeekToPosition(effectivePos))
                    } else {
                        val minDurationMs = com.tazztone.losslesscut.domain.session.EditingSession.MIN_SEGMENT_DURATION_MS
                        if (clip.durationMs < minDurationMs || effectivePos > clip.durationMs - minDurationMs) {
                            _uiEvents.send(
                                VideoEditingEvent.ShowToast(
                                    UiText.StringResource(R.string.error_segment_too_small_split)
                                )
                            )
                            return@withLock
                        }

                        val futureKeyframes = currentKeyframes.filter { it > effectivePos }
                        val targetEndMs = when {
                            futureKeyframes.size >= NEW_SEGMENT_KEYFRAME_COUNT -> futureKeyframes[NEW_SEGMENT_KEYFRAME_INDEX]
                            futureKeyframes.isNotEmpty() -> futureKeyframes.last()
                            else -> effectivePos + DEFAULT_NEW_SEGMENT_DURATION_MS
                        }
                        val endMs = targetEndMs.coerceIn(
                            effectivePos + minDurationMs,
                            clip.durationMs
                        )
                        val newSegId = editingSession.addSegment(effectivePos, endMs)
                        if (newSegId != null) {
                            markDirty()
                            updateStateInternal()
                            _uiEvents.send(VideoEditingEvent.SeekToPosition(effectivePos))
                        } else {
                            _uiEvents.send(
                                VideoEditingEvent.ShowToast(
                                    UiText.StringResource(R.string.error_segment_too_small_split)
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    fun setOutPoint(positionMs: Long) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                val clip = editingSession.currentSnapshot.selectedClip ?: return@withLock
                val effectivePos = snapLosslessEnd(positionMs)

                val containingSeg = clip.segments.find { effectivePos > it.startMs && effectivePos <= it.endMs }
                if (containingSeg != null) {
                    editingSession.selectSegment(containingSeg.id)
                    editingSession.updateSegmentBounds(containingSeg.id, containingSeg.startMs, effectivePos)
                    editingSession.finishSegmentBoundsEdit()
                    markDirty()
                    updateStateInternal()
                    _uiEvents.send(VideoEditingEvent.SeekToPosition(effectivePos))
                } else {
                    val prevSeg = clip.segments.filter { it.endMs < effectivePos }.maxByOrNull { it.endMs }
                    if (prevSeg != null) {
                        editingSession.selectSegment(prevSeg.id)
                        editingSession.updateSegmentBounds(prevSeg.id, prevSeg.startMs, effectivePos)
                        editingSession.finishSegmentBoundsEdit()
                        markDirty()
                        updateStateInternal()
                        _uiEvents.send(VideoEditingEvent.SeekToPosition(effectivePos))
                    } else {
                        val pastKeyframes = currentKeyframes.filter { it < effectivePos }
                        val targetStartMs = when {
                            pastKeyframes.size >= NEW_SEGMENT_KEYFRAME_COUNT ->
                                pastKeyframes[pastKeyframes.size - NEW_SEGMENT_KEYFRAME_COUNT]
                            pastKeyframes.isNotEmpty() -> pastKeyframes.first()
                            else -> effectivePos - DEFAULT_NEW_SEGMENT_DURATION_MS
                        }
                        val minDur = com.tazztone.losslesscut.domain.session.EditingSession.MIN_SEGMENT_DURATION_MS
                        val startMs = targetStartMs.coerceIn(
                            0L,
                            (effectivePos - minDur).coerceAtLeast(0L)
                        )
                        val newSegId = editingSession.addSegment(startMs, effectivePos)
                        if (newSegId != null) {
                            markDirty()
                            updateStateInternal()
                            _uiEvents.send(VideoEditingEvent.SeekToPosition(effectivePos))
                        } else {
                            _uiEvents.send(
                                VideoEditingEvent.ShowToast(
                                    UiText.StringResource(R.string.error_segment_too_small_split)
                                )
                            )
                        }
                    }
                }
            }
        }
    }



    fun updateSegmentBounds(
        id: UUID,
        start: Long,
        end: Long,
        coalesceHistory: Boolean = false
    ) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                editingSession.updateSegmentBounds(id, start, end, coalesceHistory = coalesceHistory)
                updateStateInternal()
            }
        }
    }

    fun commitSegmentBounds() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                editingSession.finishSegmentBoundsEdit()
                if (editingSession.currentSnapshot.isDirty) {
                    markDirty()
                }
                updateStateInternal()
            }
        }
    }

    fun undo() {
        viewModelScope.launch(ioDispatcher) {
            val pendingKeyframes = stateMutex.withLock {
                if (isExporting.get()) return@withLock null
                val previousClipId = currentClips.getOrNull(selectedClipIndex)?.id
                if (editingSession.undo()) {
                    syncDirtyAfterHistoryChange()
                    val newClipId = currentClips.getOrNull(selectedClipIndex)?.id
                    if (newClipId != previousClipId) {
                        prepareClipDataLocked(selectedClipIndex)
                    } else {
                        updateStateInternal()
                        null
                    }
                } else {
                    null
                }
            }
            pendingKeyframes?.let { (clip, generation) -> loadKeyframesIfNeeded(clip, generation) }
        }
    }

    fun redo() {
        viewModelScope.launch(ioDispatcher) {
            val pendingKeyframes = stateMutex.withLock {
                if (isExporting.get()) return@withLock null
                val previousClipId = currentClips.getOrNull(selectedClipIndex)?.id
                if (editingSession.redo()) {
                    syncDirtyAfterHistoryChange()
                    val newClipId = currentClips.getOrNull(selectedClipIndex)?.id
                    if (newClipId != previousClipId) {
                        prepareClipDataLocked(selectedClipIndex)
                    } else {
                        updateStateInternal()
                        null
                    }
                } else {
                    null
                }
            }
            pendingKeyframes?.let { (clip, generation) -> loadKeyframesIfNeeded(clip, generation) }
        }
    }

    private fun syncDirtyAfterHistoryChange() {
        if (editingSession.currentSnapshot.isDirty) {
            markDirty()
        } else {
            cancelPendingSessionSaveLocked()
            _isDirty.value = false
        }
    }

    fun resetClipSegments() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                invalidateVisualDetection()
                if (editingSession.resetClipSegments()) {
                    markDirty()
                    updateStateInternal()
                }
            }
        }
    }

    fun reset() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                resetInternal()
            }
        }
    }

    private fun invalidateVisualDetection() {
        visualRequestGeneration.incrementAndGet()
        visualRequestClipId = null
        useCases.segmentDetector.cancelVisual()
        _detectionPreviewRanges.value = emptyList()
        _visualDetectionProgress.value = null
    }

    private fun isCurrentVisualRequest(requestId: Long, clipId: UUID): Boolean {
        return visualRequestGeneration.get() == requestId && visualRequestClipId == clipId &&
            currentClips.getOrNull(selectedClipIndex)?.id == clipId
    }

    private fun resetInternal() {
        invalidateVisualDetection()
        _uiState.value = VideoEditingUiState.Initial
        editingSession.setClips(emptyList(), 0)
        _isDirty.value = false
        _waveformData.value = null
        _rawSilencePreviewRanges.value = null
        _sessionExists.value = false
        currentPlaybackSpeed = 1.0f
        isPitchCorrectionEnabled = false
        currentKeyframes = emptyList()
        keyframeCache.clear()
        waveformController.clearInternal()
        useCases.segmentDetector.clearCache()
    }

    private fun updateStateInternal() {
        val snapshot = editingSession.currentSnapshot
        _uiState.value = VideoEditingStateMapper.mapToState(
            MapStateInput(
                currentClips = snapshot.clips,
                selectedClipIndex = snapshot.selectedClipIndex,
                currentKeyframes = currentKeyframes,
                selectedSegmentId = snapshot.selectedSegmentId,
                canUndo = snapshot.canUndo,
                canRedo = snapshot.canRedo,
                isSnapshotInProgress = exportController.isSnapshotInProgress.value,
                detectionPreviewRanges = _detectionPreviewRanges.value,
                selectedAudioTrackIndex = selectedAudioTrackOrdinal(snapshot.clips.getOrNull(snapshot.selectedClipIndex)),
                playbackSpeed = currentPlaybackSpeed,
                isPitchCorrectionEnabled = isPitchCorrectionEnabled,
                currentState = _uiState.value,
                isExporting = isExporting.get()
            )
        )
    }

    fun setSelectedAudioTrack(index: Int) {
        viewModelScope.launch(ioDispatcher) {
            val (clip, audioTrack) = stateMutex.withLock {
                val current = currentClips.getOrNull(selectedClipIndex) ?: return@withLock null
                val track = current.availableTracks.filter { it.isAudio }.getOrNull(index) ?: return@withLock null
                current to track
            } ?: return@launch
            waveformController.extractWaveform(viewModelScope, clip, audioTrack.id)
        }
    }

    private fun selectedAudioTrackOrdinal(clip: MediaClip?): Int {
        val activeTrackId = waveformController.activeTrackId.value ?: return 0
        return clip?.availableTracks
            ?.filter { it.isAudio }
            ?.indexOfFirst { it.id == activeTrackId }
            ?.takeIf { it >= 0 }
            ?: 0
    }

    fun seekTo(positionMs: Long) {
        viewModelScope.launch {
            _uiEvents.send(VideoEditingEvent.SeekToPosition(positionMs))
        }
    }

    fun previewSilenceSegments(
        threshold: Float,
        minSilenceMs: Long,
        paddingStartMs: Long,
        paddingEndMs: Long,
        minSegmentMs: Long
    ) {
        if (_waveformData.value == null) {
            viewModelScope.launch {
                _uiEvents.send(VideoEditingEvent.ShowToast(UiText.StringResource(R.string.error_waveform_not_ready)))
            }
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val clip = stateMutex.withLock { currentClips.getOrNull(selectedClipIndex) } ?: return@launch
            val params = WaveformController.SilenceDetectionParams(
                threshold, minSilenceMs, paddingStartMs, paddingEndMs, minSegmentMs, clip
            )
            waveformController.previewSilenceSegments(viewModelScope, params) {
                viewModelScope.launch {
                    stateMutex.withLock { updateStateInternal() }
                }
            }
        }
    }

    fun previewVisualSegments(config: VisualDetectionConfig) {
        detectVisualSegments(config, reportProgress = true, allowDecode = true)
    }

    fun filterVisualSegments(config: VisualDetectionConfig) {
        detectVisualSegments(config, reportProgress = false, allowDecode = false)
    }

    private fun detectVisualSegments(
        config: VisualDetectionConfig,
        reportProgress: Boolean,
        allowDecode: Boolean
    ) {
        val requestId = visualRequestGeneration.incrementAndGet()
        viewModelScope.launch(ioDispatcher) {
            val clip = stateMutex.withLock {
                if (visualRequestGeneration.get() != requestId) return@withLock null
                val selected = currentClips.getOrNull(selectedClipIndex) ?: return@withLock null
                visualRequestClipId = selected.id
                selected
            } ?: return@launch
            if (reportProgress) {
                _detectionPreviewRanges.value = emptyList()
                _visualDetectionProgress.value = null
            }

            useCases.segmentDetector.detectVisual(
                scope = viewModelScope,
                uri = clip.uri,
                config = config,
                listener = object : VisualDetectionListener {
                    override fun onProgress(progress: Pair<Int, Int>?) {
                        if (reportProgress) publishVisualProgress(requestId, clip.id, progress)
                    }

                    override fun onComplete(ranges: List<LongRange>) {
                        publishVisualRanges(requestId, clip.id, ranges)
                    }

                    override fun onError(error: Throwable) {
                        Log.e("VideoEditingViewModel", "Unexpected error in visual analysis: ${error.message}", error)
                        publishVisualError(requestId, clip.id)
                    }
                },
                clip = clip,
                allowDecode = allowDecode
            )
        }
    }

    private fun publishVisualProgress(requestId: Long, clipId: UUID, progress: Pair<Int, Int>?) {
        viewModelScope.launch {
            stateMutex.withLock {
                if (!isCurrentVisualRequest(requestId, clipId)) return@withLock
                _visualDetectionProgress.value = progress
                updateStateInternal()
            }
        }
    }

    private fun publishVisualRanges(requestId: Long, clipId: UUID, ranges: List<LongRange>) {
        viewModelScope.launch {
            stateMutex.withLock {
                if (!isCurrentVisualRequest(requestId, clipId)) return@withLock
                _detectionPreviewRanges.value = ranges
                _rawSilencePreviewRanges.value = null
                _visualDetectionProgress.value = null
                updateStateInternal()
            }
        }
    }

    private fun publishVisualError(requestId: Long, clipId: UUID) {
        viewModelScope.launch {
            val shouldNotify = stateMutex.withLock {
                if (!isCurrentVisualRequest(requestId, clipId)) return@withLock false
                _detectionPreviewRanges.value = emptyList()
                _visualDetectionProgress.value = null
                updateStateInternal()
                true
            }
            if (shouldNotify) {
                _uiEvents.send(
                    VideoEditingEvent.ShowToast(
                        UiText.StringResource(R.string.error_visual_detection_failed)
                    )
                )
            }
        }
    }

    fun cancelVisualDetection() {
        invalidateVisualDetection()
        viewModelScope.launch { updateStateInternal() }
    }

    fun hasCachedAnalysis(): Boolean {
        return useCases.segmentDetector.hasCachedAnalysis()
    }



    fun clearSilencePreview() {
        waveformController.clearSilencePreview(viewModelScope) {
            viewModelScope.launch {
                stateMutex.withLock { updateStateInternal() }
            }
        }
    }

    fun applyDetection(
        mode: SilenceDetectionUseCase.DetectionMode = SilenceDetectionUseCase.DetectionMode.DISCARD_RANGES,
        minKeepSegmentDurationMs: Long = 10L
    ) {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (isExporting.get()) return@withLock
                val ranges = _detectionPreviewRanges.value.toList()
                val clip = currentClips.getOrNull(selectedClipIndex)
                if (ranges.isEmpty() || clip == null) return@withLock

                val updatedClip = useCases.silenceDetectionUseCase.applyDetectionRanges(
                    clip, snapDetectionRanges(ranges), minKeepSegmentDurationMs, mode
                )

                editingSession.applySegments(updatedClip.segments)

                visualRequestGeneration.incrementAndGet()
                visualRequestClipId = null
                _detectionPreviewRanges.value = emptyList()
                _rawSilencePreviewRanges.value = null
                markDirty()
                updateStateInternal()
            }
        }
    }

    private fun snapLosslessStart(positionMs: Long): Long {
        return currentKeyframes.firstOrNull { it >= positionMs } ?: positionMs
    }

    private fun snapLosslessEnd(positionMs: Long): Long {
        return currentKeyframes.lastOrNull { it <= positionMs } ?: positionMs
    }

    private fun snapDetectionRanges(ranges: List<LongRange>): List<LongRange> {
        if (currentKeyframes.isEmpty()) return ranges
        return ranges.mapNotNull { range ->
            val start = snapLosslessStart(range.first)
            val end = snapLosslessEnd(range.last)
            start.takeIf { it < end }?.rangeTo(end)
        }
    }

    fun exportSegments(settings: ExportSettings) {
        if (!isExporting.compareAndSet(false, true)) return

        exportJob = viewModelScope.launch(ioDispatcher) {
            try {
                val (clips, clipIndex) = stateMutex.withLock {
                    _uiState.value = VideoEditingUiState.Loading(isExport = true)
                    currentClips to selectedClipIndex
                }

                exportController.exportSegments(clips, clipIndex, settings).collect { result ->
                    handleExportResult(result, settings)
                }
            } catch (e: CancellationException) {
                if (viewModelScope.isActive) {
                    withContext(NonCancellable) {
                        _uiEvents.send(
                            VideoEditingEvent.ShowToast(UiText.StringResource(R.string.export_cancelled))
                        )
                    }
                }
                throw e
            } finally {
                isExporting.set(false)
                exportJob = null
                if (viewModelScope.isActive) {
                    withContext(NonCancellable) {
                        stateMutex.withLock { updateStateInternal() }
                    }
                }
            }
        }
    }

    fun cancelExport() {
        if (isExporting.get()) {
            exportJob?.cancel()
        }
    }

    private suspend fun handleExportResult(result: ExportUseCase.Result, settings: ExportSettings) {
        when (result) {
            is ExportUseCase.Result.Progress -> {
                _uiState.value = VideoEditingUiState.Loading(
                    progress = result.percentage,
                    message = result.messageKey.toUiText(result.message),
                    isExport = true
                )
            }
            is ExportUseCase.Result.Success -> {
                _uiEvents.send(
                    VideoEditingEvent.ShowToast(UiText.StringResource(R.string.export_success, result.count))
                )
                _uiEvents.send(
                    VideoEditingEvent.ExportComplete(
                        success = true,
                        count = result.count,
                        outputUris = result.outputUris,
                        isAudioOnly = !settings.keepVideo,
                        deleteOriginalAfterExport = result.deleteOriginalAfterExport,
                        sourceUris = result.sourceUris
                    )
                )
                val sessionToDelete = stateMutex.withLock {
                    cancelPendingSessionSaveLocked()
                    editingSession.clearDirty()
                    _isDirty.value = false
                    editingSessionId
                }
                if (sessionToDelete.isNotEmpty()) {
                    useCases.sessionUseCase.deleteSession(sessionToDelete)
                }
                stateMutex.withLock { updateStateInternal() }
            }
            is ExportUseCase.Result.Failure -> {
                _uiEvents.send(VideoEditingEvent.ShowToast(result.messageKey.toUiText(result.error)))
                _uiEvents.send(VideoEditingEvent.ExportComplete(false))
                stateMutex.withLock { updateStateInternal() }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        waveformController.cancelJobs()
    }

    fun extractSnapshot(positionMs: Long) {
        viewModelScope.launch(ioDispatcher) {
            val clip = stateMutex.withLock { 
                currentClips.getOrNull(selectedClipIndex) 
            }
            if (clip == null) {
                stateMutex.withLock { updateStateInternal() }
                return@launch
            }
            
            // Note: exportController.isSnapshotInProgress is observed to update UI state
            val result = exportController.extractSnapshot(clip, positionMs)
            
            when (result) {
                is ExtractSnapshotUseCase.Result.Success -> {
                    _uiEvents.send(VideoEditingEvent.ShowToast(UiText.StringResource(R.string.snapshot_saved, result.fileName)))
                }
                is ExtractSnapshotUseCase.Result.Failure -> {
                    _uiEvents.send(VideoEditingEvent.ShowToast(UiText.StringResource(R.string.snapshot_failed)))
                }
                null -> {} // already in progress
            }
            
            stateMutex.withLock { updateStateInternal() }
        }
    }

    private fun cancelPendingSessionSaveLocked() {
        sessionSaveJob?.cancel()
        sessionSaveJob = null
    }

    fun saveSession() {
        viewModelScope.launch(ioDispatcher) {
            val job = stateMutex.withLock {
                cancelPendingSessionSaveLocked()
                viewModelScope.launch(ioDispatcher) {
                    persistSession()
                }.also { sessionSaveJob = it }
            }
            job.join()
        }
    }

    fun saveSessionIfDirty() {
        if (_isDirty.value) saveSession()
    }

    private fun markDirty() {
        _isDirty.value = true
        cancelPendingSessionSaveLocked()
        sessionSaveJob = viewModelScope.launch(ioDispatcher) {
            delay(SESSION_SAVE_DEBOUNCE_MS)
            persistSession()
        }
    }

    private suspend fun persistSession() {
        val (sessionId, clips) = stateMutex.withLock { editingSessionId to currentClips }
        if (sessionId.isEmpty() || clips.isEmpty()) return

        useCases.sessionUseCase.saveSession(sessionId, clips)
            .onSuccess {
                stateMutex.withLock {
                    if (editingSessionId == sessionId && currentClips == clips) {
                        editingSession.clearDirty()
                        _isDirty.value = false
                    }
                }
            }
            .onFailure { error ->
                _uiEvents.send(
                    VideoEditingEvent.ShowToast(
                        UiText.StringResource(
                            R.string.session_save_failed,
                            error.message ?: UiText.StringResource(R.string.error_unknown)
                        )
                    )
                )
            }
    }

    fun discardSession(onComplete: () -> Unit) {
        viewModelScope.launch(ioDispatcher) {
            val sessionId = stateMutex.withLock {
                cancelPendingSessionSaveLocked()
                editingSessionId
            }
            if (sessionId.isNotEmpty()) useCases.sessionUseCase.deleteSession(sessionId)
            withContext(Dispatchers.Main.immediate) {
                clearDirty()
                onComplete()
            }
        }
    }

    fun checkSessionExists(sessionId: String) {
        viewModelScope.launch(ioDispatcher) {
            val exists = useCases.sessionUseCase.hasSavedSession(sessionId)
            stateMutex.withLock {
                _sessionExists.value = exists
            }
        }
    }

    fun restoreSession(sessionId: String) {
        viewModelScope.launch(ioDispatcher) {
            try {
                val generation = stateMutex.withLock {
                    if (isExporting.get()) return@launch
                    cancelPendingSessionSaveLocked()
                    pendingOriginalDeletion = null
                    invalidateVisualDetection()
                    _waveformData.value = null
                    _rawSilencePreviewRanges.value = null
                    currentKeyframes = emptyList()
                    keyframeCache.clear()
                    waveformController.clearInternal()
                    useCases.segmentDetector.clearCache()
                    editingSessionId = sessionId
                    _uiState.value = VideoEditingUiState.Loading(isExport = false)
                    sessionGeneration.incrementAndGet()
                }
                val restoreResult = useCases.sessionUseCase.restoreSession(sessionId)

                if (restoreResult == null || restoreResult.clips.isEmpty()) {
                    stateMutex.withLock {
                        if (sessionGeneration.get() != generation) return@launch
                        _uiState.value = VideoEditingUiState.Error(
                            UiText.StringResource(R.string.error_restore_failed_files_missing)
                        )
                    }
                    _uiEvents.send(VideoEditingEvent.ShowToast(
                        UiText.StringResource(R.string.error_restore_failed_files_missing)
                    ))
                    return@launch
                }

                val pendingKeyframes = stateMutex.withLock {
                    if (sessionGeneration.get() != generation) return@launch
                    editingSession.setClips(restoreResult.clips, 0)
                    _isDirty.value = false
                    prepareClipDataLocked(selectedClipIndex)
                }
                pendingKeyframes?.let { (clip, gen) -> loadKeyframesIfNeeded(clip, gen) }
                val restoredMessage = if (restoreResult.missingUris.isEmpty()) {
                    UiText.StringResource(R.string.session_restored)
                } else {
                    UiText.StringResource(
                        R.string.session_restored_missing_files,
                        restoreResult.missingUris.size
                    )
                }
                _uiEvents.send(VideoEditingEvent.ShowToast(restoredMessage))
                _uiEvents.send(VideoEditingEvent.SessionRestored)
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Log.e("VideoEditingViewModel", "Failed to restore session", e)
                val errorText = UiText.StringResource(R.string.error_restore_failed, e.message ?: "")
                stateMutex.withLock {
                    if (_uiState.value is VideoEditingUiState.Loading) {
                        _uiState.value = VideoEditingUiState.Error(errorText)
                    } else {
                        updateStateInternal()
                    }
                }
                _uiEvents.send(VideoEditingEvent.ShowToast(errorText))
            }
        }
    }

    data class PendingOriginalDeletion(
        val mediaStoreUris: List<Uri>,
        val deferredDocumentUris: List<Uri>
    )

    private companion object {
        private const val NEW_SEGMENT_KEYFRAME_COUNT = 3
        private const val NEW_SEGMENT_KEYFRAME_INDEX = 2
        private const val DEFAULT_NEW_SEGMENT_DURATION_MS = 3000L
        private const val SESSION_SAVE_DEBOUNCE_MS = 500L
        private const val KEYFRAME_CACHE_INITIAL_CAPACITY = 16
        private const val KEYFRAME_CACHE_LOAD_FACTOR = 0.75f
        private const val MAX_KEYFRAME_CACHE_ENTRIES = 16
    }

}

data class VideoEditingUseCases @Inject constructor(
    val clipManagementUseCase: ClipManagementUseCase,
    val exportUseCase: ExportUseCase,
    val snapshotUseCase: ExtractSnapshotUseCase,
    val silenceDetectionUseCase: SilenceDetectionUseCase,
    val sessionUseCase: SessionUseCase,
    val segmentDetector: SegmentDetectorUseCase
)

data class ExportSettings(
    val keepAudio: Boolean,
    val keepVideo: Boolean,
    val rotationOverride: Int?,
    val mergeSegments: Boolean,
    val selectedTracks: List<Int>? = null,
    val deleteOriginalAfterExport: Boolean = false
)
