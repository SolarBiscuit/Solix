package ca.spottedleaf.starlight.common.chunk;

import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Solix (0.3.11) - stand-in for vanilla's per-chunk sky light sources.
 * <p>
 * Starlight finds sky light sources itself, so it used to set {@code ChunkAccess.skyLightSources} to null. The getter
 * is public and never null in vanilla, and mods that copy vanilla's block change code call it directly (Copycats+
 * calls {@code getSkyLightSources().update(...)} whenever a copycat's material changes), which crashed with a
 * NullPointerException. Chunks now get this object instead: it is never filled and never updated, so it costs nothing
 * per chunk and calling it is harmless.
 * <p>
 * One instance is shared per world height. Both methods that write to the object are overridden, so it never changes
 * after construction and can be shared across threads. The base constructor only reads the height and does not keep
 * the {@link LevelHeightAccessor}, so no level is kept alive by the cache.
 * <p>
 * {@link #getLowestSourceY} and {@link #getHighestLowestSourceY} are inherited and report "no obstruction in the
 * column". Only vanilla's sky light engine reads them, and Solix replaces it.
 */
public final class NoOpSkyLightSources extends ChunkSkyLightSources {

    private static final ConcurrentHashMap<Long, NoOpSkyLightSources> BY_HEIGHT = new ConcurrentHashMap<>();

    private NoOpSkyLightSources(final LevelHeightAccessor heightAccessor) {
        super(heightAccessor);
    }

    /**
     * @return the shared instance for this accessor's min build height and height
     */
    public static NoOpSkyLightSources forHeight(final LevelHeightAccessor heightAccessor) {
        final long key = ((long)heightAccessor.getMinBuildHeight() << 32) | (heightAccessor.getHeight() & 0xFFFFFFFFL);
        final NoOpSkyLightSources existing = BY_HEIGHT.get(key);
        if (existing != null) {
            return existing;
        }
        return BY_HEIGHT.computeIfAbsent(key, (final Long k) -> new NoOpSkyLightSources(heightAccessor));
    }

    @Override
    public void fillFrom(final ChunkAccess chunk) {}

    @Override
    public boolean update(final BlockGetter level, final int x, final int y, final int z) {
        return false;
    }
}
