package org.valkyrienskies.mod.common.assembly

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import org.valkyrienskies.mod.common.render.light.VsDynamicLight
import org.valkyrienskies.mod.mixin.accessors.network.protocol.game.ClientboundSectionBlocksUpdatePacketAccessor
import java.util.function.BiConsumer

/**
 * The client's counterpart of [BulkBlockWriter], for the old blocks of a huge ship, which all have to go in one frame.
 *
 * Only for chunks outside of the shipyard. Mixins of other mods into LevelChunk.setBlockState do not see these blocks.
 */
object ClientBulkBlocks {
    /**
     * As packet.runUpdates([one]), which sets one block, but works out what follows from the blocks once for the section. Blocks with a
     * block entity, before or after, still go to [one]. The client runs no code of the others when they come or go.
     */
    @JvmStatic
    fun apply(level: ClientLevel, packet: ClientboundSectionBlocksUpdatePacket, one: BiConsumer<BlockPos, BlockState>) {
        val at = (packet as ClientboundSectionBlocksUpdatePacketAccessor).sectionPos
        val chunk = level.chunkSource.getChunkNow(at.x(), at.z())
        if (chunk == null || level.isOutsideBuildHeight(at.minBlockY())) {
            packet.runUpdates(one)
            return
        }
        val section = chunk.getSection(chunk.getSectionIndexFromSectionY(at.y()))
        val wasEmpty = section.hasOnlyAir()
        val heightmaps = KEPT.map { chunk.getOrCreateHeightmapUnprimed(it) }
        val light = level.lightEngine
        val min = BlockPos.MutableBlockPos(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        val max = BlockPos.MutableBlockPos(Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)

        packet.runUpdates { pos, state ->
            val x = pos.x and 15
            val y = pos.y and 15
            val z = pos.z and 15
            val previous = section.getBlockState(x, y, z)
            if (previous.hasBlockEntity() || state.hasBlockEntity()) {
                one.accept(pos, state)
                // As ClientLevel.setServerVerifiedBlockState, for blocks the player has just changed
            } else if (!level.blockStatePredictionHandler.updateKnownServerState(pos, state) && previous !== state) {
                section.setBlockState(x, y, z, state)
                for (heightmap in heightmaps) heightmap.update(x, pos.y, z, state)
                light.checkBlock(pos)
                min.set(minOf(min.x, pos.x), minOf(min.y, pos.y), minOf(min.z, pos.z))
                max.set(maxOf(max.x, pos.x), maxOf(max.y, pos.y), maxOf(max.z, pos.z))
            }
        }

        if (min.x > max.x) return
        if (section.hasOnlyAir() != wasEmpty) light.updateSectionStatus(at, section.hasOnlyAir())
        chunk.skyLightSources.fillFrom(chunk)
        chunk.isUnsaved = true
        Minecraft.getInstance().levelRenderer.setBlocksDirty(min.x, min.y, min.z, max.x, max.y, max.z)
        VsDynamicLight.invalidateLightingRevision()
    }

    // Those that LevelChunk.setBlockState keeps
    private val KEPT = listOf(
        Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
        Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.WORLD_SURFACE
    )
}
