package com.ourhome.biliradio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

final class Library {
    static final String QUEUE = "queue";
    static final String LIKES = "likes";
    static final String RECENT = "recent";
    private final SharedPreferences prefs;

    Library(Context context) {
        prefs = context.getSharedPreferences("radio", Context.MODE_PRIVATE);
    }

    ArrayList<Track> tracks(String list) {
        return Track.decode(prefs.getString(list, "[]"));
    }

    void saveTracks(String list, List<Track> items) {
        prefs.edit().putString(list, Track.encode(items)).apply();
    }

    ArrayList<UpProfile> creators() {
        return UpProfile.decode(prefs.getString("creators", "[]"));
    }

    boolean savedCreator(long mid) {
        for (UpProfile profile : creators()) if (profile.mid() == mid) return true;
        return false;
    }

    void saveCreator(UpProfile profile, boolean save) {
        ArrayList<UpProfile> profiles = creators();
        profiles.removeIf(saved -> saved.mid() == profile.mid());
        if (save) profiles.add(0, profile);
        prefs.edit().putString("creators", UpProfile.encode(profiles)).apply();
    }

    boolean liked(Track track) {
        for (Track saved : tracks(LIKES)) if (saved.id().equals(track.id())) return true;
        return false;
    }

    void toggleLike(Track track) {
        ArrayList<Track> likes = tracks(LIKES);
        if (!likes.removeIf(saved -> saved.id().equals(track.id()))) likes.add(0, track);
        saveTracks(LIKES, likes);
    }

    void played(Track track) {
        ArrayList<Track> recent = tracks(RECENT);
        recent.removeIf(saved -> saved.id().equals(track.id()));
        recent.add(0, track);
        saveTracks(RECENT, recent.subList(0, Math.min(100, recent.size())));
    }

    long progress(Track track) {
        return track.resumePosition(prefs.getLong("ms:" + track.id(), 0));
    }

    void saveProgress(String id, long position) {
        SharedPreferences.Editor edit = prefs.edit();
        if (position <= 0) edit.remove("ms:" + id);
        else edit.putLong("ms:" + id, position);
        edit.apply();
    }

    int currentIndex() {
        return prefs.getInt("current", 0);
    }

    void setIndex(int index) {
        prefs.edit().putInt("current", index).apply();
    }

    BiliData.Quality quality() {
        return BiliData.Quality.valueOf(prefs.getString("quality", BiliData.Quality.AUTO.name()));
    }

    void quality(BiliData.Quality quality) {
        prefs.edit().putString("quality", quality.name()).apply();
    }

    float speed() {
        return prefs.getFloat("speed", 1f);
    }

    void speed(float speed) {
        prefs.edit().putFloat("speed", speed).apply();
    }

    int mode() {
        return prefs.getInt("mode", 0);
    }

    void mode(int mode) {
        prefs.edit().putInt("mode", mode).apply();
    }
}
