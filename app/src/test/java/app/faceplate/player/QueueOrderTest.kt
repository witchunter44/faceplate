// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import app.faceplate.player.playback.QueueOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QueueOrderTest {
    private fun QueueOrder.walk(from: Long, repeat: Repeat = Repeat.OFF) = generateSequence(from) { next(it, repeat, true) }.take(20).toList()

    @Test fun inOrder() {
        val q = QueueOrder().apply { update(listOf(1, 2, 3), 1) }
        assertEquals(listOf(1L, 2L, 3L), q.walk(1))
        assertEquals(1L, q.next(3, Repeat.ALL, true))
        assertEquals(3L, q.previous(1, Repeat.ALL))
        assertNull(q.previous(1, Repeat.OFF))
        assertEquals(2L, q.next(2, Repeat.ONE, true))
        assertEquals(3L, q.next(2, Repeat.ONE, false))
    }

    @Test fun shufflePlaysEverythingOnceStartingWithTheCurrentTrack() {
        val q = QueueOrder(Random(4)).apply { update((1L..10).toList(), 5); setShuffle(true, 5) }
        val walked = q.walk(5)
        assertEquals(5L, walked.first())
        assertEquals((1L..10).toList(), walked.sorted())
    }

    @Test fun shuffleSurvivesChanges() {
        val q = QueueOrder(Random(4)).apply { update((1L..10).toList(), 5); setShuffle(true, 5) }
        val before = q.walk(5)
        q.update((1L..12).filter { it != 3L }, 5)
        val after = q.walk(5)
        assertEquals(before.filter { it != 3L }, after.filter { it <= 10 })
        assertTrue(after.containsAll(listOf(11L, 12L)))
        q.bring(listOf(12), 5)
        assertEquals(12L, q.next(5, Repeat.OFF, true))
    }
}
