package ca.spottedleaf.starlight.mixin.common.lightengine;

import ca.spottedleaf.starlight.common.chunk.ExtendedChunk;
import ca.spottedleaf.starlight.common.light.SWMRNibbleArray;
import ca.spottedleaf.starlight.common.light.StarLightEngine;
import ca.spottedleaf.starlight.common.light.StarLightInterface;
import ca.spottedleaf.starlight.common.light.StarLightLightingProvider;
import ca.spottedleaf.starlight.common.util.CoordinateUtils;
import ca.spottedleaf.starlight.common.util.WorldUtil;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.lighting.LightEventListener;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLightEngine.class)
public abstract class LevelLightEngineMixin implements LightEventListener, StarLightLightingProvider {

    @Shadow
    @Nullable
    private LightEngine<?, ?> blockEngine;

    @Shadow
    @Nullable
    private LightEngine<?, ?> skyEngine;

    @Unique
    protected StarLightInterface lightEngine;

    @Override
    public final StarLightInterface getLightEngine() {
        return this.lightEngine;
    }

    /**
     *
     * TODO since this is a constructor inject, check on update for new constructors
     */
    @Inject(
            method = "<init>", at = @At("TAIL")
    )
    public void construct(final LightChunkGetter chunkProvider, final boolean hasBlockLight, final boolean hasSkyLight,
                          final CallbackInfo ci) {
        // avoid ClassCastException in cases where custom LightChunkGetters do not return a Level from getLevel()
        // Solix (0.3.2) - and tolerate a null LightChunkGetter from mods creating stand-alone light engines
        if (chunkProvider != null && chunkProvider.getLevel() instanceof Level) {
            this.lightEngine = new StarLightInterface(chunkProvider, hasSkyLight, hasBlockLight, (LevelLightEngine)(Object)this);
        } else {
            this.lightEngine = new StarLightInterface(null, hasSkyLight, hasBlockLight, (LevelLightEngine)(Object)this);
        }
        // intentionally destroy mods hooking into old light engine state
        this.blockEngine = null;
        this.skyEngine = null;
    }

    /**
     * @reason Route to new light engine
     * @author Spottedleaf
     */
    @Overwrite
    public void checkBlock(final BlockPos pos) {
        this.lightEngine.blockChange(pos.immutable());
    }

    /**
     * @reason Route to new light engine
     * @author Spottedleaf
     */
    @Overwrite
    public boolean hasLightWork() {
        // route to new light engine
        return this.lightEngine.hasUpdates();
    }

    /**
     * @reason Hook into new light engine for light updates
     * @author Spottedleaf
     */
    @Overwrite
    public int runLightUpdates() {
        // replace impl
        final boolean hadUpdates = this.hasLightWork();
        this.lightEngine.propagateChanges();
        return hadUpdates ? 1 : 0;
    }

    /**
     * @reason New light engine hook for handling empty section changes
     * @author Spottedleaf
     */
    @Overwrite
    public void updateSectionStatus(final SectionPos pos, final boolean notReady) {
        this.lightEngine.sectionChange(pos, notReady);
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void setLightEnabled(final ChunkPos pos, final boolean lightEnabled) {
        // not invoked by the client - Spottedleaf
        // surely not - ishland
        // Solix start - from ScalableLux 1f1f5cf: store state for lightOnInSection(), the client uses it to cull chunks
        final long key = pos.toLong();
        synchronized (this.solix$lightingEnabledChunks) {
            if (lightEnabled) {
                this.solix$lightingEnabledChunks.add(key);
            } else {
                this.solix$lightingEnabledChunks.remove(key);
            }
        }
        // Solix end
    }

    @Unique
    protected final LongOpenHashSet solix$lightingEnabledChunks = new LongOpenHashSet();

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void propagateLightSources(ChunkPos param0) {
        // not invoked by the client
    }

    /**
     * @reason Replace light views with our own that hook into the new light engine instead of vanilla's
     * @author Spottedleaf
     */
    @Overwrite
    public LayerLightEventListener getLayerListener(final LightLayer lightType) {
        return lightType == LightLayer.BLOCK ? this.lightEngine.getBlockReader() : this.lightEngine.getSkyReader();
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void queueSectionData(final LightLayer lightType, final SectionPos pos, @Nullable final DataLayer nibble) {
        // do not allow modification of data from the non-chunk load hooks
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public String getDebugData(final LightLayer lightType, final SectionPos pos) {
        // TODO would be nice to make use of this
        return "n/a";
    }

    /**
     * @reason Route to new light engine (vanilla's engines are null with Starlight, so this always returned EMPTY,
     * which made Voxy skip every chunk). From ScalableLux 77b85a8.
     * @author ishland
     */
    @Overwrite
    public LayerLightSectionStorage.SectionType getDebugSectionType(final LightLayer lightLayer, final SectionPos sectionPos) {
        if (lightLayer == LightLayer.BLOCK) {
            return this.lightEngine.hasSectionBlockLight(sectionPos) ? LayerLightSectionStorage.SectionType.LIGHT_AND_DATA : LayerLightSectionStorage.SectionType.EMPTY;
        } else {
            return this.lightEngine.hasSectionSkyLight(sectionPos) ? LayerLightSectionStorage.SectionType.LIGHT_AND_DATA : LayerLightSectionStorage.SectionType.EMPTY;
        }
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void retainData(final ChunkPos pos, final boolean retainData) {
        // not used by new light impl
    }

    /**
     * @reason Need to use our own hooks for retrieving light data
     * @author Spottedleaf
     */
    @Overwrite
    public int getRawBrightness(final BlockPos pos, final int ambientDarkness) {
        // need to use new light hooks for this
        return this.lightEngine.getRawBrightness(pos, ambientDarkness);
    }

    /**
     * @reason Need to use our own hooks for checking this state
     * @author Spottedleaf
     */
    @Overwrite
    public boolean lightOnInSection(final SectionPos pos) {
        final long key = CoordinateUtils.getChunkKey(pos.getX(), pos.getZ());
        // Solix - from ScalableLux 1f1f5cf: also true for chunks the client enabled light for
        final boolean enabled;
        synchronized (this.solix$lightingEnabledChunks) {
            enabled = this.solix$lightingEnabledChunks.contains(key);
        }
        return enabled || (!this.lightEngine.hasBlockLight() || this.blockLightMap.get(key) != null) && (!this.lightEngine.hasSkyLight() || this.skyLightMap.get(key) != null);
    }

    @Unique
    protected final Long2ObjectOpenHashMap<SWMRNibbleArray[]> blockLightMap = new Long2ObjectOpenHashMap<>();

    @Unique
    protected final Long2ObjectOpenHashMap<SWMRNibbleArray[]> skyLightMap = new Long2ObjectOpenHashMap<>();

    @Override
    public void clientUpdateLight(final LightLayer lightType, final SectionPos pos,
                                  final DataLayer nibble, final boolean trustEdges) {
        this.solix$clientUpdateLight(lightType, pos, SWMRNibbleArray.fromVanilla(nibble));
    }

    // Solix (0.3.3) - for the packet handler: its DataLayer is a fresh copy nothing else keeps, so adopt it
    @Override
    public void clientUpdateLightOwned(final LightLayer lightType, final SectionPos pos, final DataLayer nibble) {
        this.solix$clientUpdateLight(lightType, pos, SWMRNibbleArray.fromVanillaOwned(nibble));
    }

    @Unique
    private void solix$clientUpdateLight(final LightLayer lightType, final SectionPos pos, final SWMRNibbleArray newNibble) {
        if (((Object)this).getClass() != LevelLightEngine.class) {
            throw new IllegalStateException("This hook is for the CLIENT ONLY");
        }
        // Solix start (0.3.12) - a client light engine without a level (a mod's stand-alone engine, see construct) has no
        // light sections to store into, and a section outside the level's light range has no slot: ignore both instead
        // of throwing from the packet handler
        final net.minecraft.world.level.Level world = this.lightEngine.getWorld();
        if (world == null || pos.getY() < WorldUtil.getMinLightSection(world) || pos.getY() > WorldUtil.getMaxLightSection(world)) {
            return;
        }
        // Solix end (0.3.12)
        // data storage changed with new light impl
        final ChunkAccess chunk = this.getLightEngine().getAnyChunkNow(pos.getX(), pos.getZ());
        switch (lightType) {
            case BLOCK: {
                final SWMRNibbleArray[] blockNibbles = this.blockLightMap.computeIfAbsent(CoordinateUtils.getChunkKey(pos), (final long keyInMap) -> {
                    return StarLightEngine.getFilledEmptyLight(this.lightEngine.getWorld());
                });

                blockNibbles[pos.getY() - WorldUtil.getMinLightSection(this.lightEngine.getWorld())] = newNibble;

                if (chunk != null) {
                    ((ExtendedChunk)chunk).setBlockNibbles(blockNibbles);
                    this.lightEngine.getLightAccess().onLightUpdate(LightLayer.BLOCK, pos);
                }
                break;
            }
            case SKY: {
                final SWMRNibbleArray[] skyNibbles = this.skyLightMap.computeIfAbsent(CoordinateUtils.getChunkKey(pos), (final long keyInMap) -> {
                    return StarLightEngine.getFilledEmptyLight(this.lightEngine.getWorld());
                });

                skyNibbles[pos.getY() - WorldUtil.getMinLightSection(this.lightEngine.getWorld())] = newNibble;

                if (chunk != null) {
                    ((ExtendedChunk)chunk).setSkyNibbles(skyNibbles);
                    this.lightEngine.getLightAccess().onLightUpdate(LightLayer.SKY, pos);
                }
                break;
            }
        }
    }

    @Override
    public void clientRemoveLightData(final ChunkPos chunkPos) {
        if (((Object)this).getClass() != LevelLightEngine.class) {
            throw new IllegalStateException("This hook is for the CLIENT ONLY");
        }
        this.blockLightMap.remove(CoordinateUtils.getChunkKey(chunkPos));
        this.skyLightMap.remove(CoordinateUtils.getChunkKey(chunkPos));
        // Solix (0.3.2) - vanilla's queueLightRemoval (replaced by this) also disabled light for the chunk
        synchronized (this.solix$lightingEnabledChunks) {
            this.solix$lightingEnabledChunks.remove(CoordinateUtils.getChunkKey(chunkPos));
        }
    }

    @Override
    public void clientChunkLoad(final ChunkPos pos, final LevelChunk chunk) {
        if (((Object)this).getClass() != LevelLightEngine.class) {
            throw new IllegalStateException("This hook is for the CLIENT ONLY");
        }
        if (this.lightEngine.getWorld() == null || chunk == null) {
            return; // Solix (0.3.12) - no level to size the light arrays for, or no chunk to attach them to
        }
        final long key = CoordinateUtils.getChunkKey(pos);
        SWMRNibbleArray[] blockNibbles = this.blockLightMap.get(key);
        SWMRNibbleArray[] skyNibbles = this.skyLightMap.get(key);
        // Solix start (0.3.4) - this runs right after the chunk packet's light was applied (cached light was dropped
        // first): no entry means the packet has no light for that layer at all (e.g. an all-air chunk). The client may
        // reuse the LevelChunk object of a chunk it already had, so install empty light instead of keeping the old one
        if (blockNibbles == null) {
            this.blockLightMap.put(key, blockNibbles = StarLightEngine.getFilledEmptyLight(this.lightEngine.getWorld()));
        }
        if (skyNibbles == null) {
            this.skyLightMap.put(key, skyNibbles = StarLightEngine.getFilledEmptyLight(this.lightEngine.getWorld()));
        }
        // Solix end
        ((ExtendedChunk)chunk).setBlockNibbles(blockNibbles);
        ((ExtendedChunk)chunk).setSkyNibbles(skyNibbles);
    }
}
