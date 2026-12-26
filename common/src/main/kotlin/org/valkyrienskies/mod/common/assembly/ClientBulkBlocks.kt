package org.valkyrienskies.mod.common.assembly

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import net.minecraft.world.level.block.state.BlockState
import org.valkyrienskies.mod.mixin.accessors.network.protocol.game.ClientboundSectionBlocksUpdatePacketAccessor
import java.util.function.BiConsumer

/** For the old blocks of a huge ship on the client, which all have to go in one frame. */
object ClientBulkBlocks {
    /**
     * As packet.runUpdates([one]), which sets one block, but works out their light and has the section drawn again once, not for each
     * block. LevelChunk.setBlockState still sets them, so that other mods see each of them there.
     */
    @JvmStatic
    fun apply(level: ClientLevel, packet: ClientboundSectionBlocksUpdatePacket, one: BiConsumer<BlockPos, BlockState>) {
        val at = (packet as ClientboundSectionBlocksUpdatePacketAccessor).sectionPos
        val chunk = level.chunkSource.getChunkNow(at.x(), at.z())
        if (chunk == null || level.isOutsideBuildHeight(at.minBlockY())) {
            packet.runUpdates(one)
            return
        }
        val min = BlockPos.MutableBlockPos(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        val max = BlockPos.MutableBlockPos(Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)
        val light = BulkLight(level)
        try {
            light.include(at.origin())
            packet.runUpdates { pos, state ->
                // As ClientLevel.setServerVerifiedBlockState, for blocks the player has just changed
                if (!level.blockStatePredictionHandler.updateKnownServerState(pos, state) &&
                    chunk.setBlockState(pos.immutable(), state, false) != null
                ) {
                    min.set(minOf(min.x, pos.x), minOf(min.y, pos.y), minOf(min.z, pos.z))
                    max.set(maxOf(max.x, pos.x), maxOf(max.y, pos.y), maxOf(max.z, pos.z))
                }
            }
        } finally {
            light.finish()
        }
        if (min.x > max.x) return
        Minecraft.getInstance().levelRenderer.setBlocksDirty(min.x, min.y, min.z, max.x, max.y, max.z)
    }
}
