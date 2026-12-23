package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

final class PublicPlaylists {
    private static final String MOBILE = "Mozilla/5.0 (Linux; Android 13; Pixel 5) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final String NET = "https://music.163.com";
    private static final String DESKTOP = "https://www.kugou.com/yy/special/single/";
    private static final String MOBILE_LIST = "https://m.kugou.com/songlist/";
    private static final String PUBLIC_SONGS = "https://mobiles.kugou.com/api/v3/special/song?specialid=";
    private static final int PAGE_SIZE = 100;
    private static final String HELP = "未能读取公开歌单，请检查链接和公开状态，或改用完整的 TXT、CSV、JSON 曲目清单";
    private static final Pattern LINK = Pattern.compile("(?i)https?://[^\\s<>\"'，。！；、【】《》（）]+");
    private static final Pattern NET_ID = Pattern.compile("(?i)/(?:playlist|toplist)(?:/(\\d{1,19})|/?\\?)");
    private static final Pattern KUGOU_ID = Pattern.compile("(?i)/(?:special/single|plist/list|songlist)/([0-9]{1,19})(?:\\.html|/|$)");
    private static final Pattern MOBILE_ID = Pattern.compile("(?i)^/plist/list/([a-z0-9]{3,48})/?$");
    private static final Pattern GCID = Pattern.compile("(?i)\\b(gcid_[a-z0-9]{3,64})\\b");
    private static final Pattern COLLECTION = Pattern.compile("(?i)\\b(collection_\\d{1,3}_\\d{1,19}_\\d{1,19}_\\d{1,3})\\b");
    private static final Pattern LOCATION = Pattern.compile("(?i)location(?:\\.href\\s*=|\\.replace\\s*\\(|\\s*=)\\s*['\"](https?://[^'\"\\s]+)['\"]");
    private static final Pattern MOBILE_DATA = Pattern.compile("window\\.\\$output\\s*=\\s*(?=\\{)");
    private static final Pattern TRACKS = Pattern.compile("var\\s+data\\s*=\\s*(?=\\[)");
    private static final Pattern INFO = Pattern.compile("var\\s+specialInfo\\s*=\\s*(?=\\{)");

    record Page(String body, String redirect) {}
    interface Fetcher { Page get(String url) throws IOException; }
    private final Fetcher fetcher;

    PublicPlaylists(Fetcher fetcher) { this.fetcher = fetcher; }

    static String share(String text) {
        if (text == null || text.length() > 16384) return null;
        Matcher links = LINK.matcher(text);
        while (links.find()) {
            String url = https(links.group().replaceAll("[.,;!)\\]]+$", "").replace("&amp;", "&"));
            String host = BiliData.host(url);
            if (netEase(host) && (host.endsWith("163cn.tv") || NET_ID.matcher(url).find() || url.contains("/shorturl/"))) return url;
            if (kugou(host) && (url.contains("/share/") || url.contains("/share?") || url.contains("/songlist/") || url.contains("/special/single/")
                    || url.contains("/plist/list/") || url.contains("/zlist") || host.matches("t\\d*\\.kugou\\.com"))) return url;
        }
        return null;
    }

    private static boolean netEase(String host) {
        return host.equals("music.163.com") || host.endsWith(".music.163.com") || host.equals("163cn.tv") || host.equals("www.163cn.tv");
    }

    private static boolean kugou(String host) {
        return host.equals("kugou.com") || host.endsWith(".kugou.com");
    }

    private static String https(String url) {
        return url.replaceFirst("(?i)^http://", "https://");
    }

    private static Page download(String url) throws IOException {
        HttpsURLConnection connection = BiliApi.open(url);
        try {
            boolean net = netEase(BiliData.host(url));
            connection.setRequestProperty("Referer", net ? NET + "/" : "https://www.kugou.com/");
            if (!net && !url.startsWith(DESKTOP)) connection.setRequestProperty("User-Agent", MOBILE);
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) return new Page("", connection.getHeaderField("Location"));
            if (status != 200) throw new IOException(HELP);
            try (InputStream stream = connection.getInputStream()) {
                return new Page(new String(PlaylistImport.bytes(stream, 6 * 1024 * 1024), StandardCharsets.UTF_8), null);
            }
        } finally {
            connection.disconnect();
        }
    }

    static PlaylistImport.Result load(String url) throws IOException {
        try {
            return new PublicPlaylists(PublicPlaylists::download).resolve(url);
        } catch (IOException problem) {
            if (problem.getClass() == IOException.class) throw problem;
            throw new IOException("读取歌单失败，请检查网络或用曲目清单导入");
        }
    }

    PlaylistImport.Result resolve(String input) throws IOException {
        String url = input;
        boolean net = netEase(BiliData.host(url));
        Set<String> visited = new HashSet<>();
        try {
            while (visited.size() < 5 && visited.add(url)) {
                String host = BiliData.host(url);
                if (url.length() > 4096 || !(net ? netEase(host) : kugou(host))) throw new IOException(HELP);
                if (net) {
                    Matcher match = NET_ID.matcher(url);
                    if (match.find()) {
                        String id = match.group(1) == null ? numeric(url, "id") : match.group(1);
                        if (!id.isEmpty()) return netEaseList(id);
                    }
                } else {
                    String id = kugouId(url);
                    if (!id.isEmpty()) return kugouList(id);
                    Matcher encoded = GCID.matcher(url);
                    if (encoded.find()) return mobileList(fetcher.get(MOBILE_LIST + encoded.group(1) + "/").body);
                    Matcher mobile = MOBILE_ID.matcher(URI.create(url).getPath());
                    if (mobile.matches()) return mobileCatalog(mobile.group(1));
                }
                Page page = fetcher.get(url);
                String target = page.redirect;
                if (target == null) {
                    if (!net && MOBILE_DATA.matcher(page.body).find()) return mobileList(page.body);
                    if (!net && INFO.matcher(page.body).find()) return desktopList(page.body, 0, 0);
                    Matcher location = LOCATION.matcher(page.body);
                    if (!location.find()) break;
                    target = location.group(1);
                }
                url = https(URI.create(url).resolve(target.replace("&amp;", "&")).toString());
            }
        } catch (IllegalArgumentException | JSONException malformed) {
            throw new IOException(HELP);
        }
        throw new IOException(HELP);
    }

    private static String numeric(String url, String key) {
        Matcher match = Pattern.compile("(?i)[?&#](?:" + key + ")=(\\d{1,19})(?=[&#]|$)").matcher(url);
        return match.find() ? match.group(1) : "";
    }

    private static String kugouId(String url) throws IOException {
        String decoded = URLDecoder.decode(url, "UTF-8");
        Matcher collection = COLLECTION.matcher(decoded);
        if (collection.find()) return collection.group(1);
        Matcher global = Pattern.compile("(?i)[?&#]global_collection_id=(\\d{1,3}_\\d{1,19}_\\d{1,19}_\\d{1,3})(?=[&#]|$)").matcher(decoded);
        if (global.find()) return "collection_" + global.group(1);
        Matcher path = KUGOU_ID.matcher(URI.create(url).getPath());
        if (path.find()) return path.group(1);
        String special = numeric(decoded, "specialid|special_id");
        if (!special.isEmpty() && !special.equals("0")) return special;
        String uid = numeric(decoded, "uid|userid|suid");
        String list = numeric(decoded, "listid|list_id|slid");
        if (!uid.isEmpty() && !list.isEmpty() && !GCID.matcher(decoded).find()) return "collection_3_" + uid + "_" + list + "_0";
        return "";
    }

    private PlaylistImport.Result netEaseList(String id) throws IOException, JSONException {
        String url = NET + "/api/v6/playlist/detail?id=" + id + "&n=1000&s=0";
        JSONObject body = new JSONObject(fetcher.get(url).body);
        JSONObject list = body.optJSONObject("playlist");
        if (list == null) list = body.optJSONObject("result");
        if (list == null || body.optInt("code") != 200) throw new IOException(HELP);
        JSONArray tracks = list.optJSONArray("tracks");
        JSONArray ids = list.optJSONArray("trackIds");
        int count = list.optInt("trackCount", 0);
        if (count > PlaylistImport.MAX_SONGS || (ids != null && ids.length() > PlaylistImport.MAX_SONGS)) {
            throw new IOException("单次最多导入 5000 首，请拆分歌单");
        }
        List<PlaylistImport.Song> songs = new ArrayList<>();
        if (ids == null || ids.length() == 0) {
            if (tracks != null) songs = PlaylistImport.songs(tracks);
        } else {
            count = Math.max(count, ids.length());
            Map<Long, PlaylistImport.Song> known = new HashMap<>();
            collect(known, tracks);
            List<Long> order = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            for (int index = 0; index < ids.length(); index++) {
                JSONObject item = ids.optJSONObject(index);
                long trackId = item == null ? ids.optLong(index) : item.optLong("id");
                if (trackId <= 0) continue;
                order.add(trackId);
                if (!known.containsKey(trackId)) missing.add(Long.toString(trackId));
            }
            for (int offset = 0; offset < missing.size(); offset += 100) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("已取消导入");
                List<String> batch = missing.subList(offset, Math.min(offset + 100, missing.size()));
                String details = NET + "/api/song/detail/?ids=%5B" + String.join("%2C", batch) + "%5D";
                try {
                    JSONArray more = new JSONObject(fetcher.get(details).body).optJSONArray("songs");
                    if (more == null || more.length() == 0) break;
                    collect(known, more);
                } catch (IOException | JSONException unavailable) {
                    break;
                }
            }
            for (Long trackId : order) if (known.containsKey(trackId)) songs.add(known.get(trackId));
        }
        return PlaylistImport.result(list.optString("name", "网易云歌单"), songs, count, false);
    }

    private static void collect(Map<Long, PlaylistImport.Song> known, JSONArray tracks) {
        if (tracks == null) return;
        for (int index = 0; index < tracks.length(); index++) {
            JSONObject item = tracks.optJSONObject(index);
            if (item == null || item.optLong("id") <= 0) continue;
            PlaylistImport.Song song = PlaylistImport.song(item);
            if (!song.title().isEmpty()) known.put(item.optLong("id"), song);
        }
    }

    private static Object embedded(String html, Pattern pattern) throws JSONException {
        Matcher start = pattern.matcher(html);
        return start.find() ? new JSONTokener(html.substring(start.end())).nextValue() : null;
    }

    private PlaylistImport.Result mobileCatalog(String code) throws IOException, JSONException {
        String url = "https://m.kugou.com/plist/list/" + code + "/?json=true";
        JSONObject body = new JSONObject(fetcher.get(url).body);
        JSONObject meta = body.getJSONObject("info").getJSONObject("list");
        JSONObject page = body.getJSONObject("list").getJSONObject("list");
        int count = page.optInt("total", meta.optInt("songcount"));
        List<PlaylistImport.Song> songs = PlaylistImport.songs(page.getJSONArray("info"));
        return extendedList(meta.optLong("specialid"), meta.optString("specialname", "酷狗歌单"), songs, count);
    }

    private PlaylistImport.Result mobileList(String html) throws IOException, JSONException {
        if (!(embedded(html, MOBILE_DATA) instanceof JSONObject data)) throw new IOException(HELP);
        JSONObject info = data.getJSONObject("info");
        JSONObject list = info.getJSONObject("listinfo");
        int total = list.optInt("count");
        List<PlaylistImport.Song> songs = PlaylistImport.songs(info.getJSONArray("songs"));
        return extendedList(list.optLong("specialid"), list.optString("name", "酷狗歌单"), songs, total);
    }

    private PlaylistImport.Result extendedList(long special, String name, List<PlaylistImport.Song> songs, int total) throws IOException {
        if (special > 0 && total > songs.size()) {
            try {
                PlaylistImport.Result extended = desktopList(fetcher.get(DESKTOP + special + ".html").body, total, special);
                if (extended.songs().size() > songs.size()) return extended;
            } catch (IOException | JSONException unavailable) {
                return publicSongs(special, name, songs, total);
            }
        }
        return PlaylistImport.result(name, songs, total, total == 0);
    }

    private PlaylistImport.Result kugouList(String id) throws IOException, JSONException {
        String html = fetcher.get(DESKTOP + id + ".html").body;
        if (!(embedded(html, INFO) instanceof JSONObject info)) throw new IOException(HELP);
        String encoded = info.optString("encode_gcid");
        long special = info.optLong("id");
        if (special <= 0 && id.matches("[0-9]{1,18}")) special = Long.parseLong(id);
        int count = 0;
        if (GCID.matcher(encoded).matches()) {
            try {
                Object output = embedded(fetcher.get(MOBILE_LIST + encoded + "/").body, MOBILE_DATA);
                if (output instanceof JSONObject object) {
                    JSONObject list = object.getJSONObject("info").getJSONObject("listinfo");
                    count = list.optInt("count");
                    if (special <= 0) special = list.optLong("specialid");
                }
            } catch (IOException | JSONException unavailable) {
                count = 0;
            }
        }
        return desktopList(html, count, special);
    }

    private PlaylistImport.Result desktopList(String html, int total, long special) throws IOException, JSONException {
        if (!(embedded(html, INFO) instanceof JSONObject info) || !(embedded(html, TRACKS) instanceof JSONArray tracks)) {
            throw new IOException(HELP);
        }
        List<PlaylistImport.Song> songs = PlaylistImport.songs(tracks);
        if (special <= 0) special = info.optLong("id");
        return publicSongs(special, info.optString("name", "酷狗歌单"), songs, total);
    }

    private PlaylistImport.Result publicSongs(long special, String name, List<PlaylistImport.Song> preview, int total) throws IOException {
        if (special <= 0 || (total > 0 && total <= preview.size())) {
            return PlaylistImport.result(name, preview, total, total == 0 && preview.size() >= 30);
        }
        List<PlaylistImport.Song> songs = new ArrayList<>();
        Set<List<PlaylistImport.Song>> seen = new HashSet<>();
        int reported = 0;
        for (int page = 1; page <= PlaylistImport.MAX_SONGS / PAGE_SIZE; page++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("已取消导入");
            String url = PUBLIC_SONGS + special + "&page=" + page + "&pagesize=" + PAGE_SIZE;
            try {
                JSONObject body = new JSONObject(fetcher.get(url).body);
                if (body.optInt("status") != 1) break;
                JSONObject data = body.getJSONObject("data");
                JSONArray items = data.getJSONArray("info");
                if (items.length() == 0 || items.length() > PAGE_SIZE) break;
                List<PlaylistImport.Song> chunk = PlaylistImport.songs(items);
                if (chunk.isEmpty() || !seen.add(chunk)) break;
                songs.addAll(chunk);
                reported = Math.max(reported, data.optInt("total"));
                if (items.length() < PAGE_SIZE || page * PAGE_SIZE >= Math.max(reported, total)) break;
            } catch (IOException | JSONException unavailable) {
                break;
            }
        }
        List<PlaylistImport.Song> best = songs.size() > preview.size() ? songs : preview;
        return PlaylistImport.result(name, best, Math.max(total, reported), reported == 0 && total == 0 && best.size() >= 30);
    }
}
