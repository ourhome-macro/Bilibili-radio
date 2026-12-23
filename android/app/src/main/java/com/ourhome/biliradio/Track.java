package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

record Track(String bvid, long cid, String title, String owner, String cover, int duration, int part, long ownerMid) {
    static final Pattern BV = Pattern.compile("[Bb][Vv][a-zA-Z0-9]{10}");

    Track(String bvid, long cid, String title, String owner, String cover, int duration, int part) {
        this(bvid, cid, title, owner, cover, duration, part, 0);
    }

    String id() {
        return bvid + ":" + cid;
    }

    String label() {
        return part > 0 ? "P" + part + " · " + title : title;
    }

    long resumePosition(long position) {
        if (position < 0 || (duration > 0 && position >= duration * 1000L)) return 0;
        return position;
    }

    static String time(long seconds) {
        seconds = Math.max(0, seconds);
        if (seconds >= 3600) {
            return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        }
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    static String encode(List<Track> tracks) {
        JSONArray result = new JSONArray();
        for (Track track : tracks) {
            result.put(new JSONArray().put(track.bvid).put(track.cid).put(track.title).put(track.owner)
                    .put(track.cover).put(track.duration).put(track.part).put(track.ownerMid));
        }
        return result.toString();
    }

    static ArrayList<Track> decode(String encoded) {
        ArrayList<Track> result = new ArrayList<>();
        try {
            JSONArray items = new JSONArray(encoded);
            for (int index = 0; index < items.length(); index++) {
                JSONArray item = items.optJSONArray(index);
                if (item == null || !BV.matcher(item.optString(0)).matches() || item.optLong(1) <= 0) continue;
                result.add(new Track(item.optString(0), item.optLong(1), item.optString(2), item.optString(3),
                        BiliData.cover(item.optString(4)), item.optInt(5), item.optInt(6), item.optLong(7)));
            }
        } catch (JSONException invalid) {
            return new ArrayList<>();
        }
        return result;
    }

    static List<Track> parts(JSONObject video) {
        List<Track> tracks = new ArrayList<>();
        String bvid = video.optString("bvid");
        if (!BV.matcher(bvid).matches()) return tracks;
        String title = video.optString("title", bvid);
        String picture = BiliData.cover(video.optString("pic"));
        JSONObject account = video.optJSONObject("owner");
        String owner = account == null ? "" : account.optString("name");
        long ownerMid = account == null ? 0 : account.optLong("mid");
        JSONArray pages = video.optJSONArray("pages");
        if (pages == null || pages.length() == 0) {
            if (video.optLong("cid") > 0) {
                tracks.add(new Track(bvid, video.optLong("cid"), title, owner, picture, video.optInt("duration"), 0, ownerMid));
            }
            return tracks;
        }
        for (int index = 0; index < pages.length(); index++) {
            JSONObject page = pages.optJSONObject(index);
            if (page == null || page.optLong("cid") <= 0) continue;
            int part = pages.length() > 1 ? page.optInt("page", index + 1) : 0;
            String name = page.optString("part", "").trim();
            tracks.add(new Track(bvid, page.optLong("cid"), part > 0 && !name.isEmpty() ? name : title,
                    owner, picture, page.optInt("duration"), part, ownerMid));
        }
        return tracks;
    }
}
