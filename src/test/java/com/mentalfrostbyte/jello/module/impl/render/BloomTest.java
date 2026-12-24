package com.mentalfrostbyte.jello.module.impl.render;

import static org.junit.jupiter.api.Assertions.*;

import com.mentalfrostbyte.jello.setting.NumberSetting;
import org.junit.jupiter.api.Test;

class BloomTest {
    @Test
    void bloomIsOptInAndUsesMakeUpIntensityAtTheSliderMidpoint() {
        Bloom bloom = new Bloom();
        assertFalse(bloom.isEnabledByDefault());
        NumberSetting strength = (NumberSetting)bloom.setting("Strength (%)").orElseThrow();
        assertEquals(50F, strength.get());
        assertEquals(1F, bloom.strength());
        strength.set(0F);
        assertEquals(0F, bloom.strength());
        strength.set(100F);
        assertEquals(2F, bloom.strength());
    }
}
