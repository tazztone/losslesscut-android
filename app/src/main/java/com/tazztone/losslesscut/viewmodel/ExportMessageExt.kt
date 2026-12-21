package com.tazztone.losslesscut.viewmodel

import com.tazztone.losslesscut.R
import com.tazztone.losslesscut.domain.model.UiText
import com.tazztone.losslesscut.domain.usecase.ExportUseCase.ExportMessage

internal fun ExportMessage?.toUiText(fallback: String): UiText = when (this) {
    ExportMessage.MergingSegments -> UiText.StringResource(R.string.export_merging_segments)
    is ExportMessage.SavingSegment -> UiText.StringResource(R.string.export_saving_segment, index, total)
    ExportMessage.NoClipsToExport -> UiText.StringResource(R.string.export_error_no_clips)
    ExportMessage.InvalidSelectedClip -> UiText.StringResource(R.string.export_error_invalid_clip)
    ExportMessage.NoTracksToMerge -> UiText.StringResource(R.string.export_error_no_tracks_merge)
    ExportMessage.NoTracksToCut -> UiText.StringResource(R.string.export_error_no_tracks_cut)
    ExportMessage.CreateOutputFailed -> UiText.StringResource(R.string.export_error_create_output)
    is ExportMessage.CreateSegmentOutputFailed ->
        UiText.StringResource(R.string.export_error_create_segment_output, index)
    is ExportMessage.SegmentFailed ->
        UiText.StringResource(R.string.export_error_segment_failed, index, reason)
    is ExportMessage.MergeFailed ->
        UiText.StringResource(R.string.export_error_merge_failed, reason)
    is ExportMessage.UnknownError ->
        UiText.StringResource(R.string.export_error_unknown, reason)
    is ExportMessage.FailureWithCleanup ->
        UiText.StringResource(R.string.export_error_with_cleanup, base.toUiText(""), cleanupDetails)
    null -> UiText.DynamicString(fallback)
}
