package ca.spottedleaf.starlight.mixin.common.lightengine;

import ca.spottedleaf.starlight.common.chunk.EmitterRecheckChunk;
import ca.spottedleaf.starlight.common.config.SolixConfig;
import ca.spottedleaf.starlight.common.light.StarLightEngine;
import ca.spottedleaf.starlight.common.light.StarLightInterface;
import ca.spottedleaf.starlight.common.light.StarLightLightingProvider;
import ca.spottedleaf.starlight.common.thread.GlobalExecutors;
import ca.spottedleaf.starlight.common.util.CoordinateUtils;
import ca.spottedleaf.starlight.common.util.ThrowableUtil;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

@Mixin(ThreadedLevelLightEngine.class)
public abstract class ThreadedLevelLightEngineMixin extends LevelLightEngine implements StarLightLightingProvider {

    @Final
    @Shadow
    private ChunkMap chunkMap;

    @Final
    @Shadow
    private static Logger LOGGER;

    @Shadow
    public abstract void tryScheduleUpdate();

    public ThreadedLevelLightEngineMixin(final LightChunkGetter chunkProvider, final boolean hasBlockLight, final boolean hasSkyLight) {
        super(chunkProvider, hasBlockLight, hasSkyLight);
    }

    @Unique
    private final Long2IntOpenHashMap chunksBeingWorkedOn = new Long2IntOpenHashMap();

    @Unique
    private void queueTaskForSection(final int chunkX, final int chunkY, final int chunkZ,
                                     final Supplier<StarLightInterface.LightQueue.ChunkTasks> runnable) {
        // Solix (0.3.12) - a threaded light engine whose chunk getter has no server level (null for mods' stand-alone
        // engines, see LevelLightEngineMixin#construct) used to fail the cast or the ticket code below: queue the work
        // without a ticket, as for chunks that are not FULL yet
        if (!(this.getLightEngine().getWorld() instanceof ServerLevel world)) {
            runnable.get();
            this.tryScheduleUpdate();
            return;
        }

        final ChunkAccess center = this.getLightEngine().getAnyChunkNow(chunkX, chunkZ);
        if (center == null || !center.getStatus().isOrAfter(ChunkStatus.LIGHT)) {
            // do not accept updates in unlit chunks, unless we might be generating a chunk. thanks to the amazing
            // chunk scheduling, we could be lighting and generating a chunk at the same time
            return;
        }

        if (center.getStatus() != ChunkStatus.FULL) {
            // do not keep chunk loaded, we are probably in a gen thread
            // if we proceed to add a ticket the chunk will be loaded, which is not what we want (avoid cascading gen)
            runnable.get();
            this.tryScheduleUpdate(); // Solix (0.3.7) - see below
            return;
        }

        if (!world.getChunkSource().chunkMap.mainThreadExecutor.isSameThread()) {
            // ticket logic is not safe to run off-main, re-schedule
            world.getChunkSource().chunkMap.mainThreadExecutor.execute(() -> {
                this.queueTaskForSection(chunkX, chunkY, chunkZ, runnable);
            });
            return;
        }

        final long key = CoordinateUtils.getChunkKey(chunkX, chunkZ);

        final StarLightInterface.LightQueue.ChunkTasks updateFuture = runnable.get();

        // Solix (0.3.7) - ask for a scheduling pass now that work is queued. Vanilla only did this from ServerChunkCache's
        // task polling, which a server that is behind schedule skips (the throttle still applies; this is a mailbox tell)
        this.tryScheduleUpdate();

        if (updateFuture == null) {
            // not scheduled
            return;
        }

        if (updateFuture.isTicketAdded) {
            // ticket already added
            return;
        }
        updateFuture.isTicketAdded = true;

        final int references = this.chunksBeingWorkedOn.addTo(key, 1);
        if (references == 0) {
            final ChunkPos pos = new ChunkPos(chunkX, chunkZ);
            world.getChunkSource().addRegionTicket(StarLightInterface.CHUNK_WORK_TICKET, pos, 0, pos);
        }

        updateFuture.onComplete.thenAcceptAsync((final Void ignore) -> {
            final int newReferences = this.chunksBeingWorkedOn.get(key);
            if (newReferences == 1) {
                this.chunksBeingWorkedOn.remove(key);
                final ChunkPos pos = new ChunkPos(chunkX, chunkZ);
                world.getChunkSource().removeRegionTicket(StarLightInterface.CHUNK_WORK_TICKET, pos, 0, pos);
            } else {
                this.chunksBeingWorkedOn.put(key, newReferences - 1);
            }
        }, world.getChunkSource().chunkMap.mainThreadExecutor).whenComplete((final Void ignore, final Throwable thr) -> {
            if (thr != null) {
                LOGGER.error("Failed to remove ticket level for post chunk task " + new ChunkPos(chunkX, chunkZ), thr);
            }
        });
    }

    /**
     * @reason Redirect scheduling call away from the vanilla light engine, as well as enforce
     * that chunk neighbours are loaded before the processing can occur
     * @author Spottedleaf
     */
    @Overwrite
    public void checkBlock(final BlockPos pos) {
        final BlockPos posCopy = pos.immutable();
        this.queueTaskForSection(posCopy.getX() >> 4, posCopy.getY() >> 4, posCopy.getZ() >> 4, () -> {
            return this.getLightEngine().blockChange(posCopy);
        });
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void updateChunkStatus(final ChunkPos pos) {}

    /**
     * @reason Redirect to schedule for our own logic, as well as ensure 1 radius neighbours
     * are loaded
     * Note: Our scheduling logic will discard this call if the chunk is not lit, unloaded, or not at LIGHT stage yet.
     * @author Spottedleaf
     */
    @Overwrite
    public void updateSectionStatus(final SectionPos pos, final boolean notReady) {
        this.queueTaskForSection(pos.getX(), pos.getY(), pos.getZ(), () -> {
            return this.getLightEngine().sectionChange(pos, notReady);
        });
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void propagateLightSources(final ChunkPos pos) {
        // handled by light()
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void setLightEnabled(final ChunkPos pos, final boolean lightEnabled) {
        // light impl does not need to do this
    }

    /**
     * @reason Light data is now attached to chunks, and this means we need to hook into chunk loading logic
     * to load the data rather than rely on this call. This call also would mess with the vanilla light engine state.
     * @author Spottedleaf
     */
    @Overwrite
    public void queueSectionData(final LightLayer lightType, final SectionPos pos, final @Nullable DataLayer nibbles) {
        // load hooks inside ChunkSerializer
    }

    /**
     * @reason Avoid messing with the vanilla light engine state
     * @author Spottedleaf
     */
    @Overwrite
    public void retainData(final ChunkPos pos, final boolean retainData) {
        // light impl does not need to do this
    }

    /**
     * @reason Starlight does not have to do this
     * @author Spottedleaf
     */
    @Overwrite
    public CompletableFuture<ChunkAccess> initializeLight(final ChunkAccess chunk, final boolean lit) {
        return CompletableFuture.completedFuture(chunk);
    }

    /**
     * @reason Route to new logic to either light or just load the data
     * @author Spottedleaf
     */
    @Overwrite
    public CompletableFuture<ChunkAccess> lightChunk(final ChunkAccess chunk, final boolean lit) {
        final ChunkPos chunkPos = chunk.getPos();

        return CompletableFuture.supplyAsync(() -> {
            // Solix (0.3.7) - the light ticket is released even when lighting throws (e.g. a mod's light callback).
            // Before, a failure kept the ticket for good: the chunk stayed loaded and server stop could wait for it.
            // A failed chunk stays marked as not lit (the flag is only set after the light was computed), so it is
            // relit the next time it is loaded.
            try {
                final Boolean[] emptySections = StarLightEngine.getEmptySectionsForChunk(chunk);
                if (!lit) {
                    chunk.setLightCorrect(false);
                    this.getLightEngine().lightChunk(chunk, emptySections);
                    chunk.setLightCorrect(true);
                    // Solix (0.3.13) - block entities are still NBT at this stage; re-check their emitters at FULL.
                    // A chunk saved as full is loaded as an ImposterProtoChunk around a LevelChunk whose block
                    // entities are registered at FULL: mark the LevelChunk (ChunkEvent.Load fires for it). A new chunk
                    // is a ProtoChunk; LevelChunkMixin copies the mark. A full chunk relit by a mod (AE2 spatial IO)
                    // already has its block entities and is not marked.
                    if (SolixConfig.RECHECK_BLOCK_ENTITY_EMITTERS) {
                        if (chunk instanceof ImposterProtoChunk imposter) {
                            ((EmitterRecheckChunk)imposter.getWrapped()).solix$setNeedsEmitterRecheck(true);
                        } else if (chunk instanceof ProtoChunk) {
                            ((EmitterRecheckChunk)chunk).solix$setNeedsEmitterRecheck(true);
                        }
                    }
                } else {
                    this.getLightEngine().forceLoadInChunk(chunk, emptySections);
                    // can't really force the chunk to be edged checked, as we need neighbouring chunks - but we don't have
                    // them, so if it's not loaded then i guess we can't do edge checks. later loads of the chunk should
                    // catch what we miss here.
                    this.getLightEngine().checkChunkEdges(chunkPos.x, chunkPos.z);
                }
            } catch (final Throwable thr) {
                // Solix (0.3.9) - never fail the chunk's LIGHT future. ChunkHolder folds it into chunkToSave, and an
                // exceptional chunkToSave breaks the holder for the rest of the session: autosave's getNow throws, and
                // the unload callback never runs, so the holder stays in ChunkMap's pending unloads, ChunkMap#hasWork
                // stays true and server stop waits forever. Instead the chunk carries on unlit (readers and the
                // engines already handle that), is saved unlit and relit on its next load, as 0.3.7 intended.
                ThrowableUtil.rethrowIfFatal(thr);
                chunk.setLightCorrect(false);
                LOGGER.error("Solix: failed to light chunk " + chunkPos + ", it stays unlit until it is loaded again", thr);
            } finally {
                this.chunkMap.releaseLightTicket(chunkPos);
            }
            return chunk;
        }, (runnable) -> {
            this.getLightEngine().scheduleChunkLight(chunkPos, runnable);
            this.tryScheduleUpdate();
        }).whenComplete((final ChunkAccess c, final Throwable throwable) -> {
            if (throwable != null) {
                LOGGER.error("Failed to light chunk " + chunkPos, throwable);
            }
        });
    }

    // Solix start - ScalableLux scheduling throttle (9d6f8cb), written as a @Redirect because Forge 47 has no MixinExtras
    @Unique
    private final AtomicLong solix$lastLightUpdate = new AtomicLong(0L);

    /**
     * With the parallel scheduler, queued chunk work stays in the queue until a worker picks it up, so hasLightWork()
     * stays true while workers run. C2ME's threading.lighting module calls tryScheduleUpdate again after every light
     * thread task, which would then reschedule the light thread in a tight loop. Only allow a scheduling pass when new
     * work was queued, or at most every throttle_ms otherwise.
     */
    @Redirect(
            method = "tryScheduleUpdate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;hasLightWork()Z"
            )
    )
    private boolean solix$throttleScheduling(final LevelLightEngine instance) {
        final StarLightInterface engine = this.getLightEngine();
        // same as LevelLightEngine#hasLightWork (overwritten in LevelLightEngineMixin)
        if (!engine.hasUpdates()) {
            return false;
        }
        if (!GlobalExecutors.ENABLED || StarLightInterface.isParallelBroken() || engine.isQueueDirty()) {
            return true;
        }
        final long throttle = SolixConfig.THROTTLE_NANOS;
        if (throttle <= 0L) {
            return true;
        }
        final long lastUpdate = this.solix$lastLightUpdate.get();
        final long currentTime = System.nanoTime();
        if (currentTime - lastUpdate >= throttle) {
            return this.solix$lastLightUpdate.compareAndSet(lastUpdate, currentTime);
        }
        return false;
    }
    // Solix end
}
