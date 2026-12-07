package co.id.lintasarta.tagpollinginventory.ui.screens

import co.id.lintasarta.tagpollinginventory.data.model.PoleEntity
import co.id.lintasarta.tagpollinginventory.data.model.Segment
import co.id.lintasarta.tagpollinginventory.data.model.SegmentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardActiveSegmentsTest {

    @Test
    fun `empty area without poles returns empty active tagging list`() {
        val segments = listOf(
            Segment(id = "SEG-100", name = "SEGMENT_00100", status = SegmentStatus.NOT_STARTED),
            Segment(id = "SEG-101", name = "SEGMENT_00101", status = SegmentStatus.NOT_STARTED)
        )
        val result = buildActiveTaggingSegments(segments, emptyList())
        assertTrue(result.isEmpty())
    }

    @Test
    fun `prioritizes in-progress and pending sync segments ahead of completed synced segments`() {
        val segDoneSynced = Segment(
            id = "SEG-1104",
            name = "SEGMENT_01104",
            status = SegmentStatus.COMPLETED,
            totalPoles = 1,
            completedPoles = 1
        )
        val segInProgress = Segment(
            id = "SEG-2843",
            name = "SEGMENT_2843",
            status = SegmentStatus.IN_PROGRESS,
            totalPoles = 2,
            completedPoles = 1
        )
        val poles = listOf(
            PoleEntity(
                id = "p1",
                segmentId = "SEG-1104",
                sequence = 1,
                latitude = -3.68,
                longitude = 128.18,
                photoPath = "/tmp/p1.jpg",
                syncStatus = "SYNCED"
            ),
            PoleEntity(
                id = "p2",
                segmentId = "SEG-2843",
                sequence = 1,
                latitude = -3.68,
                longitude = 128.18,
                photoPath = "/tmp/p2.jpg",
                syncStatus = "PENDING"
            ),
            PoleEntity(
                id = "p3",
                segmentId = "SEG-2843",
                sequence = 2,
                latitude = 0.0,
                longitude = 0.0,
                photoPath = null,
                syncStatus = "PENDING"
            )
        )

        val result = buildActiveTaggingSegments(listOf(segDoneSynced, segInProgress), poles)
        assertEquals(2, result.size)

        assertEquals("SEG-2843", result[0].segment.id)
        assertTrue(result[0].isActivelyInProgress)
        assertEquals(2, result[0].totalPoles)
        assertEquals(1, result[0].completedPoles)
        assertEquals(1, result[0].notTaggedPoles)
        assertEquals(1, result[0].pendingSyncPoles)

        assertEquals("SEG-1104", result[1].segment.id)
        assertFalse(result[1].isActivelyInProgress)
        assertEquals(1, result[1].totalPoles)
        assertEquals(1, result[1].completedPoles)
        assertEquals(0, result[1].pendingSyncPoles)
    }

    @Test
    fun `matches normalized segment id and safety deferral conflict`() {
        val segment = Segment(
            id = "SEG-1564",
            name = "SEGMENT_01564",
            status = SegmentStatus.IN_PROGRESS
        )
        val poles = listOf(
            PoleEntity(
                id = "p-safety",
                segmentId = "1564",
                sequence = 1,
                latitude = -3.68,
                longitude = 128.18,
                isSafetyDeferred = true,
                syncStatus = "SYNCED"
            )
        )

        val result = buildActiveTaggingSegments(listOf(segment), poles)
        assertEquals(1, result.size)
        assertEquals(1, result[0].totalPoles)
        assertEquals(1, result[0].conflictPoles)
        assertTrue(result[0].isActivelyInProgress)
    }
}
