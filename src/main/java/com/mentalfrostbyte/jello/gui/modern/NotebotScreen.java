package com.mentalfrostbyte.jello.gui.modern;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.module.impl.misc.Notebot;
import com.mentalfrostbyte.jello.notebot.NbsSong;
import com.mentalfrostbyte.jello.notebot.NotePlan;
import com.mentalfrostbyte.jello.notebot.SongDownloads;
import com.mentalfrostbyte.jello.notebot.SongLibrary;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import org.jspecify.annotations.Nullable;

/**
 * Notebot's own screen: the songs in {@code sigma5/notebot} - and the ones still being downloaded from the music
 * player - what the picked one needs against what is within reach, and starting or stopping it. It owes nothing to the
 * music player: a song is a file here, played when it is asked for.
 */
public final class NotebotScreen extends Screen implements ModernBlurredBackdrop {

    private static final int BODY_TOP = ModernPage.TOP + 42;
    private static final int ROW_H = 30;
    private static final int ROW_GAP = 3;
    private static final int NEED_H = 13;
    private static final int FOOT_H = 92;
    private static final long FAILED_SHOWN_NANOS = 30_000_000_000L;

    /** What a song file holds, or why it cannot be read. */
    private record Info(long modified, @Nullable NbsSong song, @Nullable String error) {
    }

    /** A row of the list: a download under way, or a song. */
    private record Row(SongDownloads.@Nullable Job job, @Nullable Path file) {
    }

    private record Layout(int listX, int listY, int listW, int listH, int detailX, int detailY, int detailW, int detailH) {
    }

    private final @Nullable Screen parent;
    private final ModernBackdrop backdrop = new ModernBackdrop(150, 4200F);
    private final long openStart = System.nanoTime();
    private final Map<Path, Info> infos = new HashMap<>();

    private List<Row> rows = List.of();
    private @Nullable String selected;
    private float scroll;
    private float needScroll;
    private int ticks;
    private boolean deleteArmed;
    private @Nullable Map<NoteBlockInstrument, Integer> have;
    // The needs of the picked song, worked out again only when it or a switch changes.
    private @Nullable NbsSong needsOf;
    private boolean needsPiano;
    private boolean needsReuse;
    private Map<NoteBlockInstrument, Integer> needs = Map.of();

    private @Nullable ModernButton playButton;
    private @Nullable ModernButton stopButton;
    private @Nullable ModernButton deleteButton;

    public NotebotScreen(final @Nullable Screen parent) {
        super(Component.literal(ModernText.t("Notebot", "音符盒演奏")));
        this.parent = parent;
    }

    private static Notebot module() {
        return Client.getInstance().getModuleManager().get(Notebot.class);
    }

    private static SongDownloads downloads() {
        return Client.getInstance().getSongDownloads();
    }

    private Layout layout() {
        int margin = ModernPage.margin(this.width);
        int height = this.height - BODY_TOP - 10;
        int listW = Math.max(150, Math.round((this.width - 2 * margin - 10) * 0.46F));
        int detailX = margin + listW + 10;
        return new Layout(margin, BODY_TOP, listW, height, detailX, BODY_TOP, this.width - margin - detailX, height);
    }

    @Override
    protected void init() {
        if (this.selected == null) {
            this.selected = module().selectedSong();
        }
        refresh();
        buildWidgets();
    }

    @Override
    protected void repositionElements() {
        this.clearWidgets();
        this.setFocused(null);
        buildWidgets();
    }

    private void buildWidgets() {
        Layout l = layout();
        int margin = ModernPage.margin(this.width);
        this.addRenderableWidget(new ModernButton(
            margin, ModernPage.TOP, 22, 22, CommonComponents.GUI_BACK,
            ModernIcons.Icon.BACK, ModernButton.Kind.ICON, this::onClose));
        Component folder = Component.literal(ModernText.t("Song folder", "歌曲文件夹"));
        int folderW = ModernButton.widthFor(folder, true);
        this.addRenderableWidget(new ModernButton(
            this.width - margin - folderW, ModernPage.TOP, folderW, 22, folder,
            ModernIcons.Icon.LAYERS, ModernButton.Kind.GHOST, this::openFolder));

        int x = l.detailX() + 12;
        int w = l.detailW() - 24;
        int bottom = l.detailY() + l.detailH() - 10;
        int half = (w - 6) / 2;
        Notebot notebot = module();

        this.addRenderableWidget(new ModernButton(
            x, bottom - 72, half, 20,
            Component.literal(ModernText.t("Harp only: ", "全用竖琴：") + onOff(notebot.pianoOnly())),
            null, ModernButton.Kind.SECONDARY, () -> {
                notebot.setPianoOnly(!notebot.pianoOnly());
                changed();
            }));
        this.addRenderableWidget(new ModernButton(
            x + half + 6, bottom - 72, w - half - 6, 20,
            Component.literal(ModernText.t("Reuse blocks: ", "复用方块：") + onOff(notebot.reuseBlocks())),
            null, ModernButton.Kind.SECONDARY, () -> {
                notebot.setReuseBlocks(!notebot.reuseBlocks());
                changed();
            }));
        this.playButton = this.addRenderableWidget(new ModernButton(
            x, bottom - 48, w, 24, Component.literal(ModernText.t("Play on note blocks", "开始演奏")),
            ModernIcons.Icon.PLAY, ModernButton.Kind.PRIMARY, this::play));
        this.stopButton = this.addRenderableWidget(new ModernButton(
            x, bottom - 20, half, 20, Component.literal(ModernText.t("Stop", "停止")),
            ModernIcons.Icon.PAUSE, ModernButton.Kind.SECONDARY, this::stop));
        this.deleteButton = this.addRenderableWidget(new ModernButton(
            x + half + 6, bottom - 20, w - half - 6, 20, deleteLabel(),
            ModernIcons.Icon.TRASH, ModernButton.Kind.DANGER, this::delete));
        updateButtons();
    }

    private static String onOff(final boolean on) {
        return on ? ModernText.t("on", "开") : ModernText.t("off", "关");
    }

    private Component deleteLabel() {
        return Component.literal(this.deleteArmed ? ModernText.t("Really delete?", "确认删除？") : ModernText.t("Delete", "删除"));
    }

    private void changed() {
        Client.getInstance().saveConfig();
        repositionElements();
    }

    @Override
    public void tick() {
        if (++this.ticks % 10 == 0) {
            refresh();
        }
        updateButtons();
    }

    /** Lists the downloads and the songs again, and counts the note blocks within reach. */
    private void refresh() {
        List<Row> next = new ArrayList<>();
        for (SongDownloads.Job job : downloads().jobs()) {
            if (!job.over() || job.state() == SongDownloads.State.FAILED && System.nanoTime() - job.endedAt() < FAILED_SHOWN_NANOS) {
                next.add(new Row(job, null));
            }
        }
        List<Path> files = SongLibrary.files(downloads().folder());
        for (Path file : files) {
            next.add(new Row(null, file));
        }
        this.rows = next;
        if (selectedFile() == null && !files.isEmpty()) {
            select(SongLibrary.songName(files.getFirst()));
        }
        this.have = module().blocksWithinReach();
    }

    private @Nullable Path selectedFile() {
        return this.selected == null || this.selected.isBlank() ? null : SongLibrary.find(downloads().folder(), this.selected);
    }

    private Info info(final Path file) {
        long modified;
        try {
            modified = Files.getLastModifiedTime(file).toMillis();
        } catch (final IOException gone) {
            modified = -1L;
        }
        Info known = this.infos.get(file);
        if (known != null && known.modified() == modified) {
            return known;
        }
        Info read;
        try {
            read = new Info(modified, NbsSong.read(file), null);
        } catch (final IOException unreadable) {
            read = new Info(modified, null, unreadable.getMessage());
        }
        this.infos.put(file, read);
        return read;
    }

    private @Nullable NbsSong selectedSong() {
        Path file = selectedFile();
        return file == null ? null : info(file).song();
    }

    private void select(final String name) {
        if (!name.equals(this.selected)) {
            this.selected = name;
            this.needScroll = 0F;
            this.deleteArmed = false;
            if (this.deleteButton != null) {
                this.deleteButton.setMessage(deleteLabel());
            }
        }
    }

    private void updateButtons() {
        if (this.playButton != null) {
            this.playButton.active = this.minecraft.player != null && selectedSong() != null;
        }
        if (this.stopButton != null) {
            this.stopButton.active = module().isEnabled();
        }
        if (this.deleteButton != null) {
            this.deleteButton.active = selectedFile() != null;
        }
    }

    private void play() {
        Path file = selectedFile();
        if (file == null) {
            return;
        }
        Notebot notebot = module();
        notebot.selectSong(SongLibrary.songName(file));
        notebot.setEnabled(false); // switching it on again starts over with this song
        notebot.setEnabled(true);
        Client.getInstance().saveConfig();
        this.minecraft.gui.setScreen(null); // back to the world, where the progress shows
    }

    private void stop() {
        module().setEnabled(false);
        Client.getInstance().saveConfig();
        updateButtons();
    }

    private void delete() {
        Path file = selectedFile();
        if (file == null) {
            return;
        }
        if (this.deleteArmed) {
            try {
                Files.delete(file);
            } catch (final IOException ignored) {
                // It stays listed, which says as much.
            }
            this.infos.remove(file);
            this.selected = null;
            this.deleteArmed = false;
            refresh();
        } else {
            this.deleteArmed = true;
        }
        if (this.deleteButton != null) {
            this.deleteButton.setMessage(deleteLabel());
        }
        updateButtons();
    }

    private void openFolder() {
        try {
            Files.createDirectories(downloads().folder());
        } catch (final IOException ignored) {
            // Opening it then fails visibly enough.
        }
        Util.getPlatform().openPath(downloads().folder());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        this.minecraft.gui.setScreen(this.parent);
    }

    // --- input -----------------------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {
        Layout l = layout();
        double mx = event.x();
        double my = event.y();
        int top = l.listY() + 26;
        int bottom = l.listY() + l.listH() - 8;
        if (event.button() == 0 && mx >= l.listX() + 8 && mx < l.listX() + l.listW() - 8 && my >= top && my < bottom) {
            int index = (int) ((my - top + this.scroll) / (ROW_H + ROW_GAP));
            if (index >= 0 && index < this.rows.size()) {
                Path file = this.rows.get(index).file();
                if (file != null) {
                    select(SongLibrary.songName(file));
                    updateButtons();
                    if (doubleClick && this.playButton != null && this.playButton.active) {
                        play();
                    }
                }
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(final double mouseX, final double mouseY, final double scrollX, final double scrollY) {
        Layout l = layout();
        if (mouseX < l.detailX()) {
            float max = Math.max(0F, this.rows.size() * (ROW_H + ROW_GAP) - (l.listH() - 34));
            this.scroll = Math.clamp(this.scroll - (float) scrollY * 18F, 0F, max);
        } else {
            float max = Math.max(0F, this.needs.size() * NEED_H - needsHeight(l));
            this.needScroll = Math.clamp(this.needScroll - (float) scrollY * NEED_H, 0F, max);
        }
        return true;
    }

    // --- rendering -------------------------------------------------------------------------------------

    @Override
    public void extractBackground(final GuiGraphicsExtractor g, final int mouseX, final int mouseY, final float a) {
        this.backdrop.render(g, this.minecraft, this.width, this.height, mouseX, mouseY);
        this.minecraft.gui.hud.extractDeferredSubtitles();
    }

    @Override
    public void extractRenderState(final GuiGraphicsExtractor g, final int mouseX, final int mouseY, final float a) {
        Layout l = layout();
        float open = ModernStyle.easeOut((System.nanoTime() - this.openStart) / 1_000_000_000F / 0.35F);
        try (var fade = ModernStyle.alphaScope(open)) {
            ModernPage.header(g, ModernPage.margin(this.width) + 32, ModernPage.TOP + 1, "NOTEBOT", this.title.getString(), 1.55F);
            ModernPage.card(g, l.listX(), l.listY(), l.listW(), l.listH());
            ModernPage.card(g, l.detailX(), l.detailY(), l.detailW(), l.detailH());
            drawList(g, l, mouseX, mouseY);
            drawDetail(g, l);
            super.extractRenderState(g, mouseX, mouseY, a);
        }
    }

    private void drawList(final GuiGraphicsExtractor g, final Layout l, final int mouseX, final int mouseY) {
        ModernPage.label(g, l.listX() + 14, l.listY() + 10, ModernText.t("SONGS", "歌曲"));
        int top = l.listY() + 26;
        int bottom = l.listY() + l.listH() - 8;
        int x = l.listX() + 10;
        int w = l.listW() - 20;
        if (this.rows.isEmpty()) {
            float y = top + 14F;
            for (String line : ModernTypography.wrap(ModernTypography.Face.TEXT, ModernText.t(
                "No songs yet. Middle-click a song in the music player to download it, or put .nbs files in the song folder.",
                "还没有歌曲。在音乐播放器里用鼠标中键点一首歌即可下载，也可以把 .nbs 文件放进歌曲文件夹。"), 0.9F, w - 8F, 5)) {
                ModernTypography.draw(g, ModernTypography.Face.TEXT, line, x + 4F, y, 0.9F, 0xFF9DBCD0);
                y += 12F;
            }
            return;
        }

        Notebot notebot = module();
        g.enableScissor(l.listX() + 4, top, l.listX() + l.listW() - 4, bottom);
        try {
            for (int i = 0; i < this.rows.size(); i++) {
                int y = Math.round(top + i * (ROW_H + ROW_GAP) - this.scroll);
                if (y + ROW_H < top || y > bottom) {
                    continue;
                }
                Row row = this.rows.get(i);
                if (row.job() != null) {
                    drawJob(g, row.job(), x, y, w);
                    continue;
                }
                Path file = row.file();
                String name = SongLibrary.songName(file);
                boolean picked = name.equalsIgnoreCase(String.valueOf(this.selected));
                boolean playing = notebot.isEnabled() && name.equalsIgnoreCase(notebot.selectedSong());
                boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + ROW_H;
                ModernStyle.rounded(g, x, y, w, ROW_H, 7, picked ? 0x52369AD4 : hover ? 0x29FFFFFF : 0x1A07131E);
                ModernIcons.draw(g, playing ? ModernIcons.Icon.PLAY : ModernIcons.Icon.NOTE, x + 8F, y + 9F, 12F,
                    playing ? 0xFF8FE8D8 : 0xFF8AA8BC);
                ModernTypography.draw(g, ModernTypography.Face.TEXT, ModernTypography.ellipsize(name, w - 34),
                    x + 28F, y + 5F, 1.0F, 0xFFF2F8FC);
                Info info = info(file);
                ModernTypography.draw(g, ModernTypography.Face.TEXT,
                    info.song() == null ? ModernText.t("Cannot be read", "无法读取") : summary(info.song()),
                    x + 28F, y + 18F, 0.78F, info.song() == null ? ModernRows.BAD : 0xFF7FA0B5);
            }
        } finally {
            g.disableScissor();
        }
    }

    private static void drawJob(final GuiGraphicsExtractor g, final SongDownloads.Job job, final int x, final int y, final int w) {
        boolean failed = job.state() == SongDownloads.State.FAILED;
        ModernStyle.rounded(g, x, y, w, ROW_H, 7, failed ? 0x333A1822 : 0x2E2E9BD6);
        ModernTypography.draw(g, ModernTypography.Face.TEXT, ModernTypography.ellipsize(job.track().title(), w - 16),
            x + 8F, y + 5F, 1.0F, 0xFFF2F8FC);
        ModernTypography.draw(g, ModernTypography.Face.TEXT,
            ModernTypography.ellipsize(MusicBrowse.describe(job), Math.round((w - 16) / 0.78F)),
            x + 8F, y + 17F, 0.78F, failed ? ModernRows.BAD : 0xFFB6E5FF);
        if (job.state() == SongDownloads.State.TRANSCRIBING) {
            ModernStyle.rounded(g, x + 8, y + ROW_H - 3, Math.max(1, Math.round((w - 16) * job.progress())), 2, 1, ModernStyle.GLOW);
        }
    }

    private static String summary(final NbsSong song) {
        long seconds = Math.round(song.lastTick() / song.ticksPerGameTick() / 20.0);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
            + ModernText.t("  ·  " + song.noteCount() + " notes", "  ·  " + song.noteCount() + " 个音符");
    }

    private int needsHeight(final Layout l) {
        return Math.max(0, l.detailH() - FOOT_H - 78);
    }

    private void drawDetail(final GuiGraphicsExtractor g, final Layout l) {
        int x = l.detailX() + 12;
        int w = l.detailW() - 24;
        int y = l.detailY() + 12;
        Path file = selectedFile();
        NbsSong song = selectedSong();
        if (file == null) {
            ModernTypography.draw(g, ModernTypography.Face.DISPLAY, ModernText.t("Pick a song", "选一首歌"), x, y, 1.2F, 0xFFF2F8FC);
        } else {
            ModernTypography.draw(g, ModernTypography.Face.DISPLAY,
                ModernTypography.ellipsize(SongLibrary.songName(file), Math.round(w / 1.2F)), x, y, 1.2F, 0xFFF2F8FC);
            Info info = info(file);
            ModernTypography.draw(g, ModernTypography.Face.TEXT,
                ModernTypography.ellipsize(song == null ? String.valueOf(info.error()) : summary(song), Math.round(w / 0.85F)),
                x, y + 18F, 0.85F, song == null ? ModernRows.BAD : 0xFF9DB9CF);
        }

        Notebot notebot = module();
        if (song != null) {
            if (song != this.needsOf || notebot.pianoOnly() != this.needsPiano || notebot.reuseBlocks() != this.needsReuse) {
                this.needsOf = song;
                this.needsPiano = notebot.pianoOnly();
                this.needsReuse = notebot.reuseBlocks();
                this.needs = NotePlan.perInstrument(NotePlan.requirements(song, this.needsPiano, this.needsReuse));
            }
            drawNeeds(g, l, x, w);
        }

        int statusY = l.detailY() + l.detailH() - FOOT_H - 4;
        String progress = notebot.progressLine();
        String status = notebot.isEnabled()
            ? ModernText.t("Running: ", "进行中：") + notebot.selectedSong() + (progress == null ? "" : "  " + progress)
            : this.minecraft.player == null
                ? ModernText.t("Join a world to play", "进入世界后才能演奏")
                : ModernText.t("Not running", "未在演奏");
        ModernTypography.draw(g, ModernTypography.Face.TEXT, ModernTypography.ellipsize(status, Math.round(w / 0.85F)),
            x, statusY, 0.85F, notebot.isEnabled() ? 0xFF9EE8C8 : 0xFF7FA0B5);
    }

    private void drawNeeds(final GuiGraphicsExtractor g, final Layout l, final int x, final int w) {
        int labelY = l.detailY() + 46;
        ModernPage.label(g, x, labelY, this.have == null
            ? ModernText.t("NOTE BLOCKS NEEDED", "需要的音符盒")
            : ModernText.t("NOTE BLOCKS: IN REACH / NEEDED", "音符盒：身边 / 需要"));
        int top = labelY + 14;
        int bottom = top + needsHeight(l);
        if (bottom <= top) {
            return;
        }
        g.enableScissor(x - 2, top, x + w + 2, bottom);
        try {
            float y = top - this.needScroll;
            for (Map.Entry<NoteBlockInstrument, Integer> need : this.needs.entrySet()) {
                int count = need.getValue();
                int near = this.have == null ? -1 : this.have.getOrDefault(need.getKey(), 0);
                int colour = near < 0 ? 0xFFD9EAF5 : near >= count ? 0xFF9EE8C8 : ModernRows.BAD;
                String amount = near < 0 ? String.valueOf(count) : near + " / " + count;
                String line = instrumentName(need.getKey()) + "  " + ModernText.t(
                    "on " + Notebot.baseBlock(need.getKey(), false), "下方放" + Notebot.baseBlock(need.getKey(), true));
                float amountW = ModernTypography.width(ModernTypography.Face.TEXT, amount, 0.85F);
                ModernTypography.draw(g, ModernTypography.Face.TEXT,
                    ModernTypography.ellipsize(line, Math.round((w - amountW - 8F) / 0.85F)), x, y, 0.85F, 0xFFC4DDEB);
                ModernTypography.draw(g, ModernTypography.Face.TEXT, amount, x + w - amountW, y, 0.85F, colour);
                y += NEED_H;
            }
        } finally {
            g.disableScissor();
        }
    }

    private static String instrumentName(final NoteBlockInstrument instrument) {
        String chinese = switch (instrument) {
            case HARP -> "竖琴";
            case BASS -> "贝斯";
            case BASEDRUM -> "底鼓";
            case SNARE -> "小军鼓";
            case HAT -> "击鼓沿";
            case GUITAR -> "吉他";
            case FLUTE -> "长笛";
            case BELL -> "铃铛";
            case CHIME -> "管钟";
            case XYLOPHONE -> "木琴";
            case IRON_XYLOPHONE -> "铁木琴";
            case COW_BELL -> "牛铃";
            case DIDGERIDOO -> "迪吉里杜管";
            case BIT -> "芯片音";
            case BANJO -> "班卓琴";
            case PLING -> "扣弦";
            default -> instrument.getSerializedName();
        };
        return ModernText.t(instrument.getSerializedName().replace('_', ' '), chinese);
    }
}
