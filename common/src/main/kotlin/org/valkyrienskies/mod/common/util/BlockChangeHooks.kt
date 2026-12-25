package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.distant.DistantShipServer
import org.valkyrienskies.mod.common.fluid.VanillaFluidFlowWindProvider
import org.valkyrienskies.mod.common.fluid.RetainedFluidBlockInteractions

object BlockChangeHooks {
    /** All that has to know of a block that changed in a chunk, on the game thread. [pos] may be reused afterwards. */
    @JvmStatic
    fun onBlockChanged(level: Level, pos: BlockPos, previous: BlockState, current: BlockState) {
        BlockStateInfo.onSetBlock(level, pos, previous, current)
        VanillaFluidFlowWindProvider.markDirty(level, pos, previous, current)
        RetainedFluidBlockInteractions.onBlockChanged(level, pos, previous, current)
        DistantShipServer.onBlockChanged(level, pos)
    }
}
