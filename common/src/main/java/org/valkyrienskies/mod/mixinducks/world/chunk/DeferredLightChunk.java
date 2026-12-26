package org.valkyrienskies.mod.mixinducks.world.chunk;

import it.unimi.dsi.fastutil.longs.LongArrayList;

/** Implemented by LevelChunk. */
public interface DeferredLightChunk {
    /**
     * While this is not null, setBlockState does everything but tell of light: the positions it would have the light engine
     * check go into the list (BlockPos longs), and what follows from sections and sky light sources is left to the caller.
     */
    void vs$setDeferredLightChecks(LongArrayList checks);

    LongArrayList vs$getDeferredLightChecks();
}
