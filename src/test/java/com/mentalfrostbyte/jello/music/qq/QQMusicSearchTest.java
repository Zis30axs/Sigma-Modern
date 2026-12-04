package com.mentalfrostbyte.jello.music.qq;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The search request and its reply, in the shape the live service uses. The songs here are made up. */
class QQMusicSearchTest {

    @Test
    void asksTheSearchServiceForSongs() {
        JsonObject body = JsonParser.parseString(QQMusicApi.searchRequest("蓝 Someone", 8)).getAsJsonObject();

        JsonObject request = body.getAsJsonObject("req");
        assertEquals("music.search.SearchCgiService", request.get("module").getAsString());
        assertEquals("蓝 Someone", request.getAsJsonObject("param").get("query").getAsString());
        assertEquals(8, request.getAsJsonObject("param").get("num_per_page").getAsInt());
        assertEquals(19, body.getAsJsonObject("comm").get("ct").getAsInt());
    }

    @Test
    void readsTheSongsOfAReply() throws IOException {
        String reply = """
            {"code":0,"req":{"code":0,"data":{"body":{"song":{"list":[
              {"id":11,"mid":"abc","name":"Blue","singer":[{"name":"Someone"},{"name":"Other"}],
               "album":{"name":"Sky"},"interval":201},
              {"name":"no id"}
            ]}}}}}
            """;

        List<QQMusicApi.QQTrack> tracks = QQMusicApi.results(reply);

        assertEquals(List.of(new QQMusicApi.QQTrack(11L, "abc", "Blue", "Someone/Other", "Sky", 201_000L)), tracks);
        assertTrue(QQMusicApi.results("{\"code\":0,\"req\":{\"code\":0,\"data\":{}}}").isEmpty());
    }

    @Test
    void readsSuggestionsAndTheirDetails() {
        assertEquals(List.of("abc", "def"), QQMusicApi.suggested(
            "{\"code\":0,\"data\":{\"song\":{\"itemlist\":[{\"id\":\"11\",\"mid\":\"abc\"},{\"mid\":\"def\"}]}}}"));
        assertTrue(QQMusicApi.suggested("{\"code\":0,\"data\":{}}").isEmpty());
        assertEquals("Blue Someone", QQMusicApi.plain("Blue(Remix) Someone"));
        assertEquals("蓝 Someone", QQMusicApi.plain("蓝（Live版） Someone"));
        assertEquals("(Remix)", QQMusicApi.plain("(Remix)"));
        assertEquals(List.of(new QQMusicApi.QQTrack(11L, "abc", "Blue", "Someone", "", 61_000L)), QQMusicApi.details(
            "{\"code\":0,\"data\":[{\"id\":11,\"mid\":\"abc\",\"name\":\"Blue\",\"singer\":[{\"name\":\"Someone\"}],\"interval\":61}]}"));
    }

    @Test
    void aRefusedSearchIsAnError() {
        assertThrows(IOException.class, () -> QQMusicApi.results("{\"code\":0,\"req\":{\"code\":2001}}"));
        assertThrows(IOException.class, () -> QQMusicApi.results("{\"code\":500001}"));
    }
}
