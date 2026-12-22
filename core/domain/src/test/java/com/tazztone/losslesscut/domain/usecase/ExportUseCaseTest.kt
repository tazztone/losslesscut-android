package com.tazztone.losslesscut.domain.usecase

import com.tazztone.losslesscut.domain.model.MediaClip
import com.tazztone.losslesscut.domain.model.SegmentAction
import com.tazztone.losslesscut.domain.model.TrimSegment
import com.tazztone.losslesscut.domain.repository.IVideoEditingRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import com.tazztone.losslesscut.domain.testutil.MediaClipTestFixture.createDummyClip

internal class ExportUseCaseTest {

    private lateinit var repository: IVideoEditingRepository
    private lateinit var useCase: ExportUseCase

    @Before
    internal fun setup() {
        repository = mockk()
        useCase = ExportUseCase(repository, Dispatchers.Unconfined)
        coEvery { repository.deleteOutput(any()) } returns true
    }

    @Test
    internal fun `execute cutSegments emits success when all segments succeed`() = runTest {
        val clip = createDummyClip(segments = listOf(
            TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP),
            TrimSegment(startMs = 500, endMs = 1000, action = SegmentAction.KEEP)
        ))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "output_uri"
        coEvery { repository.executeLosslessCut(any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.success("path")

        val results = useCase.execute(params).toList()

        assertTrue(results.any { it is ExportUseCase.Result.Progress })
        assertTrue(results.last() is ExportUseCase.Result.Success)
        val success = results.last() as ExportUseCase.Result.Success
        assertEquals(2, success.count)
        assertEquals(listOf("output_uri", "output_uri"), success.outputUris)
    }

    @Test
    internal fun `execute cutSegments emits failure when repository fails`() = runTest {
        val clip = createDummyClip(segments = listOf(
            TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP)
        ))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "output_uri"
        coEvery { repository.executeLosslessCut(any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.failure(Exception("Cut failed"))

        val results = useCase.execute(params).toList()

        assertTrue(results.last() is ExportUseCase.Result.Failure)
        assertTrue((results.last() as ExportUseCase.Result.Failure).error.contains("failed"))
    }

    @Test
    internal fun `execute mergeSegments emits success when repository succeeds`() = runTest {
        val clip = createDummyClip(segments = listOf(
            TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP)
        ))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = true
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "output_uri"
        coEvery { repository.executeLosslessMerge(any(), any(), any(), any(), any(), any()) } returns Result.success("path")

        val results = useCase.execute(params).toList()

        assertTrue(results.any { it is ExportUseCase.Result.Progress })
        assertTrue(results.last() is ExportUseCase.Result.Success)
        val success = results.last() as ExportUseCase.Result.Success
        assertEquals(1, success.count)
        assertEquals(listOf("output_uri"), success.outputUris)
    }
    
    @Test
    internal fun `execute mergeSegments with multiple clips`() = runTest {
        val clip1 = createDummyClip(uri = "uri1", segments = listOf(TrimSegment(startMs = 0, endMs = 500)))
        val clip2 = createDummyClip(uri = "uri2", segments = listOf(TrimSegment(startMs = 0, endMs = 500)))
        val params = ExportUseCase.Params(
            clips = listOf(clip1, clip2),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = true
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "output_uri"
        coEvery { repository.executeLosslessMerge(any(), any(), any(), any(), any(), any()) } returns Result.success("path")

        val results = useCase.execute(params).toList()

        assertTrue(results.last() is ExportUseCase.Result.Success)
    }

    @Test
    internal fun `execute cutSegments handles partial failures`() = runTest {
        val clip = createDummyClip(segments = listOf(
            TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP),
            TrimSegment(startMs = 500, endMs = 1000, action = SegmentAction.KEEP)
        ))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "output_uri"
        // First succeeds, second fails
        coEvery { repository.executeLosslessCut(any(), any(), 0, 500, any(), any(), any(), any()) } returns Result.success("path1")
        coEvery { repository.executeLosslessCut(any(), any(), 500, 1000, any(), any(), any(), any()) } returns Result.failure(Exception("Cut failed"))

        val results = useCase.execute(params).toList()

        assertTrue(results.last() is ExportUseCase.Result.Failure)
        val failure = results.last() as ExportUseCase.Result.Failure
        // Check for specific segment failure as defined in ExportUseCase.kt
        assertTrue("Error should mention Segment 2 failure", failure.error.contains("Segment 2 failed"))
        io.mockk.coVerify(exactly = 1) { repository.deleteOutput("output_uri") }
    }

    @Test
    internal fun `execute mergeSegments deletes output when repository fails`() = runTest {
        val clip = createDummyClip(segments = listOf(TrimSegment(startMs = 0, endMs = 500)))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = true
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "merge_output_uri"
        coEvery { repository.executeLosslessMerge(any(), any(), any(), any(), any(), any()) } returns
            Result.failure(Exception("Merge failed"))

        val results = useCase.execute(params).toList()

        assertTrue(results.last() is ExportUseCase.Result.Failure)
        assertTrue((results.last() as ExportUseCase.Result.Failure).error.contains("Merge failed"))
        io.mockk.coVerify(exactly = 1) { repository.deleteOutput("merge_output_uri") }
    }

    @Test
    internal fun `execute cutSegments fails if output URI cannot be created`() = runTest {
        val clip = createDummyClip(segments = listOf(TrimSegment(startMs = 0, endMs = 500)))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns null

        val results = useCase.execute(params).toList()

        assertTrue(results.any { it is ExportUseCase.Result.Failure })
        assertTrue((results.last() as ExportUseCase.Result.Failure).error.contains("Failed to create output file"))
    }

    @Test(expected = kotlinx.coroutines.CancellationException::class)
    internal fun `execute rethrows CancellationException when flow throws CancellationException`() = runTest {
        val clip = createDummyClip(segments = listOf(TrimSegment(startMs = 0, endMs = 500)))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } throws kotlinx.coroutines.CancellationException("Job cancelled")

        useCase.execute(params).toList()
    }

    @Test
    internal fun `execute rejects empty clips`() = runTest {
        val results = useCase.execute(
            ExportUseCase.Params(emptyList(), 0, true, true, null, mergeSegments = false)
        ).toList()

        assertEquals(
            ExportUseCase.Result.Failure("No clips to export", ExportUseCase.ExportMessage.NoClipsToExport),
            results.single()
        )
    }

    @Test
    internal fun `execute rejects an invalid selected clip`() = runTest {
        val results = useCase.execute(
            ExportUseCase.Params(
                clips = listOf(createDummyClip()),
                selectedClipIndex = 1,
                keepAudio = true,
                keepVideo = true,
                rotationOverride = null,
                mergeSegments = false
            )
        ).toList()

        assertEquals(
            ExportUseCase.Result.Failure(
                "Selected clip index is invalid",
                ExportUseCase.ExportMessage.InvalidSelectedClip
            ),
            results.single()
        )
    }

    @Test
    internal fun `execute passes deleteOriginalAfterExport and sourceUris on success`() = runTest {
        val clip = createDummyClip(uri = "content://test/video.mp4", segments = listOf(
            TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP)
        ))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false,
            deleteOriginalAfterExport = true
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "output_uri"
        coEvery { repository.executeLosslessCut(any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.success("path")

        val results = useCase.execute(params).toList()
        val success = results.last() as ExportUseCase.Result.Success
        assertTrue(success.deleteOriginalAfterExport)
        assertEquals(listOf("content://test/video.mp4"), success.sourceUris)
    }

    @Test
    internal fun `execute mergeSegments names output from first clip regardless of selectedClipIndex`() = runTest {
        val clip1 = createDummyClip(
            uri = "uri1",
            fileName = "alpha.mp4",
            segments = listOf(TrimSegment(startMs = 0, endMs = 500))
        )
        val clip2 = createDummyClip(
            uri = "uri2",
            fileName = "beta.mp4",
            segments = listOf(TrimSegment(startMs = 0, endMs = 500))
        )
        val params = ExportUseCase.Params(
            clips = listOf(clip1, clip2),
            selectedClipIndex = 1,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = true
        )

        var capturedFileName: String? = null
        coEvery { repository.createMediaOutputUri(any(), any()) } answers {
            capturedFileName = firstArg()
            "merged_uri"
        }
        coEvery { repository.executeLosslessMerge(any(), any(), any(), any(), any(), any()) } returns Result.success("merged_uri")

        val results = useCase.execute(params).toList()

        assertTrue(results.last() is ExportUseCase.Result.Success)
        assertEquals("alpha_merged.mp4", capturedFileName)
        val progress = results.filterIsInstance<ExportUseCase.Result.Progress>().first()
        assertEquals(ExportUseCase.ExportMessage.MergingSegments, progress.messageKey)
    }

    @Test
    internal fun `execute mergeSegments preserves messageKey when cleanup fails`() = runTest {
        val clip = createDummyClip(segments = listOf(TrimSegment(startMs = 0, endMs = 500)))
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = true
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "merge_output_uri"
        coEvery { repository.executeLosslessMerge(any(), any(), any(), any(), any(), any()) } returns
            Result.failure(Exception("Merge boom"))
        coEvery { repository.deleteOutput("merge_output_uri") } returns false

        val failure = useCase.execute(params).toList().last() as ExportUseCase.Result.Failure
        assertEquals(
            ExportUseCase.ExportMessage.FailureWithCleanup(
                base = ExportUseCase.ExportMessage.MergeFailed("Merge boom"),
                cleanupDetails = "merge_output_uri"
            ),
            failure.messageKey
        )
        assertTrue(failure.error.contains("Failed to clean up output: merge_output_uri"))
    }

    @Test
    internal fun `execute cutSegments keeps null messageKey when multiple segments and cleanup fail`() = runTest {
        val clip = createDummyClip(
            segments = listOf(
                TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP),
                TrimSegment(startMs = 500, endMs = 1000, action = SegmentAction.KEEP)
            )
        )
        val params = ExportUseCase.Params(
            clips = listOf(clip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = false
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returnsMany listOf("out_1", "out_2")
        coEvery { repository.executeLosslessCut(any(), any(), any(), any(), any(), any(), any(), any()) } returns
            Result.failure(Exception("Cut boom"))
        coEvery { repository.deleteOutput("out_1") } returns false
        coEvery { repository.deleteOutput("out_2") } returns true

        val failure = useCase.execute(params).toList().last() as ExportUseCase.Result.Failure
        assertNull(failure.messageKey)
        assertTrue(failure.error.contains("Failed to clean up output: out_1"))
    }

    @Test
    internal fun `execute mergeSegments excludes fully discarded clips from sourceUris`() = runTest {
        val keptClip = createDummyClip(
            uri = "content://test/kept.mp4",
            segments = listOf(TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.KEEP))
        )
        val discardedClip = createDummyClip(
            uri = "content://test/discarded.mp4",
            segments = listOf(TrimSegment(startMs = 0, endMs = 500, action = SegmentAction.DISCARD))
        )
        val params = ExportUseCase.Params(
            clips = listOf(keptClip, discardedClip),
            selectedClipIndex = 0,
            keepAudio = true,
            keepVideo = true,
            rotationOverride = null,
            mergeSegments = true,
            deleteOriginalAfterExport = true
        )

        coEvery { repository.createMediaOutputUri(any(), any()) } returns "merged_output_uri"
        coEvery { repository.executeLosslessMerge(any(), any(), any(), any(), any(), any()) } returns Result.success("merged_output_uri")

        val success = useCase.execute(params).toList().last() as ExportUseCase.Result.Success
        assertEquals(listOf("content://test/kept.mp4"), success.sourceUris)
    }
}
