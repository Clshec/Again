package com.example.handycam

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Sends each immutable encoded frame to every viewer independently.
 * A slow AVC viewer skips to the next IDR instead of receiving broken P-frames,
 * and cannot consume another viewer's frames or accumulate unlimited latency.
 */
internal class FrameBroadcaster(
    private val capacity: Int,
    private val requestKeyFrame: () -> Unit = {}
) {
    init { require(capacity > 0) }

    data class Frame(val data: ByteArray, val ptsUs: Long, val keyFrame: Boolean = false)

    private val subscribers = CopyOnWriteArrayList<Subscription>()

    inner class Subscription internal constructor(private val requiresKeyFrame: Boolean) {
        private val queue = ArrayBlockingQueue<Frame>(capacity)
        private var waitingForKeyFrame = requiresKeyFrame

        fun poll(timeoutMs: Long): Frame? = queue.poll(timeoutMs, TimeUnit.MILLISECONDS)

        /** True when an overflow needs a new AVC sync frame. */
        internal fun offer(frame: Frame): Boolean = synchronized(this) {
            if (waitingForKeyFrame && !frame.keyFrame) return@synchronized false
            if (queue.offer(frame)) {
                if (frame.keyFrame) waitingForKeyFrame = false
                return@synchronized false
            }

            // The client fell behind. Never leave a half-GOP of AVC frames in its queue.
            queue.clear()
            waitingForKeyFrame = requiresKeyFrame
            if (requiresKeyFrame && !frame.keyFrame) return@synchronized true
            queue.offer(frame)
            waitingForKeyFrame = false
            false
        }

        internal fun clear() = synchronized(this) {
            queue.clear()
            waitingForKeyFrame = requiresKeyFrame
        }
    }

    fun subscribe(requiresKeyFrame: Boolean = false): Subscription {
        val subscription = Subscription(requiresKeyFrame)
        subscribers.add(subscription)
        if (requiresKeyFrame) requestKeyFrame()
        return subscription
    }

    fun unsubscribe(subscription: Subscription) {
        subscribers.remove(subscription)
        subscription.clear()
    }

    fun publish(frame: Frame) {
        var needsSync = false
        for (subscriber in subscribers) {
            if (subscriber.offer(frame)) needsSync = true
        }
        if (needsSync) requestKeyFrame()
    }

    fun clear() {
        for (subscriber in subscribers) subscriber.clear()
        subscribers.clear()
    }
}
