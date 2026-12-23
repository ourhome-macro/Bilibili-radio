package com.ourhome.biliradio;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class PlaylistMatcher {
    static final int BATCH_SIZE = 5;
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern DECORATION = Pattern.compile(
            "^(?:官方mv|官方音乐视频|官方音频|officialmusicvideo|officialaudio|高清mv|4k|无损音质|mv)+|"
                    + "(?:官方mv|官方音乐视频|官方音频|officialmusicvideo|officialaudio|高清mv|4k|无损音质|mv)+$");

    record Entry(int position, PlaylistImport.Song song, int attempts, Track track) {
        Entry withTrack(Track value) {
            return new Entry(position, song, attempts + 1, value);
        }
    }

    interface Source {
        List<BiliData.Video> search(String query) throws IOException;
        List<Track> parts(String bvid) throws IOException;
    }

    private static String key(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return SEPARATORS.matcher(normalized).replaceAll("");
    }

    private static boolean eligible(Entry entry) {
        return entry.track == null && !key(entry.song.title()).isEmpty() && !key(entry.song.artist()).isEmpty();
    }

    static List<Entry> batch(List<Entry> entries) {
        int minimum = Integer.MAX_VALUE;
        for (Entry entry : entries) {
            if (entry.attempts < minimum && eligible(entry)) minimum = entry.attempts;
            if (minimum == 0) break;
        }
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.attempts == minimum && eligible(entry)) result.add(entry);
            if (result.size() == BATCH_SIZE) break;
        }
        return result;
    }

    static List<Track> playable(List<Entry> entries) {
        List<Track> result = new ArrayList<>();
        for (Entry entry : entries) if (entry.track != null) result.add(entry.track);
        return result;
    }

    private static boolean exact(PlaylistImport.Song song, String text) {
        String title = key(song.title());
        String artist = key(song.artist());
        String candidate = DECORATION.matcher(key(text)).replaceAll("");
        return !artist.isEmpty() && !title.isEmpty()
                && (candidate.equals(artist + title) || candidate.equals(title + artist));
    }

    static String uniqueCandidate(PlaylistImport.Song song, List<BiliData.Video> candidates) {
        String found = null;
        for (BiliData.Video video : candidates) {
            if (!exact(song, video.title())) continue;
            if (found != null && !found.equals(video.bvid())) return null;
            found = video.bvid();
        }
        return found;
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    static void run(List<Entry> batch, Source source, long intervalMs, BooleanSupplier cancelled, Consumer<Entry> save)
            throws IOException, InterruptedException {
        if (batch.size() > BATCH_SIZE) throw new IllegalArgumentException("一次最多匹配 " + BATCH_SIZE + " 首");
        boolean first = true;
        for (Entry entry : batch) {
            if (!eligible(entry)) continue;
            if (!first) Thread.sleep(intervalMs);
            checkCancelled(cancelled);
            first = false;
            String bvid = uniqueCandidate(entry.song, source.search(entry.song.query()));
            checkCancelled(cancelled);
            Track match = null;
            if (bvid != null) {
                Thread.sleep(intervalMs);
                checkCancelled(cancelled);
                List<Track> parts = source.parts(bvid);
                if (parts.size() == 1) {
                    Track track = parts.get(0);
                    if (track.part() == 0 && bvid.equals(track.bvid()) && track.duration() >= 45
                            && track.duration() <= 900 && exact(entry.song, track.title())) match = track;
                }
            }
            checkCancelled(cancelled);
            save.accept(entry.withTrack(match));
        }
    }
}
