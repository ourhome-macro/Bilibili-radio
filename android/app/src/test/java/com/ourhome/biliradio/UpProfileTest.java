package com.ourhome.biliradio;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UpProfileTest {
    private static final long MID = 3546616057301417L;
    private static final String BV = "BV16A4y1D7fW";

    @Test public void acceptsSpaceAndUidWithoutHijackingVideoKeywordsOrLookalikeHosts() {
        assertEquals(MID, UpProfile.reference("空间：https://space.bilibili.com/" + MID + "/video?from=search", false));
        assertEquals(5, UpProfile.reference("UID： 5", false));
        assertEquals(123, UpProfile.reference("123", true));
        assertEquals(0, UpProfile.reference("123", false));
        assertEquals(0, UpProfile.reference("https://fake.space.bilibili.com/123", false));
        assertEquals(0, UpProfile.reference("https://space.bilibili.com.example.com/123", false));
        assertEquals(0, UpProfile.reference("https://space.bilibili.com/123artist", true));
        assertEquals(0, UpProfile.reference("UID:9999999999999999999", true));
        assertEquals(0, UpProfile.reference(BV, true));
    }

    @Test public void oldTracksStillLoadAndNewPartsKeepTheOriginalAuthor() throws Exception {
        String legacy = "[[\"" + BV + "\",455,\"歌\",\"名字\",\"\",230,0]]";
        Track old = new Track(BV, 455, "歌", "名字", "", 230, 0);
        assertEquals(List.of(old), Track.decode(legacy));
        assertEquals(0, old.ownerMid());
        JSONObject detail = new JSONObject("""
                {"bvid":"BV16A4y1D7fW","title":"歌","cid":455,"owner":{"mid":3546616057301417,"name":"名字"},
                 "pages":[{"page":1,"cid":455},{"page":2,"cid":456}]}
                """);
        List<Track> parts = Track.parts(detail);
        assertEquals(MID, parts.get(1).ownerMid());
        assertEquals(old.id(), parts.get(0).id());
        assertEquals(parts, Track.decode(Track.encode(parts)));
        detail.remove("pages");
        assertEquals(MID, Track.parts(detail).get(0).ownerMid());
        assertEquals(0, new BiliData.Video(BV, "歌", "名字", "", "03:50").ownerMid());
    }

    @Test public void authorFromSearchAndFavoritesComesFromTheRightRecord() throws Exception {
        JSONObject data = new JSONObject("""
                {"result":[{"bvid":"BV16A4y1D7fW","author":"名字","mid":3546616057301417}],
                 "medias":[{"bv_id":"BV16A4y1D7fW","mid":3,"upper":{"name":"名字","mid":"3546616057301417"}}]}
                """);
        assertEquals(MID, BiliData.videos(data, 1, false).videos().get(0).ownerMid());
        assertEquals(MID, BiliData.videos(data, 1, true).videos().get(0).ownerMid());
    }

    @Test public void creatorSearchBookmarksAndProfilesUseMidNotDisplayName() throws Exception {
        JSONObject data = new JSONObject("""
                {"numPages":2,"result":[{"mid":12,"uname":"<em>歌手</em>","upic":"//i0.hdslb.com/a.jpg","fans":12345},
                {"mid":12,"uname":"重复"},{"mid":13,"uname":"歌手","upic":"https://other.invalid/a.jpg"},{"mid":0},null]}
                """);
        UpProfile.Results results = UpProfile.results(data, 1);
        assertTrue(results.more());
        assertFalse(UpProfile.results(data, 2).more());
        assertEquals(2, results.users().size());
        assertEquals("歌手", results.users().get(0).name());
        assertEquals("https://i0.hdslb.com/a.jpg", results.users().get(0).face());
        assertEquals("", results.users().get(1).face());
        assertEquals(results.users(), UpProfile.decode(UpProfile.encode(results.users())));
        assertTrue(UpProfile.decode("not json").isEmpty());
        assertEquals(1, UpProfile.decode("[[12,\"名字\"],[12],[0],null]").size());
        JSONObject card = new JSONObject("""
                {"card":{"mid":"12","name":"新名字","face":"//i0.hdslb.com/a.jpg","sign":"签名"},"follower":12000,"archive_count":13}
                """);
        assertNull(UpProfile.card(card, 13));
        assertEquals("1.2万 粉丝  ·  13 投稿", UpProfile.card(card, 12).totals());
    }

    @Test public void feedChecksAuthorTypeAndCursorAndSkipsMalformedArchives() throws Exception {
        JSONObject data = new JSONObject("""
                {"has_more":true,"offset":"next/2","items":[null,{},
                 {"type":"DYNAMIC_TYPE_AV","modules":{"module_author":{"mid":12,"name":"频道"},
                  "module_dynamic":{"major":{"archive":{"bvid":"BV16A4y1D7fW","title":"第一首","duration_text":"03:50"}}}}},
                 {"type":"DYNAMIC_TYPE_FORWARD","modules":{"module_author":{"mid":12},
                  "module_dynamic":{"major":{"archive":{"bvid":"BV1Q541167Qg"}}}}},
                 {"type":"DYNAMIC_TYPE_AV","modules":{"module_author":{"mid":3,"name":"频道"},
                  "module_dynamic":{"major":{"archive":{"bvid":"BV1Q541167Qg"}}}}},
                 {"type":"DYNAMIC_TYPE_AV","modules":{"module_author":{"mid":12},"module_dynamic":{"major":{}}}}]}
                """);
        UpProfile.Posts first = UpProfile.feed(data, 12, "");
        assertTrue(first.more());
        assertEquals(1, first.videos().size());
        assertEquals(12, first.videos().get(0).ownerMid());
        assertEquals("03:50", first.videos().get(0).duration());
        assertFalse(UpProfile.feed(data, 12, first.next()).more());
        data.remove("offset");
        assertFalse(UpProfile.feed(data, 12, "").more());
    }

    @Test public void searchFallbackFiltersSameNameAndMissingMidsAndDeduplicatesAcrossPages() {
        UpPage page = new UpPage(new UpProfile(12, "频道"), null, 9, 2);
        BiliData.Video song = new BiliData.Video(BV, "第一首", "频道", "", "", 12);
        BiliData.Video other = new BiliData.Video("BV1Q541167Qg", "第二首", "频道", "", "", 13);
        BiliData.Video missing = new BiliData.Video("BV1Q541167Qg", "第二首", "频道", "", "");
        page.switchSource();
        assertEquals("频道", page.searchName);
        page.append(new UpProfile.Posts(List.of(other, missing), "", true));
        assertTrue(page.more);
        assertTrue(page.visible().isEmpty());
        page.append(new UpProfile.Posts(List.of(song, song), "", true));
        page.append(new UpProfile.Posts(List.of(song), "", false));
        assertEquals(List.of(song), page.visible());
        page.filter = "bv16a4";
        assertEquals(List.of(song), page.visible());
        page.filter = "第二首";
        assertTrue(page.visible().isEmpty());
        page.switchSource();
        assertEquals(0, page.page);
        assertTrue(page.filter.isEmpty());
        assertTrue(page.searchName.isEmpty());
        page.append(new UpProfile.Posts(List.of(song), "", false));
        assertEquals(List.of(song), page.visible());
    }
}
