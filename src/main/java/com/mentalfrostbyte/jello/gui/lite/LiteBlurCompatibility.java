package com.mentalfrostbyte.jello.gui.lite;

import java.io.UncheckedIOException;
import java.lang.ref.WeakReference;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.jspecify.annotations.Nullable;

/** The fast blur can replace a loaded chain only while all of its shader inputs are the bundled versions. */
public final class LiteBlurCompatibility {
    private final List<Identifier> required;
    private WeakReference<PostChain> checked = new WeakReference<>(null);
    private boolean compatible;

    public LiteBlurCompatibility(String effectName) {
        required = List.of(Identifier.withDefaultNamespace("post_effect/" + effectName + ".json"),
                Identifier.withDefaultNamespace("shaders/post/box_blur.fsh"),
                Identifier.withDefaultNamespace("shaders/include/globals.glsl"),
                Identifier.withDefaultNamespace("shaders/core/screenquad.vsh"),
                Identifier.withDefaultNamespace("shaders/core/blit_screen.fsh"));
    }

    public boolean supports(@Nullable PostChain chain) {
        if (chain == null) return false;
        if (!checked.refersTo(chain)) {
            var mc = Minecraft.getInstance();
            compatible = mc != null && usesBundledResources(mc.getResourceManager(), mc.getVanillaPackResources());
            checked = new WeakReference<>(chain);
        }
        return compatible;
    }

    boolean usesBundledResources(ResourceProvider resources, PackResources vanilla) {
        try {
            for (var id : required) {
                var active = resources.getResource(id);
                if (active.isEmpty() || active.get().source() != vanilla) return false;
            }
            return true;
        } catch (IllegalStateException | UncheckedIOException unavailable) {
            // A closing pack filesystem or ZIP cannot establish the provenance of this chain.
            return false;
        }
    }
}
