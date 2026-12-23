package com.ourhome.biliradio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class PlaylistMatcher {
    record Entry(int position, PlaylistImport.Song song, int attempts, Track track) {
        Entry withTrack(Track value) {
            return new Entry(position, song, attempts + 1, value);
        }
    }

    interface Source {
        List<BiliData.Video> search(String query) throws IOException;
        List<Track> parts(String bvid) throws IOException;
    }

    static List<Entry> pending(List<Entry> entries) {
        List<Entry> result = new ArrayList<>();
        List<Entry> retry = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.track != null || entry.song.title().trim().isEmpty()) continue;
            (entry.attempts == 0 ? result : retry).add(entry);
        }
        result.addAll(retry);
        return result;
    }

    static List<Track> playable(List<Entry> entries) {
        List<Track> result = new ArrayList<>();
        for (Entry entry : entries) if (entry.track != null) result.add(entry.track);
        return result;
    }

    static List<PlaylistImport.Song> additions(List<Entry> existing, List<PlaylistImport.Song> full) {
        if (full.size() <= existing.size()) return java.util.Collections.emptyList();
        for (int index = 0; index < existing.size(); index++) {
            if (!existing.get(index).song().equals(full.get(index))) return java.util.Collections.emptyList();
        }
        return full.subList(existing.size(), full.size());
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private static Track firstResult(PlaylistImport.Song song, Source source, long intervalMs, BooleanSupplier cancelled)
            throws IOException, InterruptedException {
        for (BiliData.Video video : source.search(song.query())) {
            checkCancelled(cancelled);
            if (!Track.BV.matcher(video.bvid()).matches()) continue;
            Thread.sleep(intervalMs);
            checkCancelled(cancelled);
            try {
                for (Track part : source.parts(video.bvid())) {
                    if (video.bvid().equals(part.bvid()) && part.cid() > 0) return part;
                }
            } catch (BiliApi.Failure failure) {
                if (failure.code != -404 && failure.code != 404 && failure.code != 62002 && failure.code != 62004) throw failure;
            }
        }
        return null;
    }

    static void run(List<Entry> pending, Source source, long intervalMs, BooleanSupplier cancelled, Consumer<Entry> save)
            throws IOException, InterruptedException {
        Map<PlaylistImport.Song, Track> results = new HashMap<>();
        for (Entry entry : pending) {
            checkCancelled(cancelled);
            if (entry.track != null || entry.song.title().trim().isEmpty()) continue;
            if (!results.containsKey(entry.song)) {
                if (!results.isEmpty()) Thread.sleep(intervalMs);
                checkCancelled(cancelled);
                results.put(entry.song, firstResult(entry.song, source, intervalMs, cancelled));
            }
            checkCancelled(cancelled);
            save.accept(entry.withTrack(results.get(entry.song)));
        }
    }
}
