package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record UpProfile(long mid, String name, String face, String sign, long fans, int archives) {
    private static final Pattern SPACE = Pattern.compile("(?i)(?<![a-z0-9./@])(?:https?://)?space\\.bilibili\\.com/(\\d{1,19})(?=[/?#\\s]|$)");
    private static final Pattern UID = Pattern.compile("(?i)(?:uid|mid)\\s*[:：]?\\s*(\\d{1,19})");

    record Results(List<UpProfile> users, boolean more) {}
    record Posts(List<BiliData.Video> videos, String next, boolean more) {}

    UpProfile(long mid, String name) {
        this(mid, name, "", "", -1, -1);
    }

    static long reference(String input, boolean allowNumber) {
        String text = input.trim();
        Matcher space = SPACE.matcher(text);
        Matcher uid = UID.matcher(text);
        String number;
        if (space.find()) number = space.group(1);
        else if (uid.matches()) number = uid.group(1);
        else if (allowNumber && text.matches("[0-9]{1,19}")) number = text;
        else return 0;
        try {
            return Long.parseLong(number);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    String label() {
        return name.isEmpty() ? "UID " + mid : name;
    }

    String stats() {
        String totals = totals();
        return "UID " + mid + (totals.isEmpty() ? "" : "  ·  " + totals);
    }

    String totals() {
        String info = fans >= 0 ? count(fans) + " 粉丝" : "";
        if (archives >= 0) info += (info.isEmpty() ? "" : "  ·  ") + count(archives) + " 投稿";
        return info;
    }

    private static String count(long value) {
        if (value < 10000) return Long.toString(value);
        return String.format(Locale.ROOT, "%.1f万", value / 10000.0);
    }

    static UpProfile card(JSONObject data, long mid) {
        JSONObject card = data.optJSONObject("card");
        if (mid <= 0 || card == null || card.optLong("mid") != mid || card.optString("name").trim().isEmpty()) return null;
        return new UpProfile(mid, card.optString("name"), BiliData.cover(card.optString("face")), card.optString("sign"),
                data.optLong("follower", card.optLong("fans", -1)), data.optInt("archive_count", -1));
    }

    static Results results(JSONObject data, int page) {
        List<UpProfile> users = new ArrayList<>();
        JSONArray items = data.optJSONArray("result");
        Set<Long> seen = new HashSet<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                long mid = item.optLong("mid");
                String name = BiliData.plain(item.optString("uname")).trim();
                if (mid <= 0 || name.isEmpty() || !seen.add(mid)) continue;
                users.add(new UpProfile(mid, name, BiliData.cover(item.optString("upic")), item.optString("usign"),
                        item.optLong("fans", -1), item.optInt("videos", -1)));
            }
        }
        return new Results(users, page < data.optInt("numPages", page));
    }

    static Posts feed(JSONObject data, long mid, String offset) {
        List<BiliData.Video> videos = new ArrayList<>();
        JSONArray items = data.optJSONArray("items");
        if (items != null && mid > 0) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null || !"DYNAMIC_TYPE_AV".equals(item.optString("type"))) continue;
                JSONObject modules = item.optJSONObject("modules");
                if (modules == null) continue;
                JSONObject author = modules.optJSONObject("module_author");
                if (author == null || author.optLong("mid") != mid) continue;
                JSONObject dynamic = modules.optJSONObject("module_dynamic");
                JSONObject major = dynamic == null ? null : dynamic.optJSONObject("major");
                JSONObject video = major == null ? null : major.optJSONObject("archive");
                if (video == null || !Track.BV.matcher(video.optString("bvid")).matches()) continue;
                videos.add(new BiliData.Video(video.optString("bvid"), video.optString("title"), author.optString("name"),
                        BiliData.cover(video.optString("cover")), video.optString("duration_text"), mid));
            }
        }
        String next = data.optString("offset");
        boolean more = data.optBoolean("has_more") && !next.isEmpty() && !next.equals(offset);
        return new Posts(videos, next, more);
    }

    static String encode(List<UpProfile> profiles) {
        JSONArray result = new JSONArray();
        for (UpProfile profile : profiles) {
            result.put(new JSONArray().put(profile.mid).put(profile.name).put(profile.face).put(profile.sign)
                    .put(profile.fans).put(profile.archives));
        }
        return result.toString();
    }

    static ArrayList<UpProfile> decode(String encoded) {
        ArrayList<UpProfile> profiles = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        try {
            JSONArray items = new JSONArray(encoded);
            for (int index = 0; index < items.length(); index++) {
                JSONArray item = items.optJSONArray(index);
                if (item == null || item.optLong(0) <= 0 || !seen.add(item.optLong(0))) continue;
                profiles.add(new UpProfile(item.optLong(0), item.optString(1), BiliData.cover(item.optString(2)),
                        item.optString(3), item.optLong(4, -1), item.optInt(5, -1)));
            }
        } catch (JSONException invalid) {
            return new ArrayList<>();
        }
        return profiles;
    }
}
