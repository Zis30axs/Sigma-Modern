package com.mentalfrostbyte.jello.gui.lite;

import com.google.gson.JsonObject;
import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.config.ProfileStore;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.lang.Translations;
import com.mentalfrostbyte.jello.module.BindMode;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.Setting;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.irisshaders.iris.gui.FileDialogUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.jspecify.annotations.Nullable;

/**
 * Profiles: the saved module setups on this computer. Each one can be loaded, saved over with the modules as they
 * are, duplicated, renamed, exported, imported and deleted, and carries a description, tags and the game versions it
 * was made for. Every save keeps a version, and any two can be compared or an old one restored. Nothing goes to a
 * cloud.
 */
final class LiteProfilesPage extends LitePage {
    private static final int LIST_ROW = 34;

    private List<String> names = List.of();
    private @Nullable String selected;
    private ProfileStore.@Nullable Profile profile;
    private List<ProfileStore.Version> history = List.of();
    private List<ProfileStore.Change> modified = List.of();
    private Map<ModuleCategory, int[]> categories = Map.of();
    private int modifiedCount;
    private boolean detail;
    /** The version being compared, or -1; 0 compares the profile with the modules as they are now. */
    private int compare = -1;
    private List<ProfileStore.Change> changes = List.of();
    private float contentH = 600F;
    private final LiteField search = new LiteField(48);
    private final LiteField name = new LiteField(48, c -> ProfileStore.SAFE_NAME.matcher(Character.toString(c)).matches());
    private final LiteField description = new LiteField(120);
    private final LiteField tags = new LiteField(80);
    private final LiteField minVersion = new LiteField(16);
    private final LiteField maxVersion = new LiteField(16);

    LiteProfilesPage(LiteClickGuiScreen ui) {
        super(ui);
        this.name.onSubmit = text -> rename();
        this.description.onSubmit = text -> saveDetails();
        this.tags.onSubmit = text -> saveDetails();
        this.minVersion.onSubmit = text -> saveDetails();
        this.maxVersion.onSubmit = text -> saveDetails();
    }

    private ProfileStore store() {
        return Client.getInstance().getProfileStore();
    }

    void restoreNavigation(LiteGuiNavigation nav) {
        this.selected = ProfileStore.validName(nav.profileSelection) ? nav.profileSelection : null;
        this.detail = this.selected != null && nav.profileDetail;
        this.search.set(nav.profileQuery);
    }

    void saveNavigation(LiteGuiNavigation nav) {
        nav.profileSelection = this.selected == null ? "" : this.selected;
        nav.profileDetail = this.selected != null && this.detail;
        nav.profileQuery = this.search.text;
    }

    @Override
    void opened() {
        refresh();
    }

    /** Reads the profiles again from disk; done when the page opens and after anything changes them. */
    private void refresh() {
        this.names = store().names();
        String current = this.ui.settings().profile;
        if (this.selected == null || !this.names.contains(this.selected)) {
            if (this.selected != null) {
                // A profile can be renamed or deleted while this window is closed.
                this.detail = false;
                this.ui.resetScroll("profile-detail");
            }
            this.selected = this.names.contains(current) ? current : this.names.isEmpty() ? null : this.names.get(0);
        }
        load();
    }

    private void load() {
        this.compare = -1;
        this.changes = List.of();
        if (this.selected == null) {
            this.profile = null;
            this.history = List.of();
            this.modified = List.of();
            this.categories = Map.of();
            return;
        }
        ProfileStore store = store();
        this.profile = store.load(this.selected);
        this.history = store.history(this.selected);
        if (this.profile != null) {
            this.modified = store.modifiedSettings(this.profile.modules());
            this.modifiedCount = this.modified.size();
            this.categories = store.categories(this.profile.modules());
            ProfileStore.Meta meta = this.profile.meta();
            this.name.set(this.profile.name());
            this.description.set(meta.description());
            this.tags.set(String.join(", ", meta.tags()));
            this.minVersion.set(meta.minVersion());
            this.maxVersion.set(meta.maxVersion());
        }
    }

    private void select(String next) {
        if (next.equals(this.selected)) {
            this.detail = true;
            return;
        }
        this.selected = next;
        this.detail = true;
        this.ui.resetScroll("profile-detail");
        load();
    }

    private boolean current() {
        return this.selected != null && this.selected.equals(this.ui.settings().profile);
    }

    // --- actions ------------------------------------------------------------------------------------------

    private void create() {
        ProfileStore store = store();
        String fresh = store.freeName(Lite.t("Profile", "Profile"));
        if (store.create(fresh, "")) {
            refresh();
            select(fresh);
            this.ui.toast(Lite.t("Created ", "已创建 ") + fresh);
        }
    }

    private void loadProfile() {
        if (this.selected == null) return;
        String previous = this.ui.settings().profile;
        ProfileStore store = store();
        // The profile being left keeps what changed since it was last saved.
        if (!previous.isBlank() && !previous.equals(this.selected) && store.exists(previous)) {
            store.save(previous, Lite.t("Saved before switching", "切换前自动保存"));
        }
        if (store.apply(this.selected)) {
            this.ui.settings().profile = this.selected;
            Client.getInstance().saveConfig();
            load();
            this.ui.toast(Lite.t("Loaded ", "已载入 ") + this.selected);
        }
    }

    private void saveCurrent() {
        if (this.selected == null) return;
        int version = store().save(this.selected, Lite.t("Saved by hand", "手动保存"));
        load();
        this.ui.toast(version == 0 ? Lite.t("Nothing changed", "没有改动") : Lite.t("Saved as version ", "已保存为版本 ") + version);
    }

    private void duplicate() {
        if (this.selected == null) return;
        String copy = store().duplicate(this.selected);
        if (copy != null) {
            refresh();
            select(copy);
            this.ui.toast(Lite.t("Duplicated as ", "已复制为 ") + copy);
        }
    }

    private void delete() {
        if (this.selected == null || !this.ui.confirm("delete:" + this.selected)) return;
        String gone = this.selected;
        if (store().delete(gone)) {
            if (gone.equals(this.ui.settings().profile)) this.ui.settings().profile = "";
            this.selected = null;
            refresh();
            this.ui.toast(Lite.t("Deleted ", "已删除 ") + gone);
        }
    }

    private void rename() {
        if (this.selected == null) return;
        String to = this.name.text.strip();
        if (to.equals(this.selected)) return;
        if (!ProfileStore.validName(to) || store().exists(to)) {
            this.ui.toast(Lite.t("That name can't be used", "这个名称不可用"));
            this.name.set(this.selected);
            return;
        }
        String from = this.selected;
        if (store().rename(from, to)) {
            if (from.equals(this.ui.settings().profile)) this.ui.settings().profile = to;
            this.selected = to;
            refresh();
            this.ui.toast(Lite.t("Renamed to ", "已重命名为 ") + to);
        }
    }

    private void saveDetails() {
        if (this.selected == null) return;
        List<String> tagList = new ArrayList<>();
        for (String tag : this.tags.text.split("[,，]")) {
            if (!tag.isBlank()) tagList.add(tag.strip());
        }
        if (store().saveMeta(this.selected, this.description.text.strip(), tagList, this.minVersion.text.strip(), this.maxVersion.text.strip())) {
            load();
            this.ui.toast(Lite.t("Details saved", "已保存信息"));
        }
    }

    private void export() {
        if (this.selected == null) return;
        String chosen = this.selected;
        dialog(FileDialogUtil.DialogType.SAVE, Lite.t("Export profile", "导出配置"), store().directory().resolve(chosen + ".json"))
            .thenAccept(path -> path.ifPresent(target -> Minecraft.getInstance().execute(() -> {
                boolean ok = store().export(chosen, target.toString().toLowerCase(Locale.ROOT).endsWith(".json") ? target
                    : target.resolveSibling(target.getFileName() + ".json"));
                this.ui.toast(ok ? Lite.t("Exported", "已导出") : Lite.t("Couldn't export", "导出失败"));
            })));
    }

    private void importProfile() {
        dialog(FileDialogUtil.DialogType.OPEN, Lite.t("Import profile", "导入配置"), null)
            .thenAccept(path -> path.ifPresent(source -> Minecraft.getInstance().execute(() -> {
                String imported = store().importFile(source);
                if (imported == null) {
                    this.ui.toast(Lite.t("That file isn't a profile", "这个文件不是配置档"));
                    return;
                }
                refresh();
                select(imported);
                this.ui.toast(Lite.t("Imported ", "已导入 ") + imported);
            })));
    }

    private static CompletableFuture<Optional<Path>> dialog(FileDialogUtil.DialogType type, String title, @Nullable Path origin) {
        try {
            return FileDialogUtil.fileSelectDialog(type, title, origin, Lite.t("Profiles (*.json)", "配置档 (*.json)"), "*.json");
        } catch (RuntimeException | LinkageError e) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
    }

    private void restore(int version) {
        if (this.selected == null || !this.ui.confirm("restore:" + this.selected + ":" + version)) return;
        if (store().restore(this.selected, version)) {
            if (current()) store().apply(this.selected);
            load();
            this.ui.toast(Lite.t("Restored version ", "已恢复版本 ") + version);
        }
    }

    private void compareWith(int version) {
        if (this.profile == null) return;
        if (this.compare == version) {
            this.compare = -1;
            this.changes = List.of();
            return;
        }
        this.compare = version;
        if (version == 0) {
            this.changes = ProfileStore.diff(this.profile.modules(), store().liveModules());
        } else {
            JsonObject before = null;
            for (ProfileStore.Version v : this.history) if (v.version() == version) before = v.modules();
            this.changes = before == null ? List.of() : ProfileStore.diff(before, this.profile.modules());
        }
    }

    private void setCategory(ModuleCategory category, boolean on) {
        for (Module m : this.ui.modulesOf(category)) m.setEnabled(on);
        this.ui.toast(on ? Lite.t("All on", "已全部开启") : Lite.t("All off", "已全部关闭"));
    }

    // --- drawing ------------------------------------------------------------------------------------------

    @Override
    void render(GuiGraphicsExtractor g, Rect area) {
        LiteTheme.Palette p = LiteTheme.p();
        String current = this.ui.settings().profile;
        String subtitle = (Lite.chinese() ? this.names.size() + " 个配置 · 当前：" : this.names.size() + " profiles · Current: ")
            + (current.isBlank() ? Lite.t("none", "无") : current);
        // New and import, at the top right.
        String newLabel = Lite.t("New", "新建"), importLabel = Lite.t("Import", "导入");
        int nw = LiteUi.buttonWidth(newLabel, LiteIcons.Icon.PLUS, 7.5F), iw = LiteUi.buttonWidth(importLabel, LiteIcons.Icon.DOWNLOAD, 7.5F);
        Rect newRect = new Rect(area.right() - 30 - nw, area.y() + 12, nw, 18);
        Rect importRect = new Rect(newRect.x() - 6 - iw, area.y() + 12, iw, 18);
        this.ui.pageTitle(g, area, Lite.t("Profiles", "配置管理"), subtitle, importRect.x() - area.x() - 26);
        LiteUi.button(g, newRect, newLabel, LiteIcons.Icon.PLUS, LiteUi.Style.PRIMARY, this.ui.over(newRect), true);
        LiteUi.button(g, importRect, importLabel, LiteIcons.Icon.DOWNLOAD, LiteUi.Style.PLAIN, this.ui.over(importRect), true);
        this.ui.hit(newRect, (b, x, y) -> {
            if (b == 0) create();
        });
        this.ui.hit(importRect, (b, x, y) -> {
            if (b == 0) importProfile();
        });

        Rect body = new Rect(area.x() + 12, area.y() + 56, area.w() - 24, area.h() - 66);
        if (body.w() >= 440) {
            int listW = Math.clamp(Math.round(body.w() * 0.34F), 170, 220);
            drawList(g, new Rect(body.x(), body.y(), listW, body.h()));
            drawDetail(g, new Rect(body.x() + listW + 10, body.y(), body.w() - listW - 10, body.h()), false);
        } else if (this.detail && this.profile != null) {
            drawDetail(g, body, true);
        } else {
            drawList(g, body);
        }
        if (this.names.isEmpty()) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("No profiles yet. New saves the modules as they are.", "还没有配置。点“新建”保存当前模块。"),
                body.cx(), body.cy(), 7.5F, p.ink3());
        }
    }

    private void drawList(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect searchRect = new Rect(r.x(), r.y(), r.w(), 18);
        this.search.draw(g, searchRect, Lite.t("Search profiles", "搜索配置"), this.ui.focused(this.search), this.ui.over(searchRect), LiteIcons.Icon.SEARCH);
        this.ui.hit(searchRect, (b, x, y) -> this.ui.focus(this.search));
        List<String> shown = new ArrayList<>();
        String query = this.search.text.strip().toLowerCase(Locale.ROOT);
        for (String n : this.names) if (query.isEmpty() || n.toLowerCase(Locale.ROOT).contains(query)) shown.add(n);
        Rect view = new Rect(r.x(), r.y() + 24, r.w(), r.h() - 24);
        if (shown.isEmpty()) return;
        float contentH = shown.size() * LIST_ROW;
        this.ui.clip(view);
        float offset = this.ui.scroll("profile-list", view, contentH);
        int top = Math.round(view.y() - offset);
        LiteUi.card(g, new Rect(view.x(), top, view.w(), shown.size() * LIST_ROW), 11F);
        String current = this.ui.settings().profile;
        for (int i = 0; i < shown.size(); i++) {
            String n = shown.get(i);
            Rect row = new Rect(view.x(), top + i * LIST_ROW, view.w(), LIST_ROW);
            boolean chosen = n.equals(this.selected);
            if (chosen) {
                LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 8F, p.wash(p.dark() ? 0.22F : 0.12F));
            } else if (this.ui.over(row)) {
                LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 8F, p.fill());
            }
            LiteUi.tile(g, LiteIcons.Icon.LAYERS, row.x() + 9, Math.round(row.cy() - 8), 16, n.equals(current) ? p.accent() : Lite.INK_3);
            int textX = row.x() + 31;
            int right = row.right() - 10;
            if (n.equals(current)) right -= LiteUi.badgeRight(g, right, row.cy() - 5, Lite.t("Current", "当前"), Lite.GREEN, 6F) + 4;
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, n, 8F, right - textX), textX, row.y() + 12, 8F,
                chosen ? p.accent() : p.ink());
            String meta = chosen && this.profile != null
                ? "v" + this.profile.meta().version() + " · " + LiteUi.date(this.profile.meta().modified())
                : "";
            if (!meta.isEmpty()) {
                LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, meta, 6.5F, row.right() - 10 - textX), textX, row.y() + 23,
                    6.5F, p.ink2());
            } else {
                LiteText.middle(g, LiteText.Face.LIGHT, Lite.t("Click to open", "点击查看"), textX, row.y() + 23, 6.5F, p.ink3());
            }
            if (i < shown.size() - 1) LiteUi.hairline(g, textX, row.right(), row.bottom());
            this.ui.hit(row, (b, x, y) -> {
                if (b == 0) select(n);
            });
        }
        this.ui.unclip();
        this.ui.scrollbar(g, "profile-list", view, contentH);
    }

    private void drawDetail(GuiGraphicsExtractor g, Rect d, boolean back) {
        LiteTheme.Palette p = LiteTheme.p();
        ProfileStore.Profile shown = this.profile;
        if (shown == null) {
            if (!this.names.isEmpty()) {
                LiteUi.card(g, d, 12F);
                LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Choose a profile", "选择一个配置"), d.cx(), d.cy(), 7.5F, p.ink3());
            }
            return;
        }
        ProfileStore.Meta meta = shown.meta();
        this.ui.clip(d);
        float offset = this.ui.scroll("profile-detail", d, this.contentH);
        int top = Math.round(d.y() - offset);
        int x = d.x(), w = d.w();
        int y = top;
        if (back) {
            Rect b = new Rect(x, y, 60, 14);
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_LEFT, b.x() + 5, b.cy(), 10F, p.accent());
            LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Profiles", "配置"), b.x() + 12, b.cy(), 7.5F, p.accent());
            this.ui.hit(b, (bt, mx, my) -> {
                if (bt == 0) this.detail = false;
            });
            y += 18;
        }

        // Name, state and the main actions.
        int headH = 64;
        LiteUi.card(g, new Rect(x, y, w, headH), 11F);
        LiteUi.tile(g, LiteIcons.Icon.LAYERS, x + 10, y + 10, 22, current() ? p.accent() : Lite.INK_3);
        int tx = x + 40;
        int right = x + w - 10;
        if (current()) right -= LiteUi.badgeRight(g, right, y + 16, Lite.t("Current", "当前使用"), Lite.GREEN, 6.5F) + 6;
        LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, shown.name(), 12F, right - tx), tx, y + 9, 12F, p.ink());
        String info = (Lite.chinese() ? "版本 " : "Version ") + meta.version() + " · " + LiteUi.date(meta.modified()) + " · " + LiteUi.bytes(shown.size());
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, info, 6.5F, x + w - 10 - tx), tx, y + 27, 6.5F, p.ink2());
        int bx = x + 10, by = y + 40;
        bx = actionButton(g, bx, by, current() ? Lite.t("Reload", "重新载入") : Lite.t("Load", "载入"), LiteIcons.Icon.PLAY, LiteUi.Style.PRIMARY,
            this::loadProfile, x + w - 10);
        bx = actionButton(g, bx, by, Lite.t("Save current", "保存当前"), LiteIcons.Icon.CHECK, LiteUi.Style.TINTED, this::saveCurrent, x + w - 10);
        bx = actionButton(g, bx, by, Lite.t("Duplicate", "复制"), LiteIcons.Icon.COPY, LiteUi.Style.PLAIN, this::duplicate, x + w - 10);
        bx = actionButton(g, bx, by, Lite.t("Export", "导出"), LiteIcons.Icon.UPLOAD, LiteUi.Style.PLAIN, this::export, x + w - 10);
        boolean armed = this.ui.armed("delete:" + shown.name());
        actionButton(g, bx, by, armed ? Lite.t("Click again", "再点一次") : Lite.t("Delete", "删除"), LiteIcons.Icon.TRASH, LiteUi.Style.DANGER,
            this::delete, x + w - 10);
        y += headH + 10;

        // Numbers.
        int columns = w >= 300 ? 4 : 2, gap = 8;
        int tileW = (w - gap * (columns - 1)) / columns, tileH = 40;
        int moduleTotal = 0;
        for (int[] counts : this.categories.values()) moduleTotal += counts[1];
        String[][] tiles = {
            {Lite.t("Enabled", "已开启"), ProfileStore.enabledCount(shown.modules()) + " / " + moduleTotal},
            {Lite.t("Changed settings", "改动的设置"), String.valueOf(this.modifiedCount)},
            {Lite.t("Versions", "版本数"), String.valueOf(this.history.size())},
            {Lite.t("Created", "创建于"), LiteUi.date(meta.created())},
        };
        for (int i = 0; i < tiles.length; i++) {
            Rect t = new Rect(x + (i % columns) * (tileW + gap), y + (i / columns) * (tileH + gap), tileW, tileH);
            LiteUi.card(g, t, 10F);
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, tiles[i][0], 6.5F, t.w() - 16), t.x() + 9, t.y() + 11, 6.5F, p.ink2());
            float size = i == 3 ? 8F : 11F;
            LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, tiles[i][1], size, t.w() - 16), t.x() + 9, t.y() + 27, size, p.ink());
        }
        y += ((tiles.length + columns - 1) / columns) * (tileH + gap) + 2;

        // Description, tags and versions.
        LiteForm form = new LiteForm(this.ui, g, x, y, w);
        form.caption(Lite.t("Details", "基本信息"));
        form.begin();
        int fieldW = Math.max(120, Math.round(w * 0.55F));
        form.field(Lite.t("Name", "名称"), Lite.t("Letters, digits, . _ - · Enter to rename", "字母、数字、. _ - · 回车重命名"), this.name, shown.name(), fieldW);
        form.field(Lite.t("Description", "描述"), null, this.description, Lite.t("What this profile is for", "这个配置的用途"), fieldW);
        form.field(Lite.t("Tags", "标签"), Lite.t("Separated by commas", "用逗号分隔"), this.tags, Lite.t("e.g. PvP, Hypixel", "例如 PvP, Hypixel"),
            fieldW);
        form.field(Lite.t("From game version", "最低游戏版本"), null, this.minVersion, store().gameVersion(), Math.min(fieldW, 110));
        form.field(Lite.t("To game version", "最高游戏版本"), null, this.maxVersion, store().gameVersion(), Math.min(fieldW, 110));
        form.action(Lite.t("Save details", "保存信息"), Lite.t("Keeps the modules and version as they are", "不改变模块和版本"), Lite.t("Save", "保存"),
            null, LiteUi.Style.TINTED, this::saveDetails);
        form.end();
        if (!meta.tags().isEmpty()) {
            int tagX = x + 6;
            for (String tag : meta.tags()) {
                int tw = Math.round(LiteText.width(LiteText.Face.TEXT, tag, 6.5F)) + 8;
                if (tagX + tw > x + w) break;
                LiteUi.badge(g, tagX, form.y - 4, tag, p.accent(), 6.5F);
                tagX += tw + 4;
            }
            form.gap(12);
        }

        // Categories: how many of each are on, and switches for all of them in the profile in use.
        form.caption(Lite.t("Categories", "分类"));
        form.begin();
        for (ModuleCategory category : this.ui.tabs()) {
            int[] counts = this.categories.getOrDefault(category, new int[2]);
            form.row(form.rowH(), r -> {
                LiteUi.categoryTile(g, category, r.x() + 10, Math.round(r.cy() - 7), 14);
                String label = LiteClickGuiScreen.categoryName(category);
                LiteText.middle(g, LiteText.Face.TEXT, label, r.x() + 30, r.cy(), 7.5F, p.ink());
                String count = counts[0] + " / " + counts[1];
                int buttonsW = 0;
                if (current()) {
                    String allOff = Lite.t("All off", "全关"), allOn = Lite.t("All on", "全开");
                    int offW = LiteUi.buttonWidth(allOff, null, 7F), onW = LiteUi.buttonWidth(allOn, null, 7F);
                    Rect off = new Rect(r.right() - 10 - offW, Math.round(r.cy() - 7), offW, 14);
                    Rect on = new Rect(off.x() - 4 - onW, off.y(), onW, 14);
                    LiteUi.button(g, on, allOn, null, LiteUi.Style.PLAIN, this.ui.over(on), true);
                    LiteUi.button(g, off, allOff, null, LiteUi.Style.PLAIN, this.ui.over(off), true);
                    this.ui.hit(on, (b, mx, my) -> {
                        if (b == 0) setCategory(category, true);
                    });
                    this.ui.hit(off, (b, mx, my) -> {
                        if (b == 0) setCategory(category, false);
                    });
                    buttonsW = offW + onW + 12;
                }
                int countRight = r.right() - 10 - buttonsW;
                LiteText.middleRight(g, LiteText.Face.TEXT, count, countRight, r.cy(), 7F, p.ink2());
                int barX = r.x() + 30 + Math.round(LiteText.width(LiteText.Face.TEXT, label, 7.5F)) + 10;
                int barW = countRight - 34 - barX;
                if (barW > 20) {
                    LiteUi.bar(g, barX, Math.round(r.cy() - 2), barW, 4, counts[1] == 0 ? 0F : counts[0] / (float) counts[1],
                        Lite.categoryColor(category));
                }
            });
        }
        form.end();
        if (current()) form.note(Lite.t("The switches change the modules now; Save current keeps them in the profile.",
            "开关会立刻改变模块；点“保存当前”才会写入配置。"));

        // Settings that differ from the defaults.
        form.caption(Lite.chinese() ? "改动的设置（" + this.modifiedCount + "）" : "Changed settings (" + this.modifiedCount + ")");
        if (this.modified.isEmpty()) {
            form.note(Lite.t("Every setting is at its default.", "所有设置都是默认值。"));
        } else {
            form.begin();
            int limit = Math.min(this.modified.size(), 12);
            for (int i = 0; i < limit; i++) changeRow(form, g, this.modified.get(i), false);
            form.end();
            if (this.modified.size() > limit) {
                form.note(Lite.chinese() ? "还有 " + (this.modified.size() - limit) + " 项" : (this.modified.size() - limit) + " more");
            }
        }

        // Versions, with compare and restore.
        form.caption(Lite.t("Version history", "版本历史"));
        form.begin();
        form.row(form.rowH(), r -> versionRow(g, r, 0, Lite.t("Modules now", "当前模块"), Lite.t("Compare the profile with the modules as they are", "与当前模块对比"), false));
        for (ProfileStore.Version v : this.history) {
            String note = v.note() == null || v.note().isBlank() ? "" : " · " + v.note();
            boolean newest = v.version() == meta.version();
            form.row(form.rowH(), r -> versionRow(g, r, v.version(), "v" + v.version() + (newest ? Lite.t(" (newest)", "（最新）") : ""),
                LiteUi.date(v.savedAt()) + note, newest));
        }
        form.end();
        if (this.compare >= 0) {
            String title = this.compare == 0 ? Lite.t("Profile → modules now", "配置 → 当前模块")
                : "v" + this.compare + " → v" + meta.version();
            form.caption(title + (Lite.chinese() ? "（" + this.changes.size() + " 处不同）" : " (" + this.changes.size() + " differences)"));
            if (this.changes.isEmpty()) {
                form.note(Lite.t("No differences.", "没有不同。"));
            } else {
                form.begin();
                int limit = Math.min(this.changes.size(), 40);
                for (int i = 0; i < limit; i++) changeRow(form, g, this.changes.get(i), true);
                form.end();
                if (this.changes.size() > limit) {
                    form.note(Lite.chinese() ? "还有 " + (this.changes.size() - limit) + " 处" : (this.changes.size() - limit) + " more");
                }
            }
        }

        form.caption(Lite.t("Other", "其他"));
        form.begin();
        boolean resetArmed = this.ui.armed("reset-live");
        form.action(Lite.t("Reset modules to defaults", "模块恢复默认"), Lite.t("Turns every module off and resets its settings and key",
            "关闭所有模块并重置设置和按键"), resetArmed ? Lite.t("Click again", "再点一次") : Lite.t("Reset", "重置"), LiteIcons.Icon.RESET,
            LiteUi.Style.DANGER, () -> {
                if (this.ui.confirm("reset-live")) {
                    store().resetLive();
                    this.ui.toast(Lite.t("Modules reset", "已重置模块"));
                }
            });
        form.action(Lite.t("Profiles folder", "配置文件夹"), null, Lite.t("Open", "打开"), LiteIcons.Icon.FOLDER, LiteUi.Style.PLAIN,
            () -> net.minecraft.util.Util.getPlatform().openPath(store().directory()));
        form.end();
        form.note(Lite.t("Profiles are kept only on this computer, with the last 30 versions of each.",
            "配置只保存在这台电脑上，每个配置保留最近 30 个版本。"));

        this.contentH = form.y - top + 4;
        this.ui.unclip();
        this.ui.scrollbar(g, "profile-detail", d, this.contentH);
    }

    private int actionButton(GuiGraphicsExtractor g, int x, int y, String label, LiteIcons.Icon icon, LiteUi.Style style, Runnable run, int limit) {
        int bw = LiteUi.buttonWidth(label, icon, 7.5F);
        boolean iconOnly = x + bw > limit;
        if (iconOnly) bw = LiteUi.buttonWidth("", icon, 7.5F) + 4;
        if (x + bw > limit) return x;
        Rect r = new Rect(x, y, bw, 16);
        LiteUi.button(g, r, iconOnly ? "" : label, icon, style, this.ui.over(r), true);
        this.ui.hit(r, (b, mx, my) -> {
            if (b == 0) run.run();
        });
        return x + bw + 5;
    }

    private void versionRow(GuiGraphicsExtractor g, Rect r, int version, String title, String sub, boolean newest) {
        LiteTheme.Palette p = LiteTheme.p();
        int right = r.right() - 10;
        if (!newest) {
            boolean comparing = this.compare == version;
            String compareLabel = comparing ? Lite.t("Hide", "收起") : Lite.t("Compare", "对比");
            int cw = LiteUi.buttonWidth(compareLabel, null, 7F);
            Rect c = new Rect(right - cw, Math.round(r.cy() - 7), cw, 14);
            if (version > 0) {
                boolean armed = this.ui.armed("restore:" + this.selected + ":" + version);
                String restoreLabel = armed ? Lite.t("Click again", "再点一次") : Lite.t("Restore", "恢复");
                int rw = LiteUi.buttonWidth(restoreLabel, null, 7F);
                Rect restore = new Rect(right - rw, c.y(), rw, 14);
                c = new Rect(restore.x() - 4 - cw, c.y(), cw, 14);
                LiteUi.button(g, restore, restoreLabel, null, armed ? LiteUi.Style.DANGER : LiteUi.Style.PLAIN, this.ui.over(restore), true);
                this.ui.hit(restore, (b, mx, my) -> {
                    if (b == 0) restore(version);
                });
            }
            Rect compareRect = c;
            LiteUi.button(g, compareRect, compareLabel, null, comparing ? LiteUi.Style.TINTED : LiteUi.Style.PLAIN, this.ui.over(compareRect), true);
            this.ui.hit(compareRect, (b, mx, my) -> {
                if (b == 0) compareWith(version);
            });
            right = compareRect.x() - 8;
        }
        int room = right - (r.x() + 12);
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, title, 7.5F, room), r.x() + 12, r.cy() - 4.5F, 7.5F, p.ink());
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, sub, 6.5F, room), r.x() + 12, r.cy() + 5F, 6.5F, p.ink2());
    }

    private void changeRow(LiteForm form, GuiGraphicsExtractor g, ProfileStore.Change change, boolean arrow) {
        form.row(form.rowH(), r -> {
            LiteTheme.Palette p = LiteTheme.p();
            String field = switch (change.field()) {
                case "enabled" -> Lite.t("On/off", "开关");
                case "keybind" -> Lite.t("Key", "按键");
                default -> LiteClickGuiScreen.label(change.field());
            };
            String where = LiteClickGuiScreen.label(change.module()) + " › " + field;
            Setting<?> setting = this.ui.modules().find(change.module()).flatMap(m -> m.setting(change.field())).orElse(null);
            String value = shorten(changeValue(setting, change.field(), change.after()));
            if (arrow) value = shorten(changeValue(setting, change.field(), change.before())) + " → " + value;
            float valueW = Math.min(r.w() * 0.5F, LiteText.width(LiteText.Face.TEXT, value, 7F));
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, where, 7.5F, r.w() - 30 - valueW), r.x() + 12, r.cy(), 7.5F, p.ink());
            LiteText.middleRight(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, 7F, r.w() * 0.5F), r.right() - 12, r.cy(), 7F,
                arrow ? p.accent() : Lite.ORANGE);
        });
    }

    /** Interpret saved values using their original setting, so free-form text keeps its spelling. */
    private static String changeValue(@Nullable Setting<?> setting, String field, String value) {
        if (field.equals("enabled") || setting instanceof BooleanSetting) {
            return switch (value) {
                case "true", "on" -> Translations.current().get("clickgui.tile.on");
                case "false", "off" -> Translations.current().get("clickgui.tile.off");
                default -> value;
            };
        }
        if (setting instanceof EnumSetting<?> choice) {
            for (Enum<?> option : choice.getOptions()) {
                if (option.name().equals(value)) return Translations.current().option(option);
            }
        }
        if (field.equals("keybind") && !value.isEmpty()) {
            // ProfileStore formats a changed binding as e.g. "RIGHT.SHIFT (hold)" or "MOUSE left".
            boolean hold = value.endsWith(" (hold)");
            String key = hold ? value.substring(0, value.length() - " (hold)".length()) : value;
            String id = key.startsWith("MOUSE ") ? "key.mouse." + key.substring(6)
                    : key.startsWith("key.") || key.startsWith("scancode.") ? key : "key.keyboard." + key.toLowerCase(Locale.ROOT);
            String name = Translations.current().get(id);
            if (name.equals(id)) name = key;
            return hold ? name + " (" + Translations.current().option(BindMode.HOLD) + ")" : name;
        }
        return value;
    }

    private static String shorten(String value) {
        if (value == null || value.isEmpty()) return "—";
        return value.length() > 24 ? value.substring(0, 23) + "…" : value;
    }
}
