package ca.spottedleaf.starlight.common.chunk;

/**
 * Solix (0.3.13): marks a chunk whose initial block light was computed on the server this session. Such a chunk's
 * block entities did not exist yet when it was lit (at the LIGHT stage they are still NBT), so emitters whose light
 * depends on their block entity are re-checked once the chunk is FULL. Transient: never saved.
 */
public interface EmitterRecheckChunk {

    public boolean solix$needsEmitterRecheck();

    public void solix$setNeedsEmitterRecheck(final boolean value);
}
