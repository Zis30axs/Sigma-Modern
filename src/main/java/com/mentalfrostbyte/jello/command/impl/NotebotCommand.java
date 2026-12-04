package com.mentalfrostbyte.jello.command.impl;

import com.mentalfrostbyte.jello.command.Command;
import com.mentalfrostbyte.jello.command.CommandContext;
import com.mentalfrostbyte.jello.module.impl.gui.NotebotMenu;
import com.mentalfrostbyte.jello.module.impl.misc.Notebot;
import com.mentalfrostbyte.jello.notebot.SongLibrary;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.util.Util;

/** {@code .notebot}: opens Notebot's screen, or picks a song from {@code sigma5/notebot} and starts or stops it. */
public final class NotebotCommand implements Command {

    private static final List<String> SUBCOMMANDS = List.of("gui", "list", "play", "stop", "folder");

    @Override
    public String name() {
        return "notebot";
    }

    @Override
    public String usage() {
        return "[gui|list|play [song]|stop|folder]";
    }

    @Override
    public String description() {
        return "Plays .nbs songs on the note blocks around you.";
    }

    @Override
    public String descriptionZh() {
        return "用身边的音符盒演奏 .nbs 歌曲。";
    }

    @Override
    public void execute(final CommandContext ctx, final String[] args) {
        Notebot module = ctx.modules().get(Notebot.class);
        Path folder = folder(ctx);
        String sub = args.length == 0 ? "gui" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            // Through the module: its screen opens on the next tick, once the chat screen has closed.
            case "gui" -> {
                create(folder);
                ctx.modules().get(NotebotMenu.class).setEnabled(true);
            }
            case "list" -> {
                create(folder);
                List<String> songs = SongLibrary.names(folder);
                if (songs.isEmpty()) {
                    ctx.reply(ctx.t("No songs yet. Put .nbs files in " + folder, "还没有歌曲。请把 .nbs 文件放进 " + folder));
                    return;
                }
                ctx.reply(ctx.t("Songs (" + songs.size() + "):", "歌曲（" + songs.size() + "）："));
                for (String song : songs) {
                    ctx.raw((song.equalsIgnoreCase(module.selectedSong()) ? "  §a" : "  §f") + song);
                }
                ctx.raw("  §7" + ctx.prefix() + "notebot play <" + ctx.t("song", "歌名") + ">");
            }
            case "play" -> {
                String wanted = args.length >= 2
                    ? String.join(" ", Arrays.copyOfRange(args, 1, args.length))
                    : module.selectedSong();
                if (wanted.isBlank()) {
                    ctx.error(ctx.t("Usage: " + ctx.prefix() + "notebot play <song>",
                        "用法：" + ctx.prefix() + "notebot play <歌名>"));
                    return;
                }
                Path file = SongLibrary.find(folder, wanted);
                if (file == null) {
                    ctx.error(ctx.t("No song called " + wanted + " in " + folder,
                        folder + " 里没有名为 " + wanted + " 的歌曲"));
                    return;
                }
                module.selectSong(SongLibrary.songName(file));
                module.setEnabled(false); // switching it on again starts over with the new song
                module.setEnabled(true);
                ctx.saveConfig();
                ctx.reply(ctx.t("Starting §a" + SongLibrary.songName(file), "开始准备 §a" + SongLibrary.songName(file)));
            }
            case "stop" -> {
                if (!module.isEnabled()) {
                    ctx.error(ctx.t("Notebot is not running.", "Notebot 没有在运行。"));
                    return;
                }
                module.setEnabled(false);
                ctx.saveConfig();
                ctx.reply(ctx.t("Stopped.", "已停止。"));
            }
            case "folder" -> {
                create(folder);
                Util.getPlatform().openPath(folder);
                ctx.reply(folder.toString());
            }
            default -> ctx.error(ctx.t("Usage: ", "用法：") + ctx.prefix() + "notebot " + usage());
        }
    }

    @Override
    public List<String> suggest(final CommandContext ctx, final String[] args) {
        if (args.length == 1) {
            return matching(SUBCOMMANDS, args[0]);
        }
        if (args.length == 2 && "play".equalsIgnoreCase(args[0])) {
            return matching(SongLibrary.names(folder(ctx)), args[1]);
        }
        return List.of();
    }

    private static List<String> matching(final List<String> candidates, final String typed) {
        List<String> matches = new ArrayList<>();
        for (String candidate : candidates) {
            if (candidate.regionMatches(true, 0, typed, 0, typed.length())) {
                matches.add(candidate);
            }
        }
        return matches;
    }

    /** The song folder sits beside the config profiles. */
    private static Path folder(final CommandContext ctx) {
        return ctx.profilesDirectory().resolveSibling(SongLibrary.FOLDER);
    }

    private static void create(final Path folder) {
        try {
            Files.createDirectories(folder);
        } catch (final IOException ignored) {
            // It then lists as empty, and the reply names the folder.
        }
    }
}
