package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.ai.village.poi.PoiTypes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.DropExperienceBlock
import net.minecraft.world.level.block.GlassBlock
import net.minecraft.world.level.block.GrassBlock
import net.minecraft.world.level.block.RotatedPillarBlock
import net.minecraft.world.level.block.StainedGlassBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk

/**
 * The plain blocks of a move that touch only blocks that move along with them, which are most blocks of a large ship.
 * Nothing outside of the move is told of them, they hold no data, and they do not mind what is done to their neighbours.
 * So they can go straight from the old place to the new one, without everything that is done for the others.
 *
 * Remembers the blocks' states, so that they can be placed after the old ones are gone.
 */
class BuriedBlocks internal constructor(level: ServerLevel, sources: BlockPosSet) {
    /** The blocks of the move that do nothing when a neighbour changes, buried or not. */
    val inert: BlockPosSet
    val blocks: BlockPosSet

    // In the order of blocks
    private val states: Array<BlockState?>

    init {
        val known = Reference2BooleanOpenHashMap<BlockState>()
        val reader = ChunkwiseReader(level)
        inert = sources.filtered { pos ->
            val state = reader.getBlockState(pos)
            if (known.containsKey(state)) known.getBoolean(state) else isInert(state).also { known.put(state, it) }
        }
        blocks = inert.filtered(sources::surrounds)
        states = arrayOfNulls(blocks.size)
        var next = 0
        blocks.forEachBlock { states[next++] = reader.getBlockState(it) }
    }

    fun remove(level: ServerLevel, air: BlockState, flags: Int) {
        write(level, flags) { put -> blocks.forEachBlock { put(it, air) } }
    }

    fun place(level: ServerLevel, offset: BlockPos, flags: Int) {
        write(level, flags) { put ->
            var next = 0
            val pos = BlockPos.MutableBlockPos()
            blocks.forEachBlock { put(pos.setWithOffset(it, offset), states[next++]!!) }
        }
    }

    private inline fun write(level: ServerLevel, flags: Int, putAll: (put: (BlockPos, BlockState) -> Unit) -> Unit) {
        if (blocks.size < bulkFrom) {
            putAll { pos, state -> level.setBlock(pos.immutable(), state, flags) }
            return
        }
        val writer = BulkBlockWriter(level)
        putAll { pos, state -> if (!writer.set(pos, state)) level.setBlock(pos.immutable(), state, flags) }
        writer.finish()
    }

    companion object {
        /**
         * With this many of them, [BulkBlockWriter] moves them. Below it, all of LevelChunk.setBlockState is worth its time, as other
         * mods may listen there. Tests change it.
         */
        @JvmField
        var bulkFrom = 1 shl 15

        // Classes, not instances of them, as a subclass can do anything. None of these overrides onPlace, onRemove,
        // neighborChanged or updateIndirectNeighbourShapes. Grass looks at the block above it, but only when that one changes.
        private val PLAIN: Set<Class<*>> = setOf(
            Block::class.java, RotatedPillarBlock::class.java, DropExperienceBlock::class.java, GlassBlock::class.java,
            StainedGlassBlock::class.java, GrassBlock::class.java
        )

        fun isInert(state: BlockState): Boolean =
            state.block.javaClass in PLAIN && state.block !is ICopyableBlock && !state.hasBlockEntity() &&
                state.fluidState.isEmpty && !state.isSignalSource &&
                !state.hasAnalogOutputSignal() && !PoiTypes.hasPoi(state)
    }
}

/** Level.getBlockState for positions that come chunk by chunk, without finding the chunk again each time. */
internal class ChunkwiseReader(private val level: ServerLevel) {
    private var chunk: LevelChunk? = null

    fun getBlockState(pos: BlockPos): BlockState {
        var current = chunk
        if (current == null || current.pos.x != pos.x shr 4 || current.pos.z != pos.z shr 4) {
            current = level.getChunk(pos.x shr 4, pos.z shr 4)
            chunk = current
        }
        return current!!.getBlockState(pos)
    }
}
