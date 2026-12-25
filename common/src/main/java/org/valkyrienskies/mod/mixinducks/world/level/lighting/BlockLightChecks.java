package org.valkyrienskies.mod.mixinducks.world.level.lighting;

/** Implemented by ThreadedLevelLightEngine. */
public interface BlockLightChecks {
    /**
     * As checkBlock for each of the positions (BlockPos longs), all of them in this chunk, but as one task for the light thread
     * rather than one for each.
     */
    void vs$checkBlocks(int chunkX, int chunkZ, long[] positions);
}
