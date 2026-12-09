package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.ClosedFileSystemException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.junit.jupiter.api.Test;

class LiteBlurCompatibilityTest {
    @Test
    void replacingOrHidingAnyDependencyKeepsTheSelectedEffectInControl() {
        var location = new PackLocationInfo("vanilla", Component.literal("Vanilla"), PackSource.DEFAULT, Optional.empty());
        var vanilla = new PathPackResources(location, Path.of("vanilla"));
        var other = new PathPackResources(location, Path.of("replacement"));
        var bundled = new Resource(vanilla, () -> fail("Only the source identity is needed"));
        var override = new Resource(other, () -> fail("Only the source identity is needed"));
        for (String effect : List.of("blur", "sigma_hud_blur")) {
            var compatibility = new LiteBlurCompatibility(effect);
            var entries = new HashMap<Identifier, Resource>();
            for (String path : List.of("post_effect/" + effect + ".json", "shaders/post/box_blur.fsh",
                    "shaders/include/globals.glsl", "shaders/core/screenquad.vsh", "shaders/core/blit_screen.fsh")) {
                entries.put(Identifier.withDefaultNamespace(path), bundled);
            }
            var provider = ResourceProvider.fromMap(entries);
            assertTrue(compatibility.usesBundledResources(provider, vanilla));
            for (var id : List.copyOf(entries.keySet())) {
                entries.put(id, override);
                assertFalse(compatibility.usesBundledResources(provider, vanilla), id.toString());
                entries.remove(id);
                assertFalse(compatibility.usesBundledResources(provider, vanilla), id.toString());
                entries.put(id, bundled);
            }
            assertFalse(compatibility.usesBundledResources(id -> { throw new ClosedFileSystemException(); }, vanilla));
            assertFalse(compatibility.supports(null));
        }
    }
}
