package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.account.SigmaAccountManager.AccountEntry;
import com.mentalfrostbyte.jello.account.SigmaAccountManager.AccountType;
import com.mentalfrostbyte.jello.account.netease.NetEaseCredential;
import com.mentalfrostbyte.jello.account.netease.NetEaseProvider;
import com.mentalfrostbyte.jello.account.netease.NetEaseSession;
import com.mentalfrostbyte.jello.gui.account.AccountOps;
import com.mentalfrostbyte.jello.gui.account.NetEaseText;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.component.ResolvableProfile;
import org.jspecify.annotations.Nullable;

/**
 * Lite's account manager, opened from the main menu's Accounts icon in a window of the ClickGUI's own (its theme,
 * corner radius and font). Left: the saved accounts with their faces, which one is in use, a search and "Add
 * account". Right: the chosen account as a 3D figure (drag to turn it), its type, "Switch account" and a "…" menu;
 * or, while adding, Microsoft (device-code sign-in in the browser), Offline (a name) and NetEase (import a credential
 * from the clipboard).
 *
 * <p>The accounts themselves and the sign-ins are {@link AccountOps} and the account manager's, the same the other
 * themes' managers use; this is how they look in Lite.</p>
 */
final class LiteAccountsPage extends LitePage {
    private static final int ROW = 38;
    private static final int MS_RED = 0xFFF25022, MS_GREEN = 0xFF7FBA00, MS_BLUE = 0xFF00A4EF, MS_YELLOW = 0xFFFFB900;
    private static final int GREEN = 0xFF34C759;
    private static final int NETEASE_RED = 0xFFE60026;

    private final AccountOps ops = new AccountOps(() -> {});
    private final LiteField search = new LiteField(32);
    private final LiteField offlineName = new LiteField(16, c -> c == '_' || c < 128 && Character.isLetterOrDigit(c));
    private @Nullable String selectedId;
    private boolean adding;
    private int addMode;
    private @Nullable String offlineError;
    private @Nullable String netEaseStatus;
    private boolean netEaseBusy;
    private @Nullable NetEaseProvider provider;
    private boolean providersFailed;
    private boolean providersLoaded;
    private boolean waitingLogin;
    private boolean loginAdded;
    private boolean waitingSwitch;
    private boolean switchDone;
    private @Nullable String lastClickId;
    private long lastClickAt;
    private float spin;
    private float spinTarget;
    private Model.@Nullable Simple wideModel;
    private Model.@Nullable Simple slimModel;

    LiteAccountsPage(LiteClickGuiScreen ui) {
        super(ui);
        this.search.onChange = text -> this.ui.resetScroll("accounts");
        this.offlineName.onSubmit = text -> addOffline();
        this.offlineName.onChange = text -> this.offlineError = null;
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    @Override
    void opened() {
        if (this.selectedId == null) {
            AccountEntry current = currentAccount();
            this.selectedId = current != null ? current.getId() : this.ops.manager().selectedId();
        }
    }

    @Override
    boolean escape() {
        if (this.adding) {
            this.adding = false;
            return true;
        }
        return false;
    }

    @Override
    boolean keyPressed(KeyEvent e) {
        return false;
    }

    private @Nullable AccountEntry currentAccount() {
        for (AccountEntry a : this.ops.manager().accounts()) if (this.ops.isCurrent(a)) return a;
        return null;
    }

    private @Nullable AccountEntry selected() {
        if (this.selectedId == null) return null;
        return this.ops.find(this.selectedId).orElse(null);
    }

    /** In use first, then the most recently used. */
    private List<AccountEntry> listed() {
        List<AccountEntry> all = new ArrayList<>(this.ops.list(AccountOps.Sort.LAST_USED, this.search.text));
        for (int i = 0; i < all.size(); i++) {
            if (this.ops.isCurrent(all.get(i))) {
                all.addFirst(all.remove(i));
                break;
            }
        }
        return all;
    }

    private static PlayerSkin skin(UUID profile) {
        return mc().playerSkinRenderCache().getOrDefault(ResolvableProfile.createUnresolved(profile)).playerSkin();
    }

    private static String typeName(AccountEntry a) {
        return a.getType() == AccountType.MICROSOFT ? "Microsoft" : Lite.t("Offline", "离线");
    }

    private static String typeLong(AccountEntry a) {
        return a.getType() == AccountType.MICROSOFT ? Lite.t("Microsoft account", "微软正版账号") : Lite.t("Offline account", "离线账号");
    }

    /** What the account operations reported, in the menu's language. */
    private static String said(String status) {
        if (status.startsWith("Microsoft login failed: ")) return Lite.t("Microsoft sign-in failed: ", "微软登录失败：") + status.substring(24);
        if (status.startsWith("Login failed: ")) return Lite.t("Couldn't switch: ", "切换失败：") + status.substring(14);
        if (status.contains("title screen")) return Lite.t("Go back to the title screen to switch accounts", "回到标题界面后才能切换账号");
        return status;
    }

    // --- layout -------------------------------------------------------------------------------------------

    @Override
    void render(GuiGraphicsExtractor g, Rect area) {
        follow();
        LiteTheme.Palette p = LiteTheme.p();
        // The window's title: the wordmark at the top left; the screen draws the close button opposite.
        int headCy = area.y() + 16;
        LiteShapes.gradient(g, area.x() + 14, headCy - 7, 14, 14, 4F, Lite.mix(p.accent(), 0xFFFFFFFF, 0.25F), p.accent());
        LiteIcons.centered(g, LiteIcons.Icon.SIGMA, area.x() + 21, headCy, 9F, 0xFFFFFFFF);
        float nameW = LiteText.width(LiteText.Face.TITLE, Client.NAME, 10F);
        LiteText.middle(g, LiteText.Face.TITLE, Client.NAME, area.x() + 33, headCy, 10F, p.ink());
        LiteText.middle(g, LiteText.Face.LIGHT, "Lite", area.x() + 35 + nameW, headCy, 10F, p.ink2());
        LiteUi.hairline(g, area.x(), area.right(), area.y() + 32);

        int top = area.y() + 40, bottom = area.bottom() - 12;
        int leftW = Math.clamp(Math.round(area.w() * 0.52F), 220, 400);
        Rect left = new Rect(area.x() + 14, top, leftW - 14, bottom - top);
        Rect right = new Rect(area.x() + leftW + 14, top, area.right() - 14 - (area.x() + leftW + 14), bottom - top);
        LiteUi.vline(g, area.x() + leftW + 4, top + 4, bottom);
        list(g, left);
        if (this.adding) add(g, right);
        else detail(g, right);
    }

    /** Turns a finished sign-in or switch into a message. */
    private void follow() {
        if (this.waitingLogin && !this.ops.signingIn()) {
            this.waitingLogin = false;
            if (!this.loginAdded) this.ui.toast(said(this.ops.status()));
        }
        if (this.waitingSwitch && this.ops.switchingId() == null) {
            this.waitingSwitch = false;
            if (!this.switchDone) this.ui.toast(said(this.ops.status()));
        }
    }

    // --- left: the accounts --------------------------------------------------------------------------------

    private void list(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        String label = Lite.t("Add account", "添加账号");
        int addW = LiteUi.buttonWidth(label, LiteIcons.Icon.PLUS, 7.5F);
        Rect addButton = new Rect(r.right() - addW, r.y() + 4, addW, 20);
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, Lite.t("Alt Manager", "账号管理"), 15F, r.w() - addW - 8), r.x(), r.y() + 14,
            15F, p.ink());
        LiteUi.button(g, addButton, label, LiteIcons.Icon.PLUS, this.adding ? LiteUi.Style.TINTED : LiteUi.Style.PLAIN, this.ui.over(addButton), true);
        this.ui.hit(addButton, (b, mx, my) -> {
            if (b == 0) openAdd(this.addMode);
        });

        Rect field = new Rect(r.x(), r.y() + 32, r.w(), 20);
        this.search.draw(g, field, Lite.t("Search accounts", "搜索账号"), this.ui.focused(this.search), this.ui.over(field), LiteIcons.Icon.SEARCH);
        this.ui.hit(field, (b, mx, my) -> this.ui.focus(this.search));

        Rect view = new Rect(r.x() - 4, field.bottom() + 8, r.w() + 8, r.bottom() - field.bottom() - 8);
        List<AccountEntry> accounts = listed();
        if (accounts.isEmpty()) {
            String empty = this.search.text.isBlank() ? Lite.t("No accounts yet", "还没有账号") : Lite.t("No matching accounts", "没有匹配的账号");
            LiteText.middleCentered(g, LiteText.Face.LIGHT, empty, view.cx(), view.y() + 30, 8F, p.ink3());
            if (this.search.text.isBlank()) {
                LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Add a Microsoft or offline account to get started", "添加一个微软或离线账号开始使用"),
                    view.cx(), view.y() + 44, 7F, p.ink3());
            }
            return;
        }
        float contentH = accounts.size() * ROW;
        this.ui.clip(view);
        float offset = this.ui.scroll("accounts", view, contentH);
        int y0 = Math.round(view.y() - offset);
        String next = this.ops.manager().selectedId();
        String switching = this.ops.switchingId();
        for (int i = 0; i < accounts.size(); i++) {
            Rect row = new Rect(view.x(), y0 + i * ROW, view.w(), ROW);
            if (row.bottom() < view.y() || row.y() > view.bottom()) continue;
            AccountEntry a = accounts.get(i);
            boolean chosen = !this.adding && a.getId().equals(this.selectedId);
            boolean hover = this.ui.over(row);
            if (chosen) {
                LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 9F, p.wash(0.16F));
                LiteShapes.fill(g, row.x(), row.y() + 5, 3, row.h() - 10, 1.5F, p.accent());
            } else if (hover) {
                LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 9F, p.fill());
            }
            if (i > 0 && !chosen && !(i - 1 >= 0 && accounts.get(i - 1).getId().equals(this.selectedId) && !this.adding)) {
                LiteUi.hairline(g, row.x() + 8, row.right() - 8, row.y());
            }
            int face = 24;
            int fx = row.x() + 10, fy = row.y() + (ROW - face) / 2;
            LiteShapes.shadow(g, fx, fy, face, face, 4F, 3F, 1, 0x26000000);
            PlayerFaceExtractor.extractRenderState(g, skin(a.getProfileId()), fx, fy, face, Lite.a(0xFFFFFFFF));
            if (this.ops.failedRecently(a)) LiteShapes.ring(g, fx - 1, fy - 1, face + 2, face + 2, 4F, 1, Lite.RED);

            String marker = null;
            int markerColor = p.ink2();
            if (a.getId().equals(switching)) {
                marker = Lite.t("Signing in…", "正在登录…");
                markerColor = p.accent();
            } else if (this.ops.isCurrent(a)) {
                marker = Lite.t("In use", "使用中");
                markerColor = p.ink2();
            } else if (a.getId().equals(next)) {
                marker = Lite.t("Next launch", "下次启动");
                markerColor = p.ink3();
            }
            int tx = fx + face + 10;
            float markerW = 0F;
            if (marker != null) {
                markerW = LiteText.width(LiteText.Face.TEXT, marker, 7F);
                float mx = row.right() - 10 - markerW;
                LiteText.middle(g, LiteText.Face.TEXT, marker, mx, row.cy(), 7F, markerColor);
                if (this.ops.isCurrent(a) && !a.getId().equals(switching)) LiteShapes.circle(g, Math.round(mx - 9), Math.round(row.cy() - 2.5F), 5, GREEN);
                markerW += 14F;
            } else if (chosen) {
                LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, row.right() - 12, row.cy(), 8F, p.ink3());
                markerW = 16F;
            }
            int room = Math.round(row.right() - 12 - markerW - tx);
            LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, a.getName(), 9F, room), tx, row.cy() - 5F, 9F, p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, typeName(a), tx, row.cy() + 6F, 7F, p.ink2());

            String id = a.getId();
            this.ui.hit(row, (b, mx, my) -> {
                if (b == 0) {
                    boolean twice = id.equals(this.lastClickId) && System.nanoTime() - this.lastClickAt < 350_000_000L;
                    this.lastClickId = id;
                    this.lastClickAt = System.nanoTime();
                    this.selectedId = id;
                    this.adding = false;
                    if (twice) switchTo(a);
                } else if (b == 1) {
                    this.selectedId = id;
                    this.adding = false;
                    accountMenu(new Rect((int) Math.round(mx), (int) Math.round(my), 1, 1), a);
                }
            });
        }
        this.ui.unclip();
        this.ui.scrollbar(g, "accounts", view, contentH);
    }

    // --- right: the chosen account -------------------------------------------------------------------------

    private void detail(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        AccountEntry account = selected();
        UUID profile;
        String name;
        String type;
        if (account != null) {
            profile = account.getProfileId();
            name = account.getName();
            type = typeLong(account);
        } else {
            // Nothing saved chosen: who is playing now (the launcher's account, unless one of these).
            profile = mc().getUser().getProfileId();
            name = mc().getUser().getName();
            type = Lite.t("Signed in now · from the launcher", "当前登录 · 来自启动器");
        }

        if (account != null) {
            Rect more = new Rect(r.right() - 22, r.y() + 2, 22, 16);
            boolean hover = this.ui.over(more);
            LiteShapes.fill(g, more.x(), more.y(), more.w(), more.h(), 6F, hover ? p.fill2() : p.fill());
            LiteShapes.ring(g, more.x(), more.y(), more.w(), more.h(), 6F, 1, p.separator());
            LiteIcons.centered(g, LiteIcons.Icon.ELLIPSIS, more.cx(), more.cy(), 9F, p.ink2());
            this.ui.hit(more, (b, mx, my) -> {
                if (b == 0) accountMenu(more, account);
            });
        }

        int buttonH = 22;
        int textBlock = 44;
        int figureBottom = r.bottom() - buttonH - textBlock - 20;
        int figureTop = r.y() + 4;
        int figureH = figureBottom - figureTop;
        if (figureH > 60) figure(g, r, profile, figureTop, figureBottom);

        float ny = figureBottom + 14;
        LiteText.middleCentered(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, 15F, r.w()), r.cx(), ny, 15F, p.ink());
        LiteText.middleCentered(g, LiteText.Face.LIGHT, type, r.cx(), ny + 15, 7.5F, p.ink2());

        int bw = Math.min(r.w() - 20, 190);
        Rect button = new Rect(Math.round(r.cx() - bw / 2F), r.bottom() - buttonH - 12, bw, buttonH);
        if (account == null) {
            return;
        }
        boolean current = this.ops.isCurrent(account);
        boolean switching = account.getId().equals(this.ops.switchingId());
        boolean inWorld = mc().level != null || mc().getConnection() != null;
        String label;
        boolean enabled;
        if (switching) {
            label = Lite.t("Signing in…", "正在登录…");
            enabled = false;
        } else if (current) {
            label = Lite.t("In use", "正在使用");
            enabled = false;
        } else {
            label = Lite.t("Switch account", "切换账号");
            enabled = !inWorld && !this.ops.busy();
        }
        LiteUi.button(g, button, label, current ? LiteIcons.Icon.CHECK : LiteIcons.Icon.SIGN_IN, current ? LiteUi.Style.TINTED : LiteUi.Style.PRIMARY,
            enabled && this.ui.over(button), enabled);
        if (enabled) {
            this.ui.hit(button, (b, mx, my) -> {
                if (b == 0) switchTo(account);
            });
        }
        if (inWorld && !current) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Switch accounts from the title screen", "在标题界面才能切换账号"), r.cx(), button.bottom() + 7,
                6.5F, p.ink3());
        }
    }

    /** The account's skin as a figure on a soft shadow; it leans toward the pointer and turns when dragged. */
    private void figure(GuiGraphicsExtractor g, Rect r, UUID profile, int y0, int y1) {
        LiteTheme.Palette p = LiteTheme.p();
        if (this.wideModel == null || this.slimModel == null) {
            this.wideModel = new Model.Simple(mc().getEntityModels().bakeLayer(ModelLayers.PLAYER), RenderTypes::entityTranslucent);
            this.slimModel = new Model.Simple(mc().getEntityModels().bakeLayer(ModelLayers.PLAYER_SLIM), RenderTypes::entityTranslucent);
        }
        int h = y1 - y0;
        int w = Math.round(h * 0.55F);
        int x0 = Math.round(r.cx() - w / 2F);
        // The floor shadow.
        int shadowW = Math.round(w * 1.3F);
        LiteShapes.fill(g, Math.round(r.cx() - shadowW / 2F), y1 - 7, shadowW, 10, 5F, p.wash(0.18F));
        LiteShapes.shadow(g, Math.round(r.cx() - shadowW / 4F), y1 - 4, shadowW / 2, 4, 2F, 6F, 0, Lite.withAlpha(0x000000, 0.12F));

        Rect hitArea = new Rect(x0 - 10, y0, w + 20, h);
        this.ui.hit(hitArea, (b, mx, my) -> {
            if (b != 0) return;
            float start = this.spinTarget;
            double from = mx;
            this.ui.drag(x -> this.spinTarget = start + (float) (x - from) * 2.5F);
        });
        this.spin = Lite.approach(this.spin, this.spinTarget, this.ui.dt(), 14F);

        PlayerSkin skin = skin(profile);
        Model.Simple model = skin.model() == PlayerModelType.SLIM ? this.slimModel : this.wideModel;
        float cx = r.cx(), cy = (y0 + y1) / 2F;
        int screenW = Math.max(1, mc().getWindow().getGuiScaledWidth()), screenH = Math.max(1, mc().getWindow().getGuiScaledHeight());
        float yaw = (float) Math.toDegrees(Math.atan((this.ui.mx() - cx) / (screenW / 2.0))) * 0.5F + 20F + this.spin;
        float pitch = (float) -Math.toDegrees(Math.atan((this.ui.my() - cy) / (screenH / 2.0))) * 0.4F;
        if (this.ui.mx() < -5000) {
            yaw = 20F + this.spin;
            pitch = 0F;
        }
        g.skin(model, skin.body().texturePath(), 0.97F * h / 2.125F, pitch, yaw, -1.0625F, x0, y0, x0 + w, y1, Lite.groupAlpha());
    }

    private void accountMenu(Rect anchor, AccountEntry account) {
        boolean current = this.ops.isCurrent(account);
        boolean deleteArmed = this.ui.armed("delete-" + account.getId());
        List<String> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!current) {
            items.add(Lite.t("Switch now", "立即切换"));
            actions.add(() -> switchTo(account));
        }
        if (!account.getId().equals(this.ops.manager().selectedId())) {
            items.add(Lite.t("Use on next launch", "下次启动时使用"));
            actions.add(() -> {
                this.ops.manager().selectForNextLaunch(account.getId());
                this.ui.toast(Lite.t("Next launch: ", "下次启动使用：") + account.getName());
            });
        }
        items.add(Lite.t("Copy name", "复制名字"));
        actions.add(() -> {
            mc().keyboardHandler.setClipboard(account.getName());
            this.ui.toast(Lite.t("Copied", "已复制"));
        });
        items.add(Lite.t("Copy UUID", "复制 UUID"));
        actions.add(() -> {
            mc().keyboardHandler.setClipboard(account.getProfileId().toString());
            this.ui.toast(Lite.t("Copied", "已复制"));
        });
        items.add(Lite.t("Use the launcher's account next launch", "下次启动用启动器账号"));
        actions.add(() -> {
            this.ops.useLauncherIdentity();
            this.ui.toast(Lite.t("The launcher's account will be used next launch", "下次启动将使用启动器账号"));
        });
        items.add(deleteArmed ? Lite.t("Choose again to delete", "再选一次确认删除") : Lite.t("Delete account", "删除账号"));
        actions.add(() -> {
            if (this.ui.confirm("delete-" + account.getId())) {
                String name = account.getName();
                this.ops.delete(account);
                if (account.getId().equals(this.selectedId)) this.selectedId = null;
                this.ui.toast(Lite.t("Deleted ", "已删除 ") + name);
            } else {
                this.ui.toast(Lite.t("Open the menu and choose Delete again to confirm", "再打开菜单选一次「删除」以确认"));
            }
        });
        this.ui.menu(anchor, items, -1, i -> {
            if (i >= 0 && i < actions.size()) actions.get(i).run();
        });
    }

    private void switchTo(AccountEntry account) {
        if (this.ops.isCurrent(account) || this.ops.busy()) return;
        if (mc().level != null || mc().getConnection() != null) {
            this.ui.toast(Lite.t("Go back to the title screen to switch accounts", "回到标题界面后才能切换账号"));
            return;
        }
        this.waitingSwitch = true;
        this.switchDone = false;
        this.ops.use(account, () -> {
            this.switchDone = true;
            this.ui.toast(Lite.t("Now playing as ", "已切换到 ") + account.getName());
        });
    }

    // --- right: adding an account --------------------------------------------------------------------------

    private void openAdd(int mode) {
        this.adding = true;
        this.addMode = mode;
        this.offlineError = null;
        if (mode == 1) this.ui.focus(this.offlineName);
    }

    private void add(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect back = new Rect(r.x() - 2, r.y() + 2, 16, 16);
        if (this.ui.over(back)) LiteShapes.fill(g, back.x(), back.y(), back.w(), back.h(), 8F, p.fill2());
        LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_LEFT, back.cx(), back.cy(), 9F, p.accent());
        this.ui.hit(back, (b, mx, my) -> {
            if (b == 0) this.adding = false;
        });
        LiteText.middle(g, LiteText.Face.TITLE, Lite.t("Add account", "添加账号"), r.x() + 18, r.y() + 10, 11F, p.ink());

        List<String> labels = List.of(Lite.t("Microsoft", "微软正版"), Lite.t("Offline", "离线"), Lite.t("NetEase", "网易"));
        Rect seg = new Rect(r.x(), r.y() + 26, r.w(), 20);
        float position = this.ui.animate("accounts-add-mode", this.addMode, 18F);
        LiteControls.segmented(g, seg.x(), seg.y(), seg.w(), seg.h(), labels, position, -1);
        float segW = (seg.w() - 4F) / labels.size();
        for (int i = 0; i < labels.size(); i++) {
            Rect part = new Rect(Math.round(seg.x() + 2 + segW * i), seg.y(), Math.round(segW), seg.h());
            int mode = i;
            this.ui.hit(part, (b, mx, my) -> {
                if (b == 0) openAdd(mode);
            });
        }
        Rect body = new Rect(r.x(), seg.bottom() + 14, r.w(), r.bottom() - seg.bottom() - 14);
        switch (this.addMode) {
            case 0 -> microsoft(g, body);
            case 1 -> offline(g, body);
            default -> netEase(g, body);
        }
    }

    /** A large mark, a title and a short explanation; returns where the controls under it start. */
    private int intro(GuiGraphicsExtractor g, Rect r, Runnable mark, String title, String text) {
        LiteTheme.Palette p = LiteTheme.p();
        mark.run();
        LiteText.middleCentered(g, LiteText.Face.TITLE, title, r.cx(), r.y() + 50, 10F, p.ink());
        float y = r.y() + 64;
        for (String line : LiteText.wrap(LiteText.Face.TEXT, text, 7.5F, r.w() - 16, 3)) {
            LiteText.middleCentered(g, LiteText.Face.TEXT, line, r.cx(), y, 7.5F, p.ink2());
            y += 10.5F;
        }
        return Math.round(y + 8);
    }

    private void microsoft(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        int cx = Math.round(r.cx());
        int y = intro(g, r, () -> {
            int s = 13, gap = 2, x0 = cx - s - gap / 2, y0 = r.y() + 8;
            LiteShapes.fill(g, x0, y0, s, s, 1F, MS_RED);
            LiteShapes.fill(g, x0 + s + gap, y0, s, s, 1F, MS_GREEN);
            LiteShapes.fill(g, x0, y0 + s + gap, s, s, 1F, MS_BLUE);
            LiteShapes.fill(g, x0 + s + gap, y0 + s + gap, s, s, 1F, MS_YELLOW);
        }, Lite.t("Microsoft account", "微软正版账号"), Lite.t("Sign in with Microsoft in your browser. The page opens by itself and the code is copied for you.",
            "在浏览器里登录微软账号。网页会自动打开，验证码也会自动复制。"));

        int bw = Math.min(r.w() - 20, 190);
        Rect button = new Rect(cx - bw / 2, y, bw, 22);
        if (this.ops.signingIn()) {
            String code = this.ops.deviceCode();
            if (code.isBlank()) {
                LiteText.middleCentered(g, LiteText.Face.TEXT, Lite.t("Contacting Microsoft…", "正在连接微软…"), r.cx(), y + 11, 7.5F, p.ink2());
                return;
            }
            float codeW = LiteText.width(LiteText.Face.TITLE, code, 15F) + 28;
            Rect pill = new Rect(Math.round(r.cx() - codeW / 2F), y, Math.round(codeW), 28);
            LiteShapes.fill(g, pill.x(), pill.y(), pill.w(), pill.h(), 9F, p.fill());
            LiteShapes.ring(g, pill.x(), pill.y(), pill.w(), pill.h(), 9F, 1, p.separator());
            LiteText.middleCentered(g, LiteText.Face.TITLE, code, pill.cx(), pill.cy(), 15F, p.ink());
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Copied · paste it on the page that opened, then come back", "已复制 · 在打开的网页里粘贴，完成后回到这里"),
                r.cx(), pill.bottom() + 10, 6.5F, p.ink3());
            String copy = Lite.t("Copy code", "复制验证码");
            int cw = LiteUi.buttonWidth(copy, LiteIcons.Icon.COPY, 7.5F);
            Rect copyButton = new Rect(Math.round(r.cx() - cw / 2F), pill.bottom() + 20, cw, 20);
            LiteUi.button(g, copyButton, copy, LiteIcons.Icon.COPY, LiteUi.Style.PLAIN, this.ui.over(copyButton), true);
            this.ui.hit(copyButton, (b, mx, my) -> {
                if (b != 0) return;
                mc().keyboardHandler.setClipboard(code);
                this.ui.toast(Lite.t("Copied", "已复制"));
            });
            return;
        }
        boolean enabled = !this.ops.busy();
        LiteUi.button(g, button, Lite.t("Sign in with browser", "用浏览器登录"), LiteIcons.Icon.SIGN_IN, LiteUi.Style.PRIMARY, enabled && this.ui.over(button),
            enabled);
        if (enabled) {
            this.ui.hit(button, (b, mx, my) -> {
                if (b != 0) return;
                this.waitingLogin = true;
                this.loginAdded = false;
                this.ops.microsoftLogin(account -> {
                    this.loginAdded = true;
                    this.selectedId = account.getId();
                    this.adding = false;
                    this.ui.toast(Lite.t("Added ", "已添加 ") + account.getName());
                });
            });
        }
    }

    private void offline(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        int cx = Math.round(r.cx());
        int y = intro(g, r, () -> LiteUi.tile(g, LiteIcons.Icon.PERSON, cx - 15, r.y() + 6, 30, p.accent()), Lite.t("Offline account", "离线账号"),
            Lite.t("Just a name, no sign-in. It only works on servers that don't check accounts (offline mode).",
                "只需一个名字，不用登录。只能进入不验证正版的服务器（离线模式）。"));
        int fw = Math.min(r.w() - 20, 200);
        Rect field = new Rect(cx - fw / 2, y, fw, 20);
        this.offlineName.draw(g, field, Lite.t("Username", "用户名"), this.ui.focused(this.offlineName), this.ui.over(field), LiteIcons.Icon.PERSON);
        this.ui.hit(field, (b, mx, my) -> this.ui.focus(this.offlineName));
        String note = this.offlineError != null ? this.offlineError : Lite.t("3–16 letters, digits or _", "3–16 个字符：字母、数字或下划线");
        LiteText.middleCentered(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, note, 6.5F, r.w()), r.cx(), field.bottom() + 8, 6.5F,
            this.offlineError != null ? Lite.RED : p.ink3());
        Rect button = new Rect(cx - fw / 2, field.bottom() + 18, fw, 22);
        boolean enabled = !this.offlineName.text.isBlank();
        LiteUi.button(g, button, Lite.t("Add", "添加"), LiteIcons.Icon.PLUS, LiteUi.Style.PRIMARY, enabled && this.ui.over(button), enabled);
        if (enabled) {
            this.ui.hit(button, (b, mx, my) -> {
                if (b == 0) addOffline();
            });
        }
    }

    private void addOffline() {
        String name = this.offlineName.text.strip();
        if (!name.matches("[A-Za-z0-9_]{3,16}")) {
            this.offlineError = Lite.t("Use 3–16 letters, digits or _", "需要 3–16 个字母、数字或下划线");
            return;
        }
        try {
            AccountEntry account = this.ops.addOffline(name);
            this.selectedId = account.getId();
            this.offlineName.set("");
            this.adding = false;
            this.ui.focus(null);
            this.ui.toast(Lite.t("Added ", "已添加 ") + account.getName());
        } catch (IllegalArgumentException invalid) {
            this.offlineError = invalid.getMessage();
        }
    }

    private void loadProviders() {
        if (this.providersLoaded) return;
        this.providersLoaded = true;
        try {
            List<NetEaseProvider> providers = NetEaseSession.providers();
            this.provider = providers.isEmpty() ? null : providers.getFirst();
        } catch (ServiceConfigurationError | LinkageError error) {
            this.provider = null;
            this.providersFailed = true;
        }
    }

    private void netEase(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        loadProviders();
        NetEaseSession session = this.ops.manager().netEase();
        boolean connected = session.enabled();
        int cx = Math.round(r.cx());
        int y = intro(g, r, () -> LiteIcons.centered(g, LiteIcons.Icon.NETEASE, cx, r.y() + 21, 28F, NETEASE_RED), NetEaseText.label("network").getString(),
            connected ? Lite.t("A NetEase session is active. Its servers are in the multiplayer list.", "网易会话已登录，网易服在多人游戏列表里。")
                : NetEaseText.label("invalid").getString());

        if (this.provider != null) {
            List<NetEaseProvider> providers;
            try {
                providers = NetEaseSession.providers();
            } catch (ServiceConfigurationError | LinkageError error) {
                providers = List.of();
            }
            if (providers.size() > 1) {
                String chip = NetEaseText.label("provider").getString() + "：" + this.provider.displayName();
                int w = Math.min(r.w() - 20, Math.round(LiteText.width(LiteText.Face.TEXT, chip, 7F)) + 24);
                Rect chipRect = new Rect(cx - w / 2, y, w, 18);
                LiteShapes.fill(g, chipRect.x(), chipRect.y(), chipRect.w(), chipRect.h(), 9F, this.ui.over(chipRect) ? p.fill2() : p.fill());
                LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, chip, 7F, w - 22), chipRect.x() + 9, chipRect.cy(), 7F, p.ink());
                LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_DOWN, chipRect.right() - 9, chipRect.cy(), 6.5F, p.ink3());
                List<NetEaseProvider> all = providers;
                List<String> names = all.stream().map(NetEaseProvider::displayName).toList();
                this.ui.hit(chipRect, (b, mx, my) -> {
                    if (b == 0) this.ui.menu(chipRect, names, all.indexOf(this.provider), i -> this.provider = all.get(i));
                });
                y += 26;
            }
        }

        int bw = Math.min(r.w() - 20, 190);
        Rect button = new Rect(cx - bw / 2, y, bw, 22);
        boolean enabled = !this.netEaseBusy && !this.ops.busy();
        String label = NetEaseText.label(connected ? "disconnect" : "import").getString();
        LiteUi.button(g, button, label, connected ? LiteIcons.Icon.XMARK : LiteIcons.Icon.DOWNLOAD, connected ? LiteUi.Style.DANGER : LiteUi.Style.PRIMARY,
            enabled && this.ui.over(button), enabled);
        if (enabled) {
            this.ui.hit(button, (b, mx, my) -> {
                if (b == 0) useNetEase();
            });
        }
        if (this.netEaseStatus != null) {
            float sy = button.bottom() + 10;
            for (String line : LiteText.wrap(LiteText.Face.LIGHT, this.netEaseStatus, 7F, r.w() - 16, 3)) {
                LiteText.middleCentered(g, LiteText.Face.LIGHT, line, r.cx(), sy, 7F, p.ink2());
                sy += 10F;
            }
        }
    }

    /** Imports the credential on the clipboard, or ends the session: what the other managers' NetEase button does. */
    private void useNetEase() {
        NetEaseSession session = this.ops.manager().netEase();
        boolean forget = session.enabled();
        CompletableFuture<Void> operation;
        if (forget) {
            operation = session.forget();
        } else {
            NetEaseCredential input;
            try {
                input = NetEaseCredential.parse(mc().keyboardHandler.getClipboard());
            } catch (IllegalArgumentException invalid) {
                this.netEaseStatus = NetEaseText.label("invalid").getString();
                return;
            }
            if (this.providersFailed || this.provider == null) {
                session.enableDirectory();
                this.netEaseStatus = NetEaseText.label(this.providersFailed ? "provider_error" : "format_only", input.kind()).getString();
                return;
            }
            var player = mc().getUser();
            operation = session.signIn(this.provider, input, player.getProfileId(), player.getName());
        }
        this.netEaseBusy = true;
        this.netEaseStatus = NetEaseText.label(forget ? "disconnecting" : "signing_in").getString();
        operation.whenComplete((ignored, failure) -> mc().execute(() -> {
            this.netEaseBusy = false;
            this.netEaseStatus = NetEaseText.label(failure != null ? "login_error" : forget ? "disconnected" : "connected").getString();
        }));
    }
}
