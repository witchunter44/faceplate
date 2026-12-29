// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.playback

import app.faceplate.player.Repeat
import kotlin.random.Random

/** Decides which queue entry follows which. Works on the entries' ids, so moving things around the list does not disturb it. */
class QueueOrder(private val random: Random = Random.Default) {
    private var list: List<Long> = emptyList()
    private var shuffled: List<Long> = emptyList()
    var shuffle = false
        private set

    private val order get() = if (shuffle) shuffled else list

    fun setShuffle(on: Boolean, current: Long?) {
        if (on && !shuffle) shuffled = mix(current)
        shuffle = on
    }

    /** The queue changed. Known entries keep their place in the shuffled order, new ones go somewhere after the current. */
    fun update(ids: List<Long>, current: Long?) {
        val had = list.toSet()
        list = ids
        if (!shuffle) return
        val now = ids.toSet()
        if (had.none { it in now }) {
            shuffled = mix(current)
            return
        }
        val kept = shuffled.filterTo(mutableListOf()) { it in now }
        for (id in ids.filter { it !in had }) {
            val from = kept.indexOf(current) + 1
            kept.add(random.nextInt(from, kept.size + 1), id)
        }
        shuffled = kept
    }

    /** Puts an entry right after the current one ("play next"), also when shuffling. */
    fun bring(ids: List<Long>, current: Long?) {
        if (!shuffle) return
        val rest = shuffled.filterTo(mutableListOf()) { it !in ids }
        rest.addAll(rest.indexOf(current) + 1, ids)
        shuffled = rest
    }

    /** The entry after [id]. [automatic]: the track ended by itself, which is when repeating one track matters. */
    fun next(id: Long?, repeat: Repeat, automatic: Boolean): Long? {
        if (automatic && repeat == Repeat.ONE) return id
        val at = order.indexOf(id)
        return order.getOrNull(at + 1) ?: if (repeat == Repeat.OFF) null else order.firstOrNull()
    }

    fun previous(id: Long?, repeat: Repeat): Long? {
        val at = order.indexOf(id)
        return order.getOrNull(at - 1) ?: if (repeat == Repeat.OFF) null else order.lastOrNull()
    }

    private fun mix(current: Long?): List<Long> {
        val rest = list.filter { it != current }.shuffled(random)
        return if (current != null && current in list) listOf(current) + rest else rest
    }
}
