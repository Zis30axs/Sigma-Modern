package net.minecraft.client.renderer.fog;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Vector4f;

@OnlyIn(Dist.CLIENT)
public class FogData {
    public float environmentalStart;
    public float renderDistanceStart;
    public float environmentalEnd;
    public float renderDistanceEnd;
    /** Local rain exposure used by the optional atmospheric haze and environmental lighting. */
    public float ambienceRain;
    public float skyEnd;
    public float cloudEnd;
    public Vector4f color = new Vector4f();
}