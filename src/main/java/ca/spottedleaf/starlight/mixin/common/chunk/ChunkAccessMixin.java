package ca.spottedleaf.starlight.mixin.common.chunk;

import ca.spottedleaf.starlight.common.chunk.EmitterRecheckChunk;
import ca.spottedleaf.starlight.common.chunk.ExtendedChunk;
import ca.spottedleaf.starlight.common.chunk.NoOpSkyLightSources;
import ca.spottedleaf.starlight.common.light.SWMRNibbleArray;
import ca.spottedleaf.starlight.common.light.StarLightEngine;
import net.minecraft.core.Registry;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkAccess.class)
public abstract class ChunkAccessMixin implements ExtendedChunk, EmitterRecheckChunk {

    @Shadow
    protected ChunkSkyLightSources skyLightSources;

    // Solix (0.3.13) - see EmitterRecheckChunk
    @Unique
    private volatile boolean solix$needsEmitterRecheck;

    @Override
    public boolean solix$needsEmitterRecheck() {
        return this.solix$needsEmitterRecheck;
    }

    @Override
    public void solix$setNeedsEmitterRecheck(final boolean value) {
        this.solix$needsEmitterRecheck = value;
    }


    @Unique
    private volatile SWMRNibbleArray[] blockNibbles;

    @Unique
    private volatile SWMRNibbleArray[] skyNibbles;

    @Unique
    private volatile boolean[] skyEmptinessMap;

    @Unique
    private volatile boolean[] blockEmptinessMap;

    @Override
    public SWMRNibbleArray[] getBlockNibbles() {
        return this.blockNibbles;
    }

    @Override
    public void setBlockNibbles(final SWMRNibbleArray[] nibbles) {
        this.blockNibbles = nibbles;
    }

    @Override
    public SWMRNibbleArray[] getSkyNibbles() {
        return this.skyNibbles;
    }

    @Override
    public void setSkyNibbles(final SWMRNibbleArray[] nibbles) {
        this.skyNibbles = nibbles;
    }

    @Override
    public boolean[] getSkyEmptinessMap() {
        return this.skyEmptinessMap;
    }

    @Override
    public void setSkyEmptinessMap(final boolean[] emptinessMap) {
        this.skyEmptinessMap = emptinessMap;
    }

    @Override
    public boolean[] getBlockEmptinessMap() {
        return this.blockEmptinessMap;
    }

    @Override
    public void setBlockEmptinessMap(final boolean[] emptinessMap) {
        this.blockEmptinessMap = emptinessMap;
    }

    /**
     * @reason Remove unused skylight sources, and initialise nibble arrays.
     * Solix (0.3.11) - the sources are replaced by a shared no-op instance instead of null: the getter is public and
     * mods call it directly (Copycats+ crashed with a NullPointerException), see {@link NoOpSkyLightSources}.
     * @author Spottedleaf
     */
    @Inject(
            method = "<init>",
            at = @At(
                    value = "RETURN"
            )
    )
    private void nullSources(ChunkPos chunkPos, UpgradeData upgradeData, LevelHeightAccessor levelHeightAccessor,
                             Registry registry, long l, LevelChunkSection[] levelChunkSections, BlendingData blendingData,
                             CallbackInfo ci) {
        this.skyLightSources = NoOpSkyLightSources.forHeight(levelHeightAccessor);
        if (!((Object)this instanceof ImposterProtoChunk)) {
            this.setBlockNibbles(StarLightEngine.getFilledEmptyLight(levelHeightAccessor));
            this.setSkyNibbles(StarLightEngine.getFilledEmptyLight(levelHeightAccessor));
        }
    }

    /**
     * @reason Remove unused skylight sources
     * @author Spottedleaf
     */
    @Redirect(
            method = "initializeLightSources",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/lighting/ChunkSkyLightSources;fillFrom(Lnet/minecraft/world/level/chunk/ChunkAccess;)V"
            )
    )
    private void skipInit(final ChunkSkyLightSources instance, final ChunkAccess chunkAccess) {}

    /**
     * Solix (0.3.12) - the getter is public and mods call it directly (Copycats+ after every copycat material change,
     * see {@link NoOpSkyLightSources}). The constructor hook above sets the shared stand-in, but a chunk a mod builds
     * without running the ChunkAccess constructor (or one whose field another mod clears) would still return null:
     * hand out the stand-in instead of letting the caller crash.
     */
    @Inject(
            method = "getSkyLightSources",
            at = @At("RETURN"),
            cancellable = true
    )
    private void solix$neverNullSkyLightSources(final CallbackInfoReturnable<ChunkSkyLightSources> cir) {
        if (cir.getReturnValue() == null) {
            cir.setReturnValue(NoOpSkyLightSources.forHeight((LevelHeightAccessor)(Object)this));
        }
    }
}
