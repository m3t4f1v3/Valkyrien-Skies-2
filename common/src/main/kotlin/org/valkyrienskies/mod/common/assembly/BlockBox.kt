package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos

/** All positions from [min] to [max], in the order of [BlockPos.betweenClosed], without holding each of them. */
class BlockBox(private val min: BlockPos, private val max: BlockPos) : AbstractSet<BlockPos>() {
    override val size: Int = Math.multiplyExact(
        Math.multiplyExact(max.x - min.x + 1, max.y - min.y + 1), max.z - min.z + 1
    )

    override fun contains(element: BlockPos): Boolean =
        element.x in min.x..max.x && element.y in min.y..max.y && element.z in min.z..max.z

    override fun iterator(): Iterator<BlockPos> =
        BlockPos.betweenClosed(min, max).asSequence().map { it.immutable() }.iterator()
}
