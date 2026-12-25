package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos

/**
 * Block positions as one bit each, by section. A HashSet of the blocks of a large ship is slow to ask, as the hashes of
 * neighbouring [BlockPos]es collide. Goes through its blocks section by section, so that a level can do so quickly as well.
 *
 * Once filled it may be read from any thread.
 */
class BlockPosSet() : AbstractSet<BlockPos>() {
    private class Section(val key: Long) {
        val bits = LongArray(64)
    }

    private val sections = Long2ObjectLinkedOpenHashMap<Section>()

    // The one asked for last, which is likely the next one too. Only ever a whole Section, so threads may race for it.
    private var recent: Section? = null

    override var size = 0
        private set

    constructor(blocks: Iterable<BlockPos>) : this() {
        for (pos in blocks) add(pos.x, pos.y, pos.z)
    }

    private fun section(key: Long): Section? {
        val last = recent
        if (last != null && last.key == key) return last
        return sections.get(key)?.also { recent = it }
    }

    internal fun add(x: Int, y: Int, z: Int): Boolean {
        val key = SectionPos.asLong(x shr 4, y shr 4, z shr 4)
        val section = section(key) ?: Section(key).also { sections.put(key, it) }
        val index = index(x, y, z)
        val bit = 1L shl index
        if (section.bits[index shr 6] and bit != 0L) return false
        section.bits[index shr 6] = section.bits[index shr 6] or bit
        size++
        return true
    }

    fun contains(x: Int, y: Int, z: Int): Boolean {
        val section = section(SectionPos.asLong(x shr 4, y shr 4, z shr 4)) ?: return false
        val index = index(x, y, z)
        return section.bits[index shr 6] ushr index and 1L != 0L
    }

    override fun contains(element: BlockPos): Boolean = contains(element.x, element.y, element.z)

    /** Whether all six neighbours of a block are in here. The block itself need not be. */
    fun surrounds(x: Int, y: Int, z: Int): Boolean =
        contains(x - 1, y, z) && contains(x + 1, y, z) && contains(x, y - 1, z) && contains(x, y + 1, z) &&
            contains(x, y, z - 1) && contains(x, y, z + 1)

    fun surrounds(pos: BlockPos): Boolean = surrounds(pos.x, pos.y, pos.z)

    /** Whether any of the six neighbours of a block is in here. */
    fun touches(pos: BlockPos): Boolean =
        size != 0 && (contains(pos.x - 1, pos.y, pos.z) || contains(pos.x + 1, pos.y, pos.z) ||
            contains(pos.x, pos.y - 1, pos.z) || contains(pos.x, pos.y + 1, pos.z) ||
            contains(pos.x, pos.y, pos.z - 1) || contains(pos.x, pos.y, pos.z + 1))

    /** The blocks for which [keep] holds. The position it is given is reused, so it must not be kept. */
    inline fun filtered(keep: (BlockPos.MutableBlockPos) -> Boolean): BlockPosSet {
        val kept = BlockPosSet()
        forEachBlock { if (keep(it)) kept.addPublished(it) }
        return kept
    }

    @PublishedApi
    internal fun addPublished(pos: BlockPos) {
        add(pos.x, pos.y, pos.z)
    }

    /** Calls [action] for every block with a position that is reused, so it must not be kept. */
    inline fun forEachBlock(action: (BlockPos.MutableBlockPos) -> Unit) {
        val pos = BlockPos.MutableBlockPos()
        val blocks = cursor()
        while (blocks.advance(pos)) action(pos)
    }

    @PublishedApi
    internal fun cursor() = Cursor()

    @PublishedApi
    internal inner class Cursor {
        private val remaining = sections.values.iterator()
        private var section: Section? = null
        private var word = 0
        private var left = 0L

        /** Moves [pos] to the next block, or returns false if there is none. */
        fun advance(pos: BlockPos.MutableBlockPos): Boolean {
            while (left == 0L) {
                if (section == null || word == 63) {
                    if (!remaining.hasNext()) return false
                    section = remaining.next()
                    word = 0
                } else {
                    word++
                }
                left = section!!.bits[word]
            }
            val index = (word shl 6) or java.lang.Long.numberOfTrailingZeros(left)
            left = left and (left - 1)
            val key = section!!.key
            pos.set(
                (SectionPos.x(key) shl 4) or (index and 15),
                (SectionPos.y(key) shl 4) or (index shr 8),
                (SectionPos.z(key) shl 4) or (index shr 4 and 15)
            )
            return true
        }
    }

    override fun iterator(): Iterator<BlockPos> = object : Iterator<BlockPos> {
        private val blocks = Cursor()
        private val pos = BlockPos.MutableBlockPos()
        private var returned = 0

        override fun hasNext(): Boolean = returned < size

        override fun next(): BlockPos {
            if (!blocks.advance(pos)) throw NoSuchElementException()
            returned++
            return pos.immutable()
        }
    }

    private companion object {
        fun index(x: Int, y: Int, z: Int): Int = (y and 15 shl 8) or (z and 15 shl 4) or (x and 15)
    }
}
