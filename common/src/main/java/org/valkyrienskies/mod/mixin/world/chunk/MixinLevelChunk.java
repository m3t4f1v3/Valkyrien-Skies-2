package org.valkyrienskies.mod.mixin.world.chunk;

import org.valkyrienskies.mod.common.fluid.FractionalFluidSources;
import org.valkyrienskies.mod.common.fluid.RetainedFluidBlockInteractions;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunk.PostLoadProcessor;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.BlockStateInfo;
import org.valkyrienskies.mod.common.VS2ChunkAllocator;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.distant.DistantShipServer;
import org.valkyrienskies.mod.common.fluid.VanillaFluidFlowWindProvider;
import org.valkyrienskies.mod.common.util.ShipChunkTransfer;
import org.valkyrienskies.mod.common.util.VSLevelChunk;
import org.valkyrienskies.mod.mixinducks.world.chunk.DeferredLightChunk;

@Mixin(LevelChunk.class)
public abstract class MixinLevelChunk extends ChunkAccess implements VSLevelChunk, DeferredLightChunk {
    @Unique
    private static final Set<Heightmap.Types> ALL_HEIGHT_MAP_TYPES = new HashSet<>(Arrays.asList((Heightmap.Types.values())));

    @Shadow
    @Final
    Level level;

    @Shadow
    @Mutable
    private LevelChunkTicks<Block> blockTicks;
    @Shadow
    @Mutable
    private LevelChunkTicks<Fluid> fluidTicks;

    /**
     * Allow block entity ticking in shipyard chunks that were loaded only to FULL status.
     *
     * MC's isTicking checks getFullStatus().isOrAfter(BLOCK_TICKING), which requires
     * level ≤ 32. Ship chunks use level 33 (FULL) to minimize neighbor loading.
     * Without this, furnaces/hoppers/etc won't tick on ships.
     *
     * Note: On Forge 1.20.1 the ticking gate is shouldTickBlocksAt in MixinServerLevel,
     * so this may not be invoked. Kept as a safety net for other code paths.
     */
    @Inject(method = "isTicking", at = @At("HEAD"), cancellable = true)
    private void vs$allowShipyardBlockEntityTicking(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(
                pos.getX() >> 4, pos.getZ() >> 4)) {
            cir.setReturnValue(true);
        }
    }

    /**
     * Report FULL-only shipyard chunks as ENTITY_TICKING status so that Level.markAndNotifyBlock()
     * calls sendBlockUpdated(), which triggers ServerChunkCache.blockChanged() and
     * ultimately ChunkHolder.broadcastChanges() to send block update packets to clients.
     *
     * Without this, ship chunks at level 33 (FULL status) fail the
     * getFullStatus().isOrAfter(ENTITY_TICKING) check and block updates are silently dropped.
     */
    @Inject(method = "getFullStatus", at = @At("HEAD"), cancellable = true)
    private void vs$upgradeShipyardChunkStatus(CallbackInfoReturnable<FullChunkStatus> cir) {
        if (VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(
                this.chunkPos.x, this.chunkPos.z)) {
            cir.setReturnValue(FullChunkStatus.ENTITY_TICKING);
        }
    }

    // Dummy constructor
    public MixinLevelChunk(final Ship ship) {
        super(null, null, null, null, 0, null, null);
        throw new IllegalStateException("This should never be called!");
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    public void postSetBlockState(final BlockPos pos, final BlockState state, final boolean moved,
        final CallbackInfoReturnable<BlockState> cir) {
        final BlockState prevState = cir.getReturnValue();
        if (prevState == null) {
            return;
        }
        // This function is getting invoked by non-game threads for some reason. So use executeOrSchedule() to schedule
        // onSetBlock() to be run on the next tick when this function is invoked by a non-game thread.
        // See https://github.com/ValkyrienSkies/Valkyrien-Skies-2/issues/913 for more info.
        VSGameUtilsKt.executeOrSchedule(level, () -> {
            BlockStateInfo.INSTANCE.onSetBlock(level, pos, prevState, state);
            VanillaFluidFlowWindProvider.INSTANCE.markDirty(level, pos, prevState, state);
            RetainedFluidBlockInteractions.onBlockChanged(level, pos, prevState, state);
            DistantShipServer.onBlockChanged(level, pos);
        });
        // VS benchmark patch (air pockets removed): per-block fluid snapshot updates are no longer needed.
    }

    @Unique
    private LongArrayList vs$deferredLightChecks;

    @Override
    public void vs$setDeferredLightChecks(final LongArrayList checks) {
        vs$deferredLightChecks = checks;
    }

    @Override
    public LongArrayList vs$getDeferredLightChecks() {
        return vs$deferredLightChecks;
    }

    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;updateSectionStatus(Lnet/minecraft/core/BlockPos;Z)V"
        )
    )
    private void vs$deferSectionStatus(final LevelLightEngine light, final BlockPos pos, final boolean empty,
        final Operation<Void> original) {
        if (vs$deferredLightChecks == null) original.call(light, pos, empty);
    }

    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/lighting/ChunkSkyLightSources;update(Lnet/minecraft/world/level/BlockGetter;III)Z"
        )
    )
    private boolean vs$deferSkyLightSources(final ChunkSkyLightSources sources, final BlockGetter chunk, final int x,
        final int y, final int z, final Operation<Boolean> original) {
        return vs$deferredLightChecks == null && original.call(sources, chunk, x, y, z);
    }

    @WrapOperation(
        method = "setBlockState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;checkBlock(Lnet/minecraft/core/BlockPos;)V"
        )
    )
    private void vs$deferLightCheck(final LevelLightEngine light, final BlockPos pos, final Operation<Void> original) {
        if (vs$deferredLightChecks == null) {
            original.call(light, pos);
        } else {
            vs$deferredLightChecks.add(pos.asLong());
        }
    }

    @Shadow
    public abstract void clearAllBlockEntities();

    @Shadow
    public abstract void registerTickContainerInLevel(ServerLevel serverLevel);

    @Shadow
    public abstract void unregisterTickContainerFromLevel(ServerLevel serverLevel);

    @Override
    public void clearChunk() {
        clearAllBlockEntities();
        pendingBlockEntities.clear();
        unregisterTickContainerFromLevel((ServerLevel) level);
        blockTicks = new LevelChunkTicks<>();
        fluidTicks = new LevelChunkTicks<>();
        Arrays.fill(postProcessing, null);

        // Set terrain to empty
        heightmaps.clear();
        Arrays.fill(sections, null);
        final Registry<Biome> registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (int i = 0; i < sections.length; ++i) {
            if (sections[i] != null) continue;
            //new LevelChunkSection(registry);
            sections[i] = new LevelChunkSection(registry);
        }
        this.setLightCorrect(false);

        registerTickContainerInLevel((ServerLevel) level);
        this.unsaved = true;
        if (level instanceof ServerLevel serverLevel) {
            final FractionalFluidSources sources =
                FractionalFluidSources.Companion.forLevel(serverLevel);
            if (sources != null) sources.clearChunk(VSGameUtilsKt.getDimensionId(serverLevel), chunkPos.x, chunkPos.z);
        }
    }

    @Override
    public void copyChunkFromOtherDimension(@NotNull final VSLevelChunk srcChunkVS) {
        final ServerLevel destination = (ServerLevel) level;
        final ProtoChunk protoChunk = ShipChunkTransfer.copyAsProtoChunk((LevelChunk) srcChunkVS, destination);

        clearAllBlockEntities();
        pendingBlockEntities.clear();
        unregisterTickContainerFromLevel(destination);
        heightmaps.clear();
        this.blockTicks = protoChunk.unpackBlockTicks();
        this.fluidTicks = protoChunk.unpackFluidTicks();
        blockTicks.unpack(destination.getGameTime());
        fluidTicks.unpack(destination.getGameTime());

        for (int i = 0; i < sections.length; i++) {
            sections[i] = protoChunk.getSection(i);
        }
        final Registry<Biome> registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (int i = 0; i < sections.length; ++i) {
            if (sections[i] != null) continue;
            sections[i] = new LevelChunkSection(registry);
        }

        this.blendingData = protoChunk.getBlendingData();

        for (final BlockEntity blockEntity : protoChunk.getBlockEntities().values()) {
            this.setBlockEntity(blockEntity);
        }
        this.pendingBlockEntities.putAll(protoChunk.getBlockEntityNbts());
        for (int i = 0; i < protoChunk.getPostProcessing().length; ++i) {
            this.postProcessing[i] = protoChunk.getPostProcessing()[i];
        }
        this.setAllStarts(protoChunk.getAllStarts());
        this.setAllReferences(protoChunk.getAllReferences());

        // Recompute height maps instead of getting them from protoChunk (This fixes crashes from missing height maps)
        Heightmap.primeHeightmaps(this, ALL_HEIGHT_MAP_TYPES);
        this.setLightCorrect(false);

        registerTickContainerInLevel((ServerLevel) level);

        this.unsaved = true;
    }
}
