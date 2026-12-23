package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class BiliData {
    private static final Pattern VIDEO = Pattern.compile("(?<![A-Za-z0-9])([Bb][Vv][a-zA-Z0-9]{10})(?![A-Za-z0-9])");
    private static final Pattern PAGE = Pattern.compile("[?&]p=([0-9]{1,6})(?![0-9])");
    private static final Pattern SHORT = Pattern.compile("(?i)(?<![a-z0-9.])(?:https?://)?b23\\.tv/([a-z0-9]+)");

    record VideoRef(String bvid, int page) {}
    record Video(String bvid, String title, String owner, String cover, String duration, long ownerMid) {
        Video(String bvid, String title, String owner, String cover, String duration) {
            this(bvid, title, owner, cover, duration, 0);
        }
    }
    record Folder(long id, String title, int count, String cover) {}
    record Page(List<Video> videos, boolean more) {}
    record User(long mid, String name) {}
    record Audio(int id, int bitrate, List<String> urls) {
        String label() {
            return switch (id) {
                case 30216 -> "64K";
                case 30232 -> "132K";
                case 30280 -> "192K";
                case 30250 -> "Dolby";
                case 30251 -> "Hi-Res";
                default -> bitrate / 1000 + "K";
            };
        }
    }

    enum Quality {
        AUTO("自动"), LOW("64K", 30216, 30232, 30280, 30250, 30251),
        MEDIUM("132K", 30232, 30216, 30280, 30250, 30251), HIGH("192K", 30280, 30232, 30216, 30250, 30251),
        DOLBY("Dolby", 30250, 30280, 30232, 30216, 30251), HIRES("Hi-Res", 30251, 30280, 30232, 30216, 30250);

        final String label;
        final int[] order;

        Quality(String label, int... order) {
            this.label = label;
            this.order = order;
        }
    }

    static VideoRef videoRef(String text) {
        Matcher video = VIDEO.matcher(text);
        if (!video.find()) return null;
        Matcher page = PAGE.matcher(text.substring(video.end()));
        return new VideoRef("BV" + video.group(1).substring(2), page.find() ? Math.max(1, Integer.parseInt(page.group(1))) : 1);
    }

    static String shortLink(String text) {
        Matcher match = SHORT.matcher(text);
        return match.find() ? "https://b23.tv/" + match.group(1) : null;
    }

    static String host(String url) {
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443) || url.contains("\\")) return "";
            return uri.getHost().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }

    static boolean loginPage(String url) {
        String host = host(url);
        return host.equals("passport.bilibili.com") || host.equals("m.bilibili.com") || host.equals("www.bilibili.com");
    }

    private static String https(String url) {
        if (url.startsWith("//")) return "https:" + url;
        if (url.startsWith("http://")) return "https://" + url.substring(7);
        return url;
    }

    static String cover(String url) {
        String secure = https(url);
        String host = host(secure);
        return host.endsWith(".hdslb.com") || host.endsWith(".biliimg.com") ? secure : "";
    }

    static String audioUrl(String url) {
        String secure = https(url);
        String host = host(secure);
        return host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn") || host.endsWith(".biliapi.net")
                || host.endsWith(".akamaized.net") || host.endsWith(".hdslb.com") ? secure : "";
    }

    static String plain(String value) {
        return value.replaceAll("(?i)</?em\\b[^>]*>", "").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    static Page videos(JSONObject data, int page, boolean favorites) {
        JSONArray items = data.optJSONArray(favorites ? "medias" : "result");
        List<Video> videos = new ArrayList<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                String bvid = item.optString("bvid", item.optString("bv_id"));
                if (!Track.BV.matcher(bvid).matches()) continue;
                JSONObject upper = item.optJSONObject("upper");
                String name = upper == null ? item.optString("author") : upper.optString("name");
                String title = plain(item.optString("title"));
                long ownerMid = upper == null ? item.optLong("mid") : upper.optLong("mid");
                String duration = favorites ? Track.time(item.optInt("duration")) : item.optString("duration");
                videos.add(new Video(bvid, title, name, cover(item.optString(favorites ? "cover" : "pic")), duration, ownerMid));
            }
        }
        boolean more = favorites ? data.optBoolean("has_more") : page < data.optInt("numPages", page);
        return new Page(videos, more);
    }

    static Audio audio(JSONObject dash, Quality quality) {
        if (dash == null) return null;
        List<Audio> streams = new ArrayList<>();
        collect(streams, dash.opt("audio"));
        for (String key : new String[]{"dolby", "flac"}) {
            JSONObject extra = dash.optJSONObject(key);
            if (extra != null) collect(streams, extra.opt("audio"));
        }
        streams.sort(Comparator.comparingInt(Audio::bitrate).reversed());
        for (int id : quality.order) {
            for (Audio stream : streams) if (stream.id == id) return stream;
        }
        return streams.isEmpty() ? null : streams.get(0);
    }

    private static void collect(List<Audio> streams, Object entry) {
        if (entry instanceof JSONArray array) {
            for (int index = 0; index < array.length(); index++) collect(streams, array.optJSONObject(index));
        } else if (entry instanceof JSONObject stream) {
            List<String> urls = new ArrayList<>();
            String base = audioUrl(stream.optString("baseUrl", stream.optString("base_url")));
            if (!base.isEmpty()) urls.add(base);
            JSONArray backups = stream.optJSONArray("backupUrl");
            if (backups == null) backups = stream.optJSONArray("backup_url");
            if (backups != null) {
                for (int index = 0; index < backups.length(); index++) {
                    String url = audioUrl(backups.optString(index));
                    if (!url.isEmpty() && !urls.contains(url)) urls.add(url);
                }
            }
            if (!urls.isEmpty()) streams.add(new Audio(stream.optInt("id"), stream.optInt("bandwidth"), urls));
        }
    }
}
