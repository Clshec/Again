package com.example.handycam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FrameBroadcasterTest {
    private fun frame(number: Int, keyFrame: Boolean = false) =
        FrameBroadcaster.Frame(byteArrayOf(number.toByte()), number.toLong() * 33_333, keyFrame)

    @Test
    fun twoVideoSubscribersReceiveEveryFrameIndependently() {
        var syncRequests = 0
        val broadcaster = FrameBroadcaster(8) { syncRequests++ }
        val first = broadcaster.subscribe(requiresKeyFrame = true)
        val second = broadcaster.subscribe(requiresKeyFrame = true)
        assertEquals(2, syncRequests)

        val key = frame(1, keyFrame = true)
        val delta = frame(2)
        broadcaster.publish(key)
        broadcaster.publish(delta)
        assertSame(key, first.poll(0))
        assertSame(delta, first.poll(0))
        assertSame(key, second.poll(0))
        assertSame(delta, second.poll(0))
        assertNull(first.poll(0))
        assertNull(second.poll(0))
    }

    @Test
    fun joiningAvcViewerWaitsForKeyframe() {
        var requests = 0
        val broadcaster = FrameBroadcaster(8) { requests++ }
        broadcaster.publish(frame(1, keyFrame = true)) // No active subscribers.
        val viewer = broadcaster.subscribe(requiresKeyFrame = true)
        broadcaster.publish(frame(2))
        assertNull(viewer.poll(0))
        assertEquals(1, requests)
        broadcaster.publish(frame(3, keyFrame = true))
        broadcaster.publish(frame(4))
        assertEquals(3, viewer.poll(0)?.data?.get(0)?.toInt())
        assertEquals(4, viewer.poll(0)?.data?.get(0)?.toInt())
    }

    @Test
    fun slowAvcViewerDropsOldGopAndRequestsNewKeyframe() {
        var requests = 0
        val broadcaster = FrameBroadcaster(2) { requests++ }
        val fast = broadcaster.subscribe(requiresKeyFrame = true)
        val slow = broadcaster.subscribe(requiresKeyFrame = true)
        val key = frame(1, keyFrame = true)
        val delta = frame(2)
        broadcaster.publish(key)
        broadcaster.publish(delta)
        assertSame(key, fast.poll(0))
        assertSame(delta, fast.poll(0))

        val next = frame(3)
        broadcaster.publish(next) // Slow queue overflows; fast queue remains usable.
        assertSame(next, fast.poll(0))
        assertNull(slow.poll(0))
        assertEquals(3, requests) // 2 joins + 1 overflow.
        val nextDelta = frame(4)
        broadcaster.publish(nextDelta) // Slow viewer must wait until a new IDR.
        assertSame(nextDelta, fast.poll(0))
        assertNull(slow.poll(0))
        val recovery = frame(5, keyFrame = true)
        broadcaster.publish(recovery)
        assertSame(recovery, slow.poll(0))
        assertSame(recovery, fast.poll(0))
    }

    @Test
    fun slowMjpegOrAudioViewerRetainsOnlyLatestFrame() {
        val broadcaster = FrameBroadcaster(2)
        val viewer = broadcaster.subscribe()
        broadcaster.publish(frame(1))
        broadcaster.publish(frame(2))
        val latest = frame(3)
        broadcaster.publish(latest)
        assertSame(latest, viewer.poll(0))
        assertNull(viewer.poll(0))
    }

    @Test
    fun unsubscribedViewerCannotDrainAnotherViewerFrames() {
        val broadcaster = FrameBroadcaster(4)
        val departing = broadcaster.subscribe()
        val active = broadcaster.subscribe()
        broadcaster.unsubscribe(departing)
        val next = frame(7)
        broadcaster.publish(next)
        assertNull(departing.poll(0))
        assertSame(next, active.poll(0))
    }
}
