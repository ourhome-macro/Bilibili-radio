package com.ourhome.biliradio;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PlaylistMatcherTest {
    private static final String BV = "BV16A4y1D7fW";
    private static final String OTHER = "BV16A4y1D7fX";
    private static final PlaylistImport.Song SONG = new PlaylistImport.Song("晴天", "周杰伦");
    private static final Track TRACK = new Track(BV, 123L, "周杰伦 - 晴天", "频道", "", 230, 0);

    private static BiliData.Video video(String id, String title) {
        return new BiliData.Video(id, title, "频道", "", "03:50");
    }

    private static PlaylistMatcher.Entry entry(int index) {
        return new PlaylistMatcher.Entry(index, SONG, 0, null);
    }

    private static class Source implements PlaylistMatcher.Source {
        final List<String> calls = new ArrayList<>();
        List<Track> tracks = List.of(TRACK);

        @Override public List<BiliData.Video> search(String query) throws IOException {
            calls.add(query);
            return List.of(video(BV, "晴天 翻唱"), video(OTHER, "【官方MV】周杰伦《晴天》"));
        }

        @Override public List<Track> parts(String bvid) throws IOException {
            calls.add(bvid);
            return tracks;
        }
    }

    @Test public void takesFirstSearchHitEvenWhenOtherTitlesAreExact() throws Exception {
        Source source = new Source();
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        PlaylistMatcher.run(List.of(entry(4)), source, 0, () -> false, saved::add);
        assertEquals(List.of(SONG.query(), BV), source.calls);
        assertEquals(TRACK, saved.get(0).track());
        assertEquals(4, saved.get(0).position());
        assertEquals(SONG, saved.get(0).withTrack(null).song());
        assertEquals(1, saved.get(0).attempts());
    }

    @Test public void matchesTitleOnlyAndTakesFirstPart() throws Exception {
        Source source = new Source();
        Track first = new Track(BV, 111, "第一集", "", "", 20, 1);
        source.tracks = List.of(first, new Track(BV, 112, "第二集", "", "", 250, 2));
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        PlaylistMatcher.Entry row = new PlaylistMatcher.Entry(0, new PlaylistImport.Song("晴天", ""), 0, null);
        PlaylistMatcher.run(List.of(row), source, 0, () -> false, saved::add);
        assertEquals(List.of("晴天", BV), source.calls);
        assertEquals(first, saved.get(0).track());
    }

    @Test public void deletedOrInvalidResultsFallThroughAndNoResultDoesNotStopTheList() throws Exception {
        Source source = new Source() {
            @Override public List<BiliData.Video> search(String query) {
                if (query.equals("空白")) return List.of();
                return List.of(video("bad", "无效"), video(OTHER, "下架"), video(BV, "可用"));
            }
            @Override public List<Track> parts(String bvid) throws IOException {
                if (OTHER.equals(bvid)) throw new BiliApi.Failure(-404, "已删除");
                return super.parts(bvid);
            }
        };
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        PlaylistMatcher.Entry missing = new PlaylistMatcher.Entry(0, new PlaylistImport.Song("空白", ""), 0, null);
        PlaylistMatcher.run(List.of(missing, entry(1)), source, 0, () -> false, saved::add);
        assertNull(saved.get(0).track());
        assertEquals(TRACK, saved.get(1).track());
        assertEquals(List.of(BV), source.calls);
    }

    @Test public void processesEntireImportedListWithoutReplacingManualSelectionsOrDroppingDuplicates() throws Exception {
        List<PlaylistMatcher.Entry> rows = new ArrayList<>();
        rows.add(entry(0).withTrack(TRACK));
        rows.add(entry(1).withTrack(null));
        for (int index = 2; index < PlaylistImport.MAX_SONGS; index++) {
            rows.add(new PlaylistMatcher.Entry(index, new PlaylistImport.Song("曲目" + (index % 105), ""), 0, null));
        }
        List<PlaylistMatcher.Entry> pending = PlaylistMatcher.pending(rows);
        Source source = new Source();
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        PlaylistMatcher.run(pending, source, 0, () -> false, saved::add);
        assertEquals(4999, saved.size());
        assertEquals(2, saved.get(0).position());
        assertEquals(4999, saved.get(4997).position());
        assertEquals(1, saved.get(4998).position());
        assertEquals(106 * 2, source.calls.size());
        assertEquals(4999, PlaylistMatcher.playable(saved).size());
    }

    @Test public void stopsImmediatelyOnRateLimitAndOnlyKeepsCompletedRows() {
        Source source = new Source() {
            @Override public List<Track> parts(String bvid) throws IOException {
                if (calls.size() > 2) throw new BiliApi.Failure(429, "限流");
                return super.parts(bvid);
            }
        };
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        PlaylistMatcher.Entry next = new PlaylistMatcher.Entry(1, new PlaylistImport.Song("夜曲", ""), 0, null);
        List<PlaylistMatcher.Entry> rows = List.of(entry(0), next, entry(2));
        assertThrows(IOException.class, () -> PlaylistMatcher.run(rows, source, 0, () -> false, saved::add));
        assertEquals(List.of(entry(0).withTrack(TRACK)), saved);
        assertEquals(List.of(SONG.query(), BV, "夜曲"), source.calls);
        assertEquals(List.of(next, entry(2)), PlaylistMatcher.pending(List.of(saved.get(0), next, entry(2))));
    }

    @Test public void cancellationBetweenRequestsDoesNotFetchPartsOrSave() throws Exception {
        CountDownLatch searched = new CountDownLatch(1);
        AtomicBoolean cancelled = new AtomicBoolean();
        Source source = new Source() {
            @Override public List<BiliData.Video> search(String query) throws IOException {
                List<BiliData.Video> result = super.search(query);
                searched.countDown();
                return result;
            }
        };
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        Thread worker = new Thread(() -> {
            try {
                PlaylistMatcher.run(List.of(entry(0)), source, 30000, () -> false, saved::add);
            } catch (InterruptedException expected) {
                cancelled.set(true);
            } catch (IOException unexpected) {
                throw new AssertionError(unexpected);
            }
        });
        worker.start();
        try {
            assertTrue(searched.await(2, TimeUnit.SECONDS));
        } finally {
            worker.interrupt();
            worker.join(2000);
        }
        assertFalse(worker.isAlive());
        assertTrue(cancelled.get());
        assertTrue(saved.isEmpty());
        assertEquals(List.of(SONG.query()), source.calls);
    }

    @Test public void discardedPageCannotPersistLateNetworkResponse() {
        AtomicBoolean discarded = new AtomicBoolean();
        Source source = new Source() {
            @Override public List<Track> parts(String bvid) throws IOException {
                discarded.set(true);
                return super.parts(bvid);
            }
        };
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        assertThrows(InterruptedException.class, () -> PlaylistMatcher.run(List.of(entry(0), entry(1)),
                source, 0, discarded::get, saved::add));
        assertTrue(saved.isEmpty());
        assertEquals(List.of(SONG.query(), BV), source.calls);
    }

    @Test public void playbackSkipsUnmatchedWithoutDroppingDuplicatesOrReordering() {
        Track second = new Track(OTHER, 555, "另外一首", "", "", 120, 2);
        List<PlaylistMatcher.Entry> rows = List.of(entry(0).withTrack(TRACK), entry(1), entry(2).withTrack(second),
                entry(3).withTrack(TRACK));
        assertEquals(List.of(TRACK, second, TRACK), PlaylistMatcher.playable(rows));
    }

    @Test public void upgradesThirtySongPreviewOnlyWhenTheExistingPrefixMatches() {
        List<PlaylistMatcher.Entry> existing = new ArrayList<>();
        List<PlaylistImport.Song> full = new ArrayList<>();
        for (int index = 0; index < 105; index++) {
            PlaylistImport.Song song = new PlaylistImport.Song("歌" + index, "歌手");
            full.add(song);
            if (index < 30) existing.add(new PlaylistMatcher.Entry(index, song, 1, TRACK));
        }
        assertEquals(full.subList(30, 105), PlaylistMatcher.additions(existing, full));
        assertTrue(PlaylistMatcher.additions(existing, full.subList(0, 30)).isEmpty());
        full.set(28, SONG);
        assertTrue(PlaylistMatcher.additions(existing, full).isEmpty());
    }
}
