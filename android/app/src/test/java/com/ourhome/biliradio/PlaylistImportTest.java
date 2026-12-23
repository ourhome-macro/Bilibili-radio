package com.ourhome.biliradio;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PlaylistImportTest {
    private static final String KUGOU = "https://m.kugou.com/share/zlist.html?uid=5001&listid=19&type=0";
    private static final String COLLECTION = "https://www.kugou.com/yy/special/single/collection_3_5001_19_0.html";
    private static final String MOBILE = "https://m.kugou.com/songlist/gcid_3abc9/";
    private static final String CLOUD = "https://music.163.com/#/playlist?id=90123&creatorId=110";
    private static final String SONGS = "https://mobiles.kugou.com/api/v3/special/song?specialid=678&page=";
    private static final String DESKTOP_HTML = """
            <script>var data=[{"songname":"风","singername":"小星"},{"audio_name":"云","author_name":"小雨"}],specialData={};
            var specialInfo = {"name":"路上","encode_gcid":"gcid_3abc9"};</script>
            """;
    private static final String MOBILE_HTML = """
            <script>window.$output = {"info":{"listinfo":{"count":3,"name":"路上","specialid":678},
            "songs":[{"name":"小星 - 风","singerinfo":[{"name":"小星"}]}]}};</script>
            """;

    private static PublicPlaylists.Page body(String text) { return new PublicPlaylists.Page(text, null); }

    @Test public void recognizesOnlySupportedPlaylistLinks() {
        assertEquals(CLOUD, PublicPlaylists.share("分享歌单《测试》 " + CLOUD + "，快来听"));
        assertTrue(PlaylistImport.isShare("https://y.music.163.com/m/playlist?id=90123"));
        assertTrue(PlaylistImport.isShare("酷狗概念版分享 http://t1.kugou.com/ABC123"));
        assertTrue(PlaylistImport.isShare("酷狗音乐 " + KUGOU));
        assertTrue(PlaylistImport.isShare(MOBILE));
        assertFalse(PlaylistImport.isShare("https://www.bilibili.com/video/BV16A4y1D7fW"));
        assertFalse(PlaylistImport.isShare("https://music.163.com/song?id=1"));
        assertFalse(PlaylistImport.isShare("https://www.kugou.com/mixsong/a.html"));
        assertFalse(PlaylistImport.isShare("https://music.163.com.evil.example/playlist?id=5"));
        assertFalse(PlaylistImport.isShare("https://kugou.com@127.0.0.1/share/?chain=1"));
        assertFalse(PlaylistImport.isShare("https://www.kugou.com:8443/share/?chain=1"));
    }

    @Test public void redirectsStayWithinProviderAndHaveALimit() {
        for (String target : Arrays.asList("https://127.0.0.1/", "file:///sdcard/", "https://music.163.com/playlist?id=1", "https://t1.kugou.com/loop")) {
            List<String> calls = new ArrayList<>();
            PublicPlaylists source = new PublicPlaylists(url -> {
                calls.add(url);
                return new PublicPlaylists.Page("", target);
            });
            assertThrows(IOException.class, () -> source.resolve("https://t1.kugou.com/loop"));
            assertEquals(1, calls.size());
        }
    }

    @Test public void conceptShareKeepsOrderAndWarnsAboutIncompletePreviews() throws Exception {
        PublicPlaylists source = new PublicPlaylists(url -> switch (url) {
            case "https://t1.kugou.com/shareA" -> new PublicPlaylists.Page("", KUGOU);
            case COLLECTION -> body(DESKTOP_HTML);
            case MOBILE -> body(MOBILE_HTML);
            case SONGS + "1&pagesize=100" -> body("{\"status\":0}");
            default -> throw new AssertionError(url);
        });
        PlaylistImport.Result result = source.resolve("https://t1.kugou.com/shareA");
        assertEquals("路上", result.name());
        assertEquals("风 小星", result.songs().get(0).query());
        assertEquals("云 小雨", result.songs().get(1).query());
        assertTrue(result.warning().contains("2 / 3"));
        assertEquals(result, source.resolve("https://m.kugou.com/share/zlist.html?global_collection_id=collection_3_5001_19_0"));
        assertEquals(result, source.resolve("https://www.kugou.com/share/zlist.html?global_collection_id=3_5001_19_0"));
    }

    private static String songPage(int offset, int count) {
        List<String> songs = new ArrayList<>();
        for (int index = offset; index < offset + count; index++) songs.add("{\"filename\":\"歌手 - 曲目" + index + "\"}");
        return "{\"status\":1,\"data\":{\"total\":105,\"info\":[" + String.join(",", songs) + "]}}";
    }

    @Test public void kugouUsesPublicPagesBeyondThirtyForSharesAndMobilePreviews() throws Exception {
        PublicPlaylists source = new PublicPlaylists(url -> switch (url) {
            case COLLECTION, "https://www.kugou.com/yy/special/single/678.html" -> body(DESKTOP_HTML);
            case MOBILE -> body(MOBILE_HTML.replace("\"count\":3", "\"count\":105"));
            case SONGS + "1&pagesize=100" -> body(songPage(1, 100));
            case SONGS + "2&pagesize=100" -> body(songPage(101, 5));
            default -> throw new AssertionError(url);
        });
        for (String link : List.of(KUGOU, MOBILE, COLLECTION)) {
            PlaylistImport.Result result = source.resolve(link);
            assertEquals(105, result.songs().size());
            assertEquals("曲目31 歌手", result.songs().get(30).query());
            assertEquals("曲目105 歌手", result.songs().get(104).query());
            assertTrue(result.warning().isEmpty());
        }
    }

    @Test public void kugouRepeatedOrFailedPagesKeepBestAvailablePartialList() throws Exception {
        for (boolean repeat : List.of(true, false)) {
            PublicPlaylists source = new PublicPlaylists(url -> switch (url) {
                case MOBILE -> body(MOBILE_HTML.replace("\"count\":3", "\"count\":105"));
                case SONGS + "1&pagesize=100" -> body(songPage(1, 100));
                case SONGS + "2&pagesize=100" -> body(repeat ? songPage(1, 100) : "not json");
                default -> throw new IOException("页面不可用");
            });
            PlaylistImport.Result result = source.resolve(MOBILE);
            assertEquals(100, result.songs().size());
            assertTrue(result.warning().contains("100 / 105"));
        }
    }

    @Test public void kugouMobileFallsBackToAvailablePublicSongs() throws Exception {
        PublicPlaylists source = new PublicPlaylists(url -> {
            if (url.equals(MOBILE)) return body(MOBILE_HTML);
            throw new IOException("网络不可用");
        });
        PlaylistImport.Result partial = source.resolve(MOBILE);
        assertEquals("风 小星", partial.songs().get(0).query());
        assertTrue(partial.warning().contains("1 / 3"));
        assertThrows(IOException.class, () -> new PublicPlaylists(url -> body("<html>登录后查看</html>")).resolve(MOBILE));
    }

    @Test public void kugouCatalogExpandsMobilePreviewWhenDesktopPageHasMoreSongs() throws Exception {
        PublicPlaylists source = new PublicPlaylists(url -> switch (url) {
            case "https://m.kugou.com/plist/list/29y7n5e/?json=true" -> body("""
                    {"info":{"list":{"specialid":678,"specialname":"路上"}},
                    "list":{"list":{"total":2,"info":[{"filename":"小星 - 风"}]}}}
                    """);
            case "https://www.kugou.com/yy/special/single/678.html" -> body(DESKTOP_HTML);
            default -> throw new AssertionError(url);
        });
        PlaylistImport.Result result = source.resolve("https://m.kugou.com/plist/list/29y7n5e/");
        assertEquals(2, result.songs().size());
        assertTrue(result.warning().isEmpty());
    }

    @Test public void netEaseResolvesShortLinksAndFillsMissingTitlesInPlaylistOrder() throws Exception {
        PublicPlaylists source = new PublicPlaylists(url -> switch (url) {
            case "https://163cn.tv/link" -> new PublicPlaylists.Page("", CLOUD);
            case "https://music.163.com/api/v6/playlist/detail?id=90123&n=1000&s=0" -> body("""
                    {"code":200,"playlist":{"name":"旅行","trackCount":4,
                    "trackIds":[{"id":11},{"id":13},{"id":12},{"id":13}],
                    "tracks":[{"id":13,"name":"夜","ar":[{"name":"甲"},{"name":"乙"}]}]}}
                    """);
            case "https://music.163.com/api/song/detail/?ids=%5B11%2C12%5D" -> body("""
                    {"songs":[{"id":12,"name":"星"},{"id":11,"name":"光","artists":[{"name":"丁"}]}]}
                    """);
            default -> throw new AssertionError(url);
        });
        PlaylistImport.Result result = source.resolve("https://163cn.tv/link");
        assertEquals("旅行", result.name());
        assertEquals("光 丁", result.songs().get(0).query());
        assertEquals("夜 甲、乙", result.songs().get(1).query());
        assertEquals("星", result.songs().get(2).query());
        assertEquals(result.songs().get(1), result.songs().get(3));
        assertTrue(result.warning().isEmpty());
    }

    @Test public void netEaseUnavailableDetailsNeverPretendTheListIsComplete() throws Exception {
        PublicPlaylists source = new PublicPlaylists(url -> body("""
                {"code":200,"playlist":{"name":"测试","trackCount":10,"trackIds":[1,2],"tracks":[{"id":2,"name":"月"}]}}
                """));
        assertTrue(source.resolve(CLOUD).warning().contains("1 / 10"));
        assertThrows(IOException.class, () -> new PublicPlaylists(url -> body("{\"code\":401}")).resolve(CLOUD));
    }

    @Test public void pastedLinesPreserveVersionsAndDuplicates() throws Exception {
        PlaylistImport.Result result = PlaylistImport.read("歌手 - 旅途 - Live\r\n\n海浪\n歌手 - 旅途 - Live");
        assertEquals(new PlaylistImport.Song("旅途 - Live", "歌手"), result.songs().get(0));
        assertEquals("海浪", result.songs().get(1).query());
        assertEquals(result.songs().get(0), result.songs().get(2));
    }

    @Test public void csvHandlesQuotesColumnsAndChineseEncodings() throws Exception {
        String csv = "歌手,歌曲名称,专辑\r\n小雨,\"风,雨\"\"雪\",音乐\r\n小星,云,音乐";
        for (Charset charset : Arrays.asList(StandardCharsets.UTF_8, StandardCharsets.UTF_16, Charset.forName("GB18030"))) {
            PlaylistImport.Result result = PlaylistImport.readFile(new ByteArrayInputStream(csv.getBytes(charset)));
            assertEquals(new PlaylistImport.Song("风,雨\"雪", "小雨"), result.songs().get(0));
            assertEquals("云 小星", result.songs().get(1).query());
        }
        assertEquals("星光 歌者", PlaylistImport.read("\ufeff歌曲名\t歌手\n星光\t歌者").songs().get(0).query());
    }

    @Test public void jsonHandlesCommonExportsWithoutContactingSource() throws Exception {
        String data = """
                {"playlist":{"name":"我的歌单","tracks":[{"name":"星光","ar":[{"name":"歌者"}]},
                {"FileName":"小星 - 月亮"},{"SongName":"远方","SingerName":"小雨"}]}}
                """;
        PlaylistImport.Result imported = PlaylistImport.readFile(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
        assertEquals("我的歌单", imported.name());
        assertEquals("星光 歌者", imported.songs().get(0).query());
        assertEquals("月亮 小星", imported.songs().get(1).query());
        assertEquals("远方 小雨", imported.songs().get(2).query());
        assertEquals(2, PlaylistImport.read("[\"星光\",\"夜\"]").songs().size());
        assertEquals(1, PlaylistImport.read("[ [\"歌名\",\"歌手\"] ]").songs().size());
    }

    @Test public void emptyInvalidOrOversizeFilesAreNotStoredAsSongs() {
        for (String input : Arrays.asList("", "[]", "{broken", "歌名,歌手", "\"错误,未闭合", CLOUD, "https://others.example/file")) {
            assertThrows(IOException.class, () -> PlaylistImport.readFile(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8))));
        }
        String oversized = String.join("\n", Collections.nCopies(5001, "歌手 - 歌名"));
        assertThrows(IOException.class, () -> PlaylistImport.read(oversized));
        assertThrows(IOException.class, () -> PlaylistImport.readFile(new ByteArrayInputStream(new byte[2097153])));
    }
}
