package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.server.level.FullChunkStatus
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import org.valkyrienskies.mod.common.util.BlockChangeHooks
import org.valkyrienskies.mod.mixinducks.world.level.lighting.BlockLightChecks

/**
 * Swaps air and blocks that are [BuriedBlocks.isInert] as Level.setBlock with UPDATE_CLIENTS and UPDATE_KNOWN_SHAPE would, but
 * works out sky light sources once per chunk and hands the light engine a chunk's blocks at once. [finish] has to be called.
 *
 * Mixins of other mods into LevelChunk.setBlockState do not see these blocks.
 */
internal class BulkBlockWriter(private val level: ServerLevel) {
    private class Column(val chunk: LevelChunk) {
        val wasEmpty = BooleanArray(chunk.sectionsCount) { chunk.getSection(it).hasOnlyAir() }
        val heightmaps = HEIGHTMAPS.map { chunk.getOrCreateHeightmapUnprimed(it) }
        val isSeen = chunk.fullStatus.isOrAfter(FullChunkStatus.BLOCK_TICKING)
        val changed = LongArrayList()
    }

    private val columns = Long2ObjectLinkedOpenHashMap<Column>()
    private var column: Column? = null

    private fun column(chunkX: Int, chunkZ: Int): Column {
        val last = column
        if (last != null && last.chunk.pos.x == chunkX && last.chunk.pos.z == chunkZ) return last
        val key = ChunkPos.asLong(chunkX, chunkZ)
        val found = columns.get(key) ?: Column(level.getChunk(chunkX, chunkZ)).also { columns.put(key, it) }
        column = found
        return found
    }

    /** Returns false, and does nothing, if what stands there now needs a proper removal. [pos] may be reused afterwards. */
    fun set(pos: BlockPos, state: BlockState): Boolean {
        if (level.isOutsideBuildHeight(pos)) return false
        val column = column(pos.x shr 4, pos.z shr 4)
        val section = column.chunk.getSection(column.chunk.getSectionIndex(pos.y))
        val x = pos.x and 15
        val y = pos.y and 15
        val z = pos.z and 15
        val previous = section.getBlockState(x, y, z)
        if (previous === state) return true
        if (!previous.isAir && !BuriedBlocks.isInert(previous)) return false
        section.setBlockState(x, y, z, state)
        for (heightmap in column.heightmaps) heightmap.update(x, pos.y, z, state)
        column.changed.add(pos.asLong())
        BlockChangeHooks.onBlockChanged(level, pos, previous, state)
        if (column.isSeen) level.chunkSource.blockChanged(pos)
        return true
    }

    fun finish() {
        val light = level.chunkSource.lightEngine
        // A section has to be known to have blocks before they are checked, and to have none only after. The light thread may stop
        // for a while in between, and forgets the light of empty sections, so it could no longer take back what spread from them.
        updateSectionStatus(false)
        for (column in columns.values) {
            if (column.changed.isEmpty) continue
            val chunk = column.chunk
            chunk.skyLightSources.fillFrom(chunk)
            (light as BlockLightChecks).`vs$checkBlocks`(chunk.pos.x, chunk.pos.z, column.changed.toLongArray())
            chunk.isUnsaved = true
        }
        updateSectionStatus(true)
        columns.clear()
        column = null
    }

    private fun updateSectionStatus(empty: Boolean) {
        for (column in columns.values) {
            val chunk = column.chunk
            for (index in column.wasEmpty.indices) {
                if (column.wasEmpty[index] == empty || chunk.getSection(index).hasOnlyAir() != empty) continue
                level.chunkSource.lightEngine.updateSectionStatus(
                    SectionPos.of(chunk.pos, chunk.getSectionYFromSectionIndex(index)), empty
                )
            }
        }
    }

    private companion object {
        // Those that LevelChunk.setBlockState keeps
        val HEIGHTMAPS = listOf(
            Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
            Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.WORLD_SURFACE
        )
    }
}
