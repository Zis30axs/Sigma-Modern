package net.caffeinemc.mods.sodium.client.world.cloned;

import net.minecraft.core.SectionPos;
import net.minecraft.util.BitStorage;
import org.jspecify.annotations.Nullable;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.List;

public class ChunkRenderContext {
    private final SectionPos origin;
    private final ClonedChunkSection[] sections;
    private final BoundingBox volume;
    private final List<?> renderers;
    private final @Nullable BitStorage rainHeights;

    public ChunkRenderContext(SectionPos origin, ClonedChunkSection[] sections, BoundingBox volume, List<?> renderers, @Nullable BitStorage rainHeights) {
        this.origin = origin;
        this.sections = sections;
        this.volume = volume;
        this.renderers = renderers;
        this.rainHeights = rainHeights;
    }

    public ClonedChunkSection[] getSections() {
        return this.sections;
    }

    public SectionPos getOrigin() {
        return this.origin;
    }

    public BoundingBox getVolume() {
        return this.volume;
    }

    public @Nullable BitStorage getRainHeights() {
        return this.rainHeights;
    }

    public List<?> getRenderers() {
        return this.renderers;
    }
}
