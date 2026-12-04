package com.mentalfrostbyte.jello.music.qq;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * QQ Music's public web endpoints, used to find word-by-word QRC lyrics for a song NetEase only has line-timed
 * lyrics for (ported from SigmaClient):
 * <pre>search(title artist) -> {@link QQMusicMatcher} picks the candidate -> {@link #fetchQrc} -> {@link QQMusicDecoder}</pre>
 * Neither endpoint needs a login.
 */
public final class QQMusicApi {
    // The web client's search. The older c.y.qq.com/soso/fcgi-bin/client_search_cp answers every query with HTTP 500.
    private static final String SEARCH_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String SUGGEST_URL = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?format=json&key=";
    private static final String DETAIL_URL = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?format=json&songmid=";
    // The old desktop-client endpoint: XML carrying the lyrics as hex (triple modified-DES + zlib). Numeric ids only.
    private static final String LYRIC_URL = "https://c.y.qq.com/qqmusic/fcgi-bin/lyric_download.fcg";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int TIMEOUT_MS = 8_000;

    /** A search result. {@code durationMs} is 0 when unknown. */
    public record QQTrack(long songId, String songMid, String name, String artist, String album, long durationMs) {}

    private QQMusicApi() {}

    public static List<QQTrack> search(String keyword, int limit) throws IOException {
        if (keyword == null || keyword.isBlank()) return new ArrayList<>();
        try {
            return results(request(SEARCH_URL, searchRequest(keyword.trim(), Math.max(1, limit)), "https://y.qq.com/"));
        } catch (IOException refused) {
            // After a few quick questions the search turns a client away for a while; the search box's suggestions
            // don't, though they only name a handful of songs and not how long they are.
            String mids = String.join(",", suggested(request(SUGGEST_URL + URLEncoder.encode(plain(keyword), StandardCharsets.UTF_8),
                null, "https://y.qq.com/")));
            if (mids.isEmpty()) throw refused;
            return details(request(DETAIL_URL + URLEncoder.encode(mids, StandardCharsets.UTF_8), null, "https://y.qq.com/"));
        }
    }

    /** {@code keyword} without its bracketed notes ("(Remix)", "（Live）"), with which the suggestions find nothing. */
    static String plain(String keyword) {
        String bare = keyword.replaceAll("[\\(（\\[【].*?[\\)）\\]】]", " ").replaceAll("\\s+", " ").trim();
        return bare.isEmpty() ? keyword.trim() : bare;
    }

    /** The mids of the songs in a suggestion reply. */
    static List<String> suggested(String reply) {
        List<String> mids = new ArrayList<>();
        JsonObject song = child(child(JsonParser.parseString(reply), "data"), "song");
        if (song == null || !song.has("itemlist") || !song.get("itemlist").isJsonArray()) return mids;
        for (JsonElement element : song.getAsJsonArray("itemlist")) {
            if (element.isJsonObject() && element.getAsJsonObject().has("mid")) mids.add(element.getAsJsonObject().get("mid").getAsString());
        }
        return mids;
    }

    /** The songs of a song-detail reply. */
    static List<QQTrack> details(String reply) {
        List<QQTrack> tracks = new ArrayList<>();
        JsonElement root = JsonParser.parseString(reply);
        if (!root.isJsonObject() || !root.getAsJsonObject().has("data") || !root.getAsJsonObject().get("data").isJsonArray()) return tracks;
        add(tracks, root.getAsJsonObject().getAsJsonArray("data"));
        return tracks;
    }

    private static void add(List<QQTrack> tracks, JsonArray songs) {
        for (JsonElement element : songs) {
            if (!element.isJsonObject()) continue;
            QQTrack track = parse(element.getAsJsonObject());
            if (track != null) tracks.add(track);
        }
    }

    static String searchRequest(String keyword, int limit) {
        JsonObject comm = new JsonObject();
        // Which client is asking; the search answers nothing, or refuses, for most other pairs.
        comm.addProperty("ct", 19);
        comm.addProperty("cv", 1845);
        comm.addProperty("uin", "0");
        JsonObject param = new JsonObject();
        param.addProperty("grp", 1);
        param.addProperty("num_per_page", limit);
        param.addProperty("page_num", 1);
        param.addProperty("query", keyword);
        param.addProperty("search_type", 0);
        JsonObject search = new JsonObject();
        search.addProperty("module", "music.search.SearchCgiService");
        search.addProperty("method", "DoSearchForQQMusicDesktop");
        search.add("param", param);
        JsonObject body = new JsonObject();
        body.add("comm", comm);
        body.add("req", search);
        return body.toString();
    }

    /** The songs in a search reply; a refused request is an error, not an empty result. */
    static List<QQTrack> results(String reply) throws IOException {
        List<QQTrack> tracks = new ArrayList<>();
        JsonObject answer = child(JsonParser.parseString(reply), "req");
        if (answer == null || !answer.has("code") || answer.get("code").getAsInt() != 0) {
            throw new IOException("QQ Music refused the search" + (answer == null || !answer.has("code") ? "" : " (code " + answer.get("code") + ")"));
        }
        JsonObject song = child(child(child(answer, "data"), "body"), "song");
        if (song == null || !song.has("list") || !song.get("list").isJsonArray()) return tracks;
        add(tracks, song.getAsJsonArray("list"));
        return tracks;
    }

    /**
     * A song's lyrics from QQ Music: the QRC ({@code content}, word-timed, possibly still wrapped in XML), its
     * translation ({@code contentts}, LRC timed like the QRC's lines) and romanization ({@code contentroma}, QRC);
     * {@code null} for any the song doesn't have.
     */
    public record QQLyrics(@Nullable String qrc, @Nullable String translation, @Nullable String romanization) {}

    public static @Nullable QQLyrics fetchLyrics(long songId) throws IOException {
        if (songId <= 0L) return null;
        String xml = request(LYRIC_URL + "?version=15&miniversion=82&lrctype=4&musicid=" + songId, null, "https://y.qq.com/portal/player.html");
        return new QQLyrics(section(xml, "content"), section(xml, "contentts"), section(xml, "contentroma"));
    }

    /** The decrypted QRC for {@code songId} (possibly still wrapped in XML), or {@code null} if there is none. */
    public static @Nullable String fetchQrc(long songId) throws IOException {
        QQLyrics lyrics = fetchLyrics(songId);
        return lyrics == null ? null : lyrics.qrc();
    }

    /** The CDATA of {@code <tag>}: encrypted hex (decrypted here) or, for some tags, plain text. */
    private static @Nullable String section(String xml, String tag) {
        int open = xml.indexOf("<" + tag + ">");
        if (open < 0) open = xml.indexOf("<" + tag + " ");
        if (open < 0) return null;
        int start = xml.indexOf("<![CDATA[", open);
        int close = xml.indexOf("</" + tag + ">", open);
        if (start < 0 || (close >= 0 && start > close)) return null;
        int end = xml.indexOf("]]>", start);
        if (end < 0) return null;
        String text = xml.substring(start + 9, end).trim();
        if (text.isEmpty()) return null;
        return text.chars().allMatch(c -> Character.digit(c, 16) >= 0) ? QQMusicDecoder.decryptLyrics(text) : text;
    }

    private static @Nullable JsonObject child(@Nullable JsonElement parent, String name) {
        if (parent == null || !parent.isJsonObject()) return null;
        JsonElement child = parent.getAsJsonObject().get(name);
        return child != null && child.isJsonObject() ? child.getAsJsonObject() : null;
    }

    private static @Nullable QQTrack parse(JsonObject song) {
        try {
            long id = song.has("songid") ? song.get("songid").getAsLong() : song.has("id") ? song.get("id").getAsLong() : 0L;
            if (id <= 0L) return null;
            String mid = song.has("songmid") ? song.get("songmid").getAsString() : song.has("mid") ? song.get("mid").getAsString() : "";
            String name = song.has("songname") ? song.get("songname").getAsString() : song.has("name") ? song.get("name").getAsString() : "";
            StringBuilder artist = new StringBuilder();
            if (song.has("singer") && song.get("singer").isJsonArray()) {
                JsonArray singers = song.getAsJsonArray("singer");
                for (JsonElement singer : singers) {
                    if (singer.isJsonObject() && singer.getAsJsonObject().has("name")) {
                        artist.append(artist.isEmpty() ? "" : "/").append(singer.getAsJsonObject().get("name").getAsString());
                    }
                }
            }
            JsonObject disc = child(song, "album");
            String album = disc != null && disc.has("name") ? disc.get("name").getAsString() : "";
            long duration = song.has("interval") ? song.get("interval").getAsLong() * 1000L : 0L;
            return new QQTrack(id, mid, name, artist.toString(), album, duration);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** GETs {@code url}, or POSTs {@code json} to it. */
    private static String request(String url, @Nullable String json, String referer) throws IOException {
        HttpURLConnection conn = (HttpURLConnection)URI.create(url).toURL().openConnection();
        try {
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Referer", referer);
            if (json != null) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = conn.getResponseCode();
            try (InputStream in = status < 400 ? conn.getInputStream() : conn.getErrorStream()) {
                if (in == null) throw new IOException("HTTP " + status + " from QQ Music");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                in.transferTo(out);
                return out.toString(StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }
}
