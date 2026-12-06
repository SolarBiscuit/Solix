package ca.spottedleaf.starlight.common.light;

import ca.spottedleaf.starlight.common.blockstate.PositionalEmission;
import ca.spottedleaf.starlight.common.chunk.EmitterRecheckChunk;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraftforge.event.level.ChunkEvent;
import org.slf4j.Logger;
import java.util.ArrayList;
import java.util.List;

/**
 * Solix (0.3.13): re-checks the light of block-entity-dependent emitters once a freshly lit chunk is FULL.
 * <p>
 * A chunk's initial block light is computed at the LIGHT stage, when its block entities are still NBT (worldgen
 * structures, chunks loaded from disk without correct light, relit chunks). Emitters whose
 * {@code getLightEmission(state, level, pos)} reads their block entity (Create copycats with a glowing material, for
 * example) then see no block entity and emit their fallback, usually 0. Vanilla has the same gap.
 * <p>
 * Forge posts {@link ChunkEvent.Load} on the server thread right after
 * {@code LevelChunk#registerAllBlockEntitiesAfterLevelLoad()}, so the block entities exist here. Only block entities
 * whose block has position-aware emission are re-checked, and only in chunks lit this session, so the cost is a few
 * queued light checks per chunk at most. No emission value is cached (KubeJS changes them at runtime).
 */
public final class BlockEntityEmitterRecheck {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile boolean loggedFailure;

    public static void onChunkLoad(final ChunkEvent.Load event) {
        if (!(event.getChunk() instanceof LevelChunk chunk) || !(chunk.getLevel() instanceof ServerLevel level)) {
            return;
        }
        final EmitterRecheckChunk mark = (EmitterRecheckChunk)chunk;
        if (!mark.solix$needsEmitterRecheck()) {
            return;
        }
        mark.solix$setNeedsEmitterRecheck(false);

        try {
            final List<BlockPos> recheck = new ArrayList<>();
            for (final BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                if (blockEntity == null || blockEntity.isRemoved()) {
                    continue;
                }
                final BlockPos pos = blockEntity.getBlockPos();
                if (PositionalEmission.isPositionAware(chunk.getBlockState(pos))) {
                    recheck.add(pos.immutable());
                }
            }
            if (recheck.isEmpty()) {
                return;
            }
            final LevelLightEngine engine = level.getChunkSource().getLightEngine();
            for (final BlockPos pos : recheck) {
                engine.checkBlock(pos);
            }
        } catch (final RuntimeException ex) {
            // never break chunk loading over a light refinement; the chunk keeps its LIGHT-stage light
            if (!loggedFailure) {
                loggedFailure = true;
                LOGGER.warn("Solix: could not re-check block entity light emitters in chunk " + chunk.getPos()
                        + " (logged once)", ex);
            }
        }
    }

    private BlockEntityEmitterRecheck() {}
}
