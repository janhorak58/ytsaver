package cz.jan.ytsaver.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import kotlin.random.Random

/**
 * A random order that starts with the item the user picked, so shuffle plays the whole queue.
 *
 * ExoPlayer's [DefaultShuffleOrder] ignores the start index when a new queue is set, so the
 * chosen item lands somewhere in the middle and only the items after it play. Every clone of
 * this order is again a [StartFirstShuffleOrder], so installing it once on the player is enough.
 */
@OptIn(UnstableApi::class)
class StartFirstShuffleOrder private constructor(
    private val delegate: ShuffleOrder,
) : ShuffleOrder by delegate {

    override fun cloneAndSet(insertionCount: Int, startIndex: Int): ShuffleOrder =
        create(insertionCount, startIndex)

    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder =
        StartFirstShuffleOrder(delegate.cloneAndInsert(insertionIndex, insertionCount))

    override fun cloneAndMove(indexFrom: Int, indexToExclusive: Int, newIndexFrom: Int): ShuffleOrder =
        StartFirstShuffleOrder(delegate.cloneAndMove(indexFrom, indexToExclusive, newIndexFrom))

    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder =
        StartFirstShuffleOrder(delegate.cloneAndRemove(indexFrom, indexToExclusive))

    override fun cloneAndClear(): ShuffleOrder = StartFirstShuffleOrder(delegate.cloneAndClear())

    companion object {
        /** A random order of [length] items with [startIndex] first; [C.INDEX_UNSET] for none. */
        fun create(length: Int, startIndex: Int): StartFirstShuffleOrder {
            val order = IntArray(length) { it }
            order.shuffle()
            if (startIndex in 0 until length) {
                val at = order.indexOf(startIndex)
                order[at] = order[0]
                order[0] = startIndex
            }
            return StartFirstShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
        }
    }
}
