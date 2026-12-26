package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.LevelChunk
import org.valkyrienskies.mod.mixinducks.world.chunk.DeferredLightChunk
import org.valkyrienskies.mod.mixinducks.world.level.lighting.BlockLightChecks

/**
 * Lets a great many blocks be set without the light being worked out for each, which is most of what setting one takes. They are still
 * set the normal way, so that other mods see each of them. Sky light sources are worked out once per chunk, and the light
 * engine is handed a chunk's blocks at once.
 *
 * [include] has to be called before a block is set, and [finish] after all of them, whatever happens.
 */
internal class BulkLight(private val level: Level) {
    private class Column(val chunk: LevelChunk) {
        val wasEmpty = BooleanArray(chunk.sectionsCount) { chunk.getSection(it).hasOnlyAir() }
        val checks = LongArrayList()
    }

    private val columns = Long2ObjectLinkedOpenHashMap<Column>()
    private var last = ChunkPos.INVALID_CHUNK_POS

    fun include(pos: BlockPos) {
        val key = ChunkPos.asLong(pos)
        if (key == last) return
        last = key
        if (columns.containsKey(key)) return
        val column = Column(level.getChunk(pos.x shr 4, pos.z shr 4))
        val chunk = column.chunk as DeferredLightChunk
        check(chunk.`vs$getDeferredLightChecks`() == null) { "Light of chunk ${column.chunk.pos} is being deferred already" }
        chunk.`vs$setDeferredLightChecks`(column.checks)
        columns.put(key, column)
    }

    fun finish() {
        for (column in columns.values) (column.chunk as DeferredLightChunk).`vs$setDeferredLightChecks`(null)
        // A section has to be known to have blocks before they are checked, and to have none only after. The light thread may stop
        // for a while in between, and forgets the light of empty sections, so it could no longer take back what spread from them.
        updateSectionStatus(false)
        val light = level.chunkSource.lightEngine
        for (column in columns.values) {
            val checks = column.checks
            if (checks.isEmpty) continue
            val chunk = column.chunk
            chunk.skyLightSources.fillFrom(chunk)
            if (light is BlockLightChecks) {
                light.`vs$checkBlocks`(chunk.pos.x, chunk.pos.z, checks.toLongArray())
            } else {
                val pos = BlockPos.MutableBlockPos()
                for (i in checks.indices) light.checkBlock(pos.set(checks.getLong(i)))
            }
        }
        updateSectionStatus(true)
        columns.clear()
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
}
