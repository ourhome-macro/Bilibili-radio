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
            return List.of(video(OTHER, "晴天 翻唱"), video(BV, "【官方MV】周杰伦《晴天》"));
        }

        @Override public List<Track> parts(String bvid) {
            calls.add(bvid);
            return tracks;
        }
    }

    @Test public void requiresBothNamesAndRejectsUnrequestedVersions() {
        for (String title : List.of("晴天", "周杰伦", "周杰伦 - 晴天翻唱", "周杰伦 - 晴天 Live", "周杰伦 - 晴天（伴奏）",
                "周杰伦 - 晴天 remix", "周杰伦歌曲合集 晴天", "另一个歌手《晴天》", "周杰伦 - 晴天的故事", "周杰伦 晴天 加速版")) {
            assertNull(title, PlaylistMatcher.uniqueCandidate(SONG, List.of(video(BV, title))));
        }
        assertEquals(BV, PlaylistMatcher.uniqueCandidate(SONG, List.of(video(BV, "《晴天》周杰伦 官方MV"))));
        assertEquals(BV, PlaylistMatcher.uniqueCandidate(new PlaylistImport.Song("Hello", "Adele"),
                List.of(video(BV, "ＡＤＥＬＥ – Hello (Official Music Video)"))));
        assertNull(PlaylistMatcher.uniqueCandidate(new PlaylistImport.Song("晴天", ""), List.of(video(BV, "晴天"))));
    }

    @Test public void twoDistinctExactCandidatesAreAmbiguousButDuplicatesAreNot() {
        BiliData.Video exact = video(BV, "晴天 - 周杰伦");
        assertNull(PlaylistMatcher.uniqueCandidate(SONG, List.of(exact, video(OTHER, "周杰伦 晴天"))));
        assertEquals(BV, PlaylistMatcher.uniqueCandidate(SONG, List.of(exact, exact)));
    }

    @Test public void skipsFirstUnrelatedResultAndPreservesOriginalForManualReplacement() throws Exception {
        Source source = new Source();
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        PlaylistMatcher.run(List.of(entry(4)), source, 0, () -> false, saved::add);
        assertEquals(List.of(SONG.query(), BV), source.calls);
        assertEquals(TRACK, saved.get(0).track());
        assertEquals(4, saved.get(0).position());
        assertEquals(SONG, saved.get(0).withTrack(null).song());
        assertEquals(1, saved.get(0).attempts());
    }

    @Test public void refusesMultiPartAndInconsistentDetails() throws Exception {
        Source source = new Source();
        Track part = new Track(BV, 111, TRACK.title(), "", "", 200, 1);
        Track other = new Track(BV, 112, "周杰伦 - 晴天（现场）", "", "", 200, 0);
        Track clip = new Track(BV, 113, TRACK.title(), "", "", 20, 0);
        Track compilation = new Track(BV, 114, TRACK.title(), "", "", 3600, 0);
        for (List<Track> tracks : List.of(List.of(part), List.of(TRACK, part), List.of(other), List.of(clip), List.of(compilation))) {
            source.tracks = tracks;
            List<PlaylistMatcher.Entry> saved = new ArrayList<>();
            PlaylistMatcher.run(List.of(entry(0)), source, 0, () -> false, saved::add);
            assertNull(saved.get(0).track());
            assertEquals(SONG, saved.get(0).song());
        }
    }

    @Test public void batchesAreBoundedAndResumeAheadOfEarlierMisses() {
        List<PlaylistMatcher.Entry> rows = new ArrayList<>();
        rows.add(entry(0).withTrack(TRACK));
        rows.add(entry(1).withTrack(null));
        rows.add(new PlaylistMatcher.Entry(2, new PlaylistImport.Song("无歌手", ""), 0, null));
        for (int index = 3; index < 10003; index++) rows.add(entry(index));
        List<PlaylistMatcher.Entry> batch = PlaylistMatcher.batch(rows);
        assertEquals(5, batch.size());
        assertEquals(entry(3), batch.get(0));
        assertEquals(entry(7), batch.get(4));
        for (PlaylistMatcher.Entry item : batch) rows.set(item.position(), item.withTrack(null));
        assertEquals(entry(8), PlaylistMatcher.batch(rows).get(0));
        assertEquals(rows.get(1), PlaylistMatcher.batch(rows.subList(0, 8)).get(0));
        assertThrows(IllegalArgumentException.class, () -> PlaylistMatcher.run(rows, new Source(), 0, () -> false, ignored -> {}));
    }

    @Test public void stopsImmediatelyOnRateLimitAndOnlyKeepsCompletedRows() {
        Source source = new Source() {
            @Override public List<BiliData.Video> search(String query) throws IOException {
                if (calls.size() == 2) throw new IOException("HTTP 429");
                return super.search(query);
            }
        };
        List<PlaylistMatcher.Entry> saved = new ArrayList<>();
        List<PlaylistMatcher.Entry> rows = List.of(entry(0), entry(1), entry(2));
        assertThrows(IOException.class, () -> PlaylistMatcher.run(rows, source, 0, () -> false, saved::add));
        assertEquals(List.of(entry(0).withTrack(TRACK)), saved);
        assertEquals(List.of(SONG.query(), BV), source.calls);
        assertEquals(List.of(entry(1), entry(2)), PlaylistMatcher.batch(List.of(saved.get(0), entry(1), entry(2))));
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
            @Override public List<Track> parts(String bvid) {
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
}
