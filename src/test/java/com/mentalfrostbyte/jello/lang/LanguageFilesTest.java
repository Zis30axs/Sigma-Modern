package com.mentalfrostbyte.jello.lang;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

/** The files bundled with the client: every language has its strings and its flag, and English has every key. */
class LanguageFilesTest {

    /** Named presets, servers and products whose Chinese display keeps the original name. */
    private static final Set<String> ORIGINAL_OPTION_NAMES = Set.of(
            "Aac", "Astra", "BlocksMC", "Cheatbreaker", "Claude1", "Claude2", "Claude3", "Cubecraft",
            "Geyser", "Grim", "Hypixel", "Intave", "Lunar", "Ncp", "NoCheatPlus", "Sigma", "Sol", "SouthSide");

    private static Map<String, String> read(final ClientLanguage language) throws IOException {
        try (InputStream stream = LanguageFilesTest.class.getResourceAsStream(language.langResource())) {
            assertNotNull(stream, language.langResource() + " is missing");
            return Translations.parse(new InputStreamReader(stream, StandardCharsets.UTF_8), language.langResource());
        }
    }

    @Test
    void englishNamesEveryCategoryAndEveryLanguage() throws IOException {
        Map<String, String> english = read(ClientLanguage.SOURCE);
        for (ModuleCategory category : ModuleCategory.values()) {
            assertTrue(english.containsKey("category." + category.name().toLowerCase(Locale.ROOT)), category.name());
        }
        for (ClientLanguage language : ClientLanguage.values()) {
            assertTrue(english.containsKey(language.nameKey()), language.nameKey());
        }
    }

    @Test
    void simplifiedChineseCoversAllRegisteredModuleTextAndChoices() throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var modules = new ModuleManager();
        modules.registerAll();
        assertFalse(modules.all().isEmpty());
        var chinese = read(ClientLanguage.ZH_CN);
        var missing = new TreeSet<String>();
        for (var module : modules.all()) {
            String name = module.getName();
            checkChinese(chinese, name, name, false, missing);
            checkChinese(chinese, name, module.getDescription(), false, missing);
            for (var setting : module.settings()) {
                String context = name + " / " + setting.getName();
                boolean brandedSetting = name.equals("SelfDetection") && setting.getName().equals("Grim");
                checkChinese(chinese, context, setting.getName(), brandedSetting, missing);
                checkChinese(chinese, context, setting.getDescription(), false, missing);
                if (setting instanceof EnumSetting<?> choices) {
                    for (var choice : choices.getOptions()) {
                        String label = EnumSetting.label(choice);
                        checkChinese(chinese, context, label, ORIGINAL_OPTION_NAMES.contains(label), missing);
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), () -> "Missing or untranslated Simplified Chinese display text:\n" + String.join("\n", missing));
    }

    private static void checkChinese(Map<String, String> chinese, String context, String source, boolean originalName, Set<String> missing) {
        String translated = chinese.get("text." + source);
        if (originalName && source.equalsIgnoreCase(translated)) return;
        if (translated == null || translated.codePoints().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)
                || (source.length() > 30 && translated.contains(source))) {
            missing.add(context + " — " + source);
        }
    }

    @Test
    void noLanguageHasAKeyEnglishDoesNot() throws IOException {
        Set<String> english = read(ClientLanguage.SOURCE).keySet();
        for (ClientLanguage language : ClientLanguage.values()) {
            Set<String> extra = new HashSet<>(read(language).keySet());
            extra.removeAll(english);
            assertTrue(extra.isEmpty(), language.code() + " has keys English doesn't (renamed or mistyped?): " + extra);
        }
    }

    @Test
    void everyLanguageHasAFlagAndEveryCategoryAnIcon() throws IOException {
        for (ClientLanguage language : ClientLanguage.values()) {
            assertSvg(language.flagResource());
        }
        for (ModuleCategory category : ModuleCategory.values()) {
            assertSvg("/assets/minecraft/sigma/icons/category/" + category.name().toLowerCase(Locale.ROOT) + ".svg");
        }
    }

    @Test
    void codesAreUniqueAndFindTheirLanguage() {
        Set<String> codes = new HashSet<>();
        for (ClientLanguage language : ClientLanguage.values()) {
            assertTrue(codes.add(language.code()), language.code());
            assertTrue(ClientLanguage.byCode(language.code()) == language);
            assertFalse(language.nativeName().isBlank());
        }
    }

    private static void assertSvg(final String resource) throws IOException {
        try (InputStream stream = LanguageFilesTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, resource + " is missing");
            String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(text.contains("<svg") && text.contains("viewBox="), resource + " should be an SVG with a viewBox");
        }
    }
}
