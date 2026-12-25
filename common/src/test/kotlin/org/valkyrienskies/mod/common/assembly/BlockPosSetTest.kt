package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class BlockPosSetTest {
    private val random = Random(5)

    // Across sections, below zero and as far out as shipyards are
    private fun someBlocks(corner: BlockPos): Set<BlockPos> =
        (0 until 4000).mapTo(HashSet()) { corner.offset(random.nextInt(-20, 20), random.nextInt(-20, 20), random.nextInt(-20, 20)) }

    @Test
    fun `holds the same blocks as a hash set`() {
        for (corner in listOf(BlockPos.ZERO, BlockPos(-28672000, -40, 12290000))) {
            val expected = someBlocks(corner)
            val set = BlockPosSet(expected)
            assertEquals(expected.size, set.size)
            assertEquals(expected, set.toHashSet())
            assertEquals(expected, set)
            for (pos in BlockPos.betweenClosed(corner.offset(-21, -21, -21), corner.offset(21, 21, 21))) {
                assertEquals(pos in expected, pos in set)
                val neighbours = listOf(pos.above(), pos.below(), pos.north(), pos.south(), pos.east(), pos.west())
                assertEquals(neighbours.all { it in expected }, set.surrounds(pos))
                assertEquals(neighbours.any { it in expected }, set.touches(pos))
            }
        }
    }

    @Test
    fun `goes through all blocks once, in the same order each time`() {
        val set = BlockPosSet(someBlocks(BlockPos(-3, 7, 100)))
        val visited = ArrayList<BlockPos>()
        set.forEachBlock { visited.add(it.immutable()) }
        assertEquals(set.size, visited.toHashSet().size)
        assertEquals(visited, set.toList())
    }

    @Test
    fun `filters`() {
        val blocks = someBlocks(BlockPos.ZERO)
        assertEquals(blocks.filterTo(HashSet()) { it.x > 3 }, BlockPosSet(blocks).filtered { it.x > 3 })
        assertTrue(BlockPosSet(blocks).filtered { false }.isEmpty())
        assertFalse(BlockPosSet().contains(BlockPos.ZERO))
        assertFalse(BlockPosSet().iterator().hasNext())
    }

    @Test
    fun `a box holds what betweenClosed gives, in its order`() {
        val min = BlockPos(-3, 60, 14)
        val max = BlockPos(2, 63, 18)
        val expected = BlockPos.betweenClosed(min, max).map { it.immutable() }
        val box = BlockBox(min, max)
        assertEquals(expected, box.toList())
        assertEquals(expected.size, box.size)
        for (pos in BlockPos.betweenClosed(min.offset(-1, -1, -1), max.offset(1, 1, 1))) assertEquals(pos in expected, pos in box)
    }
}
