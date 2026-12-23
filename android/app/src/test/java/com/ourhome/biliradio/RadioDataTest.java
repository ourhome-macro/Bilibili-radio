package com.ourhome.biliradio;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RadioDataTest {
    private static final String BV = "BV16A4y1D7fW";
    private static final String VIDEO = """
            {"bvid":"BV16A4y1D7fW","title":"歌手 2019","owner":{"name":"音乐频道"},
             "pic":"//i0.hdslb.com/bfs/archive/demo.jpg","pages":[
              {"page":1,"cid":584878477,"duration":281,"part":"思念一个荒废的名字"},
              {"page":2,"cid":584883188,"duration":298,"part":"鱼"},
              {"page":3,"cid":584883787,"duration":282,"part":"旅途"}]}
            """;
    private static final String DASH = """
            {"audio":[
             {"id":30216,"bandwidth":64000,"base_url":"http://a.bilivideo.com/low"},
             {"id":30280,"bandwidth":192000,"baseUrl":"https://b.bilivideo.cn/high",
              "backupUrl":["//c.bilivideo.com/high", "http://c.bilivideo.com/high", "https://invalid.example/high"]},
             {"id":30232,"bandwidth":132000,"baseUrl":"https://untrusted.invalid/mid"}]}
            """;

    @Test public void shareTextPreservesCaseAndPart() {
        assertEquals(new BiliData.VideoRef(BV, 2), BiliData.videoRef(
                "分享 https://www.bilibili.com/video/bv16A4y1D7fW/?t=2&p=2&foo=bar"));
        assertEquals(new BiliData.VideoRef(BV, 1), BiliData.videoRef(BV));
        assertNull(BiliData.videoRef(BV + "abc"));
        assertNull(BiliData.videoRef("轻音乐"));
        assertNull(BiliData.videoRef("BV16A4"));
    }

    @Test public void shortLinkOnlyBuildsCanonicalHttpsUrl() {
        assertEquals("https://b23.tv/abC32", BiliData.shortLink("分享：http://b23.tv/abC32?from=test"));
        assertNull(BiliData.shortLink("https://notb23.tv/abC32"));
        assertNull(BiliData.shortLink("https://b23.tv.example.org/abC32"));
    }

    @Test public void multipartUsesCidRatherThanPositionAsIdentity() throws Exception {
        List<Track> tracks = Track.parts(new JSONObject(VIDEO));
        assertEquals(3, tracks.size());
        assertEquals(BV + ":584883188", tracks.get(1).id());
        assertNotEquals(tracks.get(0).id(), tracks.get(1).id());
        assertEquals("P2 · 鱼", tracks.get(1).label());
        assertEquals("音乐频道", tracks.get(1).owner());
        assertEquals("https://i0.hdslb.com/bfs/archive/demo.jpg", tracks.get(2).cover());
    }

    @Test public void singlePartUsesVideoTitleAndLargeCid() throws Exception {
        JSONObject video = new JSONObject(VIDEO);
        video.getJSONArray("pages").remove(2);
        video.getJSONArray("pages").remove(1);
        video.getJSONArray("pages").getJSONObject(0).put("cid", 8123456789L);
        Track track = Track.parts(video).get(0);
        assertEquals("歌手 2019", track.label());
        assertEquals(8123456789L, track.cid());
        video.remove("pages");
        assertTrue(Track.parts(video).isEmpty());
        assertEquals(99, Track.parts(video.put("cid", 99)).get(0).cid());
    }

    @Test public void persistedQueueRetainsOrderAndRepeatedTracksWithoutStreamUrls() throws Exception {
        List<Track> tracks = Track.parts(new JSONObject(VIDEO));
        tracks.add(tracks.get(0));
        String json = Track.encode(tracks);
        assertEquals(tracks, Track.decode(json));
        assertFalse(json.contains("bilivideo.com"));
        assertTrue(Track.decode("not json").isEmpty());
        assertTrue(Track.decode("[[\"BV16A4y1D7fW\",0], [\"bad\",12]]").isEmpty());
    }

    @Test public void resumeKeepsMillisecondsButNeverResumesBeyondEnd() throws Exception {
        Track track = Track.parts(new JSONObject(VIDEO)).get(1);
        assertEquals(121234, track.resumePosition(121234));
        assertEquals(0, track.resumePosition(298000));
        assertEquals(0, track.resumePosition(-1));
        assertEquals("01:02:03", Track.time(3723));
        assertEquals("00:00", Track.time(-4));
    }

    @Test public void searchPreservesTextAndPaginationWhileDroppingNonVideos() throws Exception {
        JSONObject data = new JSONObject("""
                {"numPages":2,"result":[{}, {"bvid":"BV16A4y1D7fW","title":"<em class='keyword'>鱼</em> &amp; 海",
                "author":"UP主","duration":"04:58","pic":"//i1.hdslb.com/example.jpg"}]}
                """);
        BiliData.Page page = BiliData.videos(data, 1, false);
        assertTrue(page.more());
        assertEquals(1, page.videos().size());
        assertEquals("鱼 & 海", page.videos().get(0).title());
        assertFalse(BiliData.videos(data, 2, false).more());
    }

    @Test public void favoritesAcceptLegacyBvAndSkipUnavailableMedia() throws Exception {
        BiliData.Page page = BiliData.videos(new JSONObject("""
                {"has_more":true,"medias":[null, {"bv_id":"BV16A4y1D7fW","duration":298,"upper":{"name":"UP主"}}]}
                """), 1, true);
        assertTrue(page.more());
        assertEquals(1, page.videos().size());
        assertEquals("04:58", page.videos().get(0).duration());
        assertEquals("UP主", page.videos().get(0).owner());
    }

    @Test public void autoSelectsHighestUsableBitrateAndDeduplicatesBackups() throws Exception {
        BiliData.Audio audio = BiliData.audio(new JSONObject(DASH), BiliData.Quality.AUTO);
        assertEquals("192K", audio.label());
        assertEquals(List.of("https://b.bilivideo.cn/high", "https://c.bilivideo.com/high"), audio.urls());
    }

    @Test public void fallbackMirrorsDesktopPreferenceOrder() throws Exception {
        JSONObject dash = new JSONObject(DASH);
        assertEquals("64K", BiliData.audio(dash, BiliData.Quality.MEDIUM).label());
        assertEquals("192K", BiliData.audio(dash, BiliData.Quality.HIRES).label());
        assertEquals("192K", BiliData.audio(dash, BiliData.Quality.DOLBY).label());
        assertNull(BiliData.audio(null, BiliData.Quality.AUTO));
        assertNull(BiliData.audio(new JSONObject("{\"audio\":[{}]}"), BiliData.Quality.LOW));
    }

    @Test public void readsSeparateDolbyAndFlacRepresentations() throws Exception {
        JSONObject dash = new JSONObject(DASH);
        dash.put("dolby", new JSONObject("""
                {"audio":[{"id":30250,"baseUrl":"https://a.bilivideo.com/dolby","bandwidth":448000}]}
                """));
        dash.put("flac", new JSONObject("""
                {"audio":{"id":30251,"backup_url":["//a.bilivideo.cn/flac"],"bandwidth":1024000}}
                """));
        assertEquals("Dolby", BiliData.audio(dash, BiliData.Quality.DOLBY).label());
        assertEquals("Hi-Res", BiliData.audio(dash, BiliData.Quality.AUTO).label());
    }

    @Test public void loginNavigationRejectsLookalikesCredentialsAndOtherSchemes() {
        assertTrue(BiliData.loginPage("https://passport.bilibili.com/h5-app/passport/login"));
        assertTrue(BiliData.loginPage("https://m.bilibili.com/"));
        for (String url : List.of("http://passport.bilibili.com/", "https://passport.bilibili.com.bad.example/",
                "https://evil@passport.bilibili.com/", "https://www.bilibili.com:8443/", "file:///data/data/",
                "javascript:alert(1)", "intent://passport.bilibili.com/", "https://passport.bilibili.com\\@evil.example/")) {
            assertFalse(url, BiliData.loginPage(url));
        }
        assertEquals("", BiliData.audioUrl("https://bilivideo.com.bad.example/file"));
        assertEquals("", BiliData.cover("https://a.hdslb.com@invalid.example/cover"));
    }
}
