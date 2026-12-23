package com.ourhome.biliradio;

import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

final class BiliApi {
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    static final String HOME = "https://www.bilibili.com/";
    private static final String API = "https://api.bilibili.com";
    private static final String SEARCH = "https://search.bilibili.com";

    static final class Failure extends IOException {
        final int code;

        Failure(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    static boolean hasSession() {
        String cookies = CookieManager.getInstance().getCookie(API + "/");
        if (cookies == null) return false;
        for (String cookie : cookies.split(";")) {
            if (cookie.trim().startsWith("SESSDATA=") && cookie.trim().length() > 9) return true;
        }
        return false;
    }

    static BiliData.User user() throws IOException {
        JSONObject data = get("/x/web-interface/nav", HOME);
        if (!data.optBoolean("isLogin") || data.optLong("mid") <= 0) throw failure(-101);
        return new BiliData.User(data.optLong("mid"), data.optString("uname", "已登录"));
    }

    static BiliData.Page search(String text, int page) throws IOException {
        return BiliData.videos(searchData("video", text, page), page, false);
    }

    static UpProfile.Results searchUsers(String text, int page) throws IOException {
        return UpProfile.results(searchData("bili_user", text, page), page);
    }

    private static JSONObject searchData(String type, String text, int page) throws IOException {
        String path = "/x/web-interface/search/type?search_type=" + type + "&page_size=20&page=" + page
                + "&keyword=" + URLEncoder.encode(text, "UTF-8");
        ensureGuest();
        return get(path, SEARCH + "/");
    }

    private static void ensureGuest() throws IOException {
        String cookies = CookieManager.getInstance().getCookie(API + "/");
        if (cookies == null || !cookies.contains("buvid3=")) warmGuest();
    }

    static UpProfile profile(long mid) throws IOException {
        return UpProfile.card(get("/x/web-interface/card?mid=" + mid + "&photo=true", HOME), mid);
    }

    static UpProfile.Posts posts(long mid, String offset) throws IOException {
        ensureGuest();
        String path = "/x/polymer/web-dynamic/v1/feed/space?host_mid=" + mid + "&type=video&offset="
                + URLEncoder.encode(offset, "UTF-8");
        return UpProfile.feed(get(path, HOME), mid, offset);
    }

    static BiliData.VideoRef resolveShort(String link) throws IOException {
        if (!"b23.tv".equals(BiliData.host(link))) throw failure(-400);
        HttpsURLConnection connection = open(link);
        try {
            int status = connection.getResponseCode();
            String target = connection.getHeaderField("Location");
            if (status >= 300 && status < 400 && target != null && BiliData.loginPage(target)) {
                BiliData.VideoRef ref = BiliData.videoRef(target);
                if (ref != null) return ref;
            }
            throw new Failure(status, "无法展开短链接，请粘贴 BV 号或完整视频链接");
        } finally {
            connection.disconnect();
        }
    }

    static List<Track> parts(String bvid) throws IOException {
        if (!Track.BV.matcher(bvid).matches()) throw failure(-400);
        List<Track> tracks = Track.parts(get("/x/web-interface/view?bvid=" + bvid, HOME + "video/" + bvid));
        if (tracks.isEmpty()) throw new Failure(-404, "这个视频没有可用分 P");
        return tracks;
    }

    static List<BiliData.Folder> folders(long mid) throws IOException {
        JSONArray items = get("/x/v3/fav/folder/created/list-all?up_mid=" + mid, HOME).optJSONArray("list");
        List<BiliData.Folder> result = new ArrayList<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null || item.optLong("id") <= 0) continue;
                result.add(new BiliData.Folder(item.optLong("id"), item.optString("title"),
                        item.optInt("media_count"), BiliData.cover(item.optString("cover"))));
            }
        }
        return result;
    }

    static BiliData.Page favorites(long folderId, int page) throws IOException {
        String path = "/x/v3/fav/resource/list?media_id=" + folderId + "&pn=" + page
                + "&ps=20&order=mtime&type=0&tid=0&platform=web";
        return BiliData.videos(get(path, HOME), page, true);
    }

    static BiliData.Audio audio(String bvid, long cid, BiliData.Quality quality) throws IOException {
        if (!Track.BV.matcher(bvid).matches() || cid < 1) throw failure(-400);
        String path = "/x/player/playurl?bvid=" + bvid + "&cid=" + cid + "&qn=16&fnval=16&fnver=0&fourk=0";
        JSONObject data = get(path, HOME + "video/" + bvid);
        BiliData.Audio audio = BiliData.audio(data.optJSONObject("dash"), quality);
        if (audio == null) throw new Failure(-1, "没有可用的音频流，请确认登录状态和视频权限");
        return audio;
    }

    static HttpsURLConnection open(String url) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", UA);
        connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        return connection;
    }

    private static void warmGuest() throws IOException {
        HttpsURLConnection connection = open(HOME);
        try {
            connection.getResponseCode();
            for (Map.Entry<String, List<String>> field : connection.getHeaderFields().entrySet()) {
                if (!"Set-Cookie".equalsIgnoreCase(field.getKey())) continue;
                for (String cookie : field.getValue()) {
                    if (cookie.startsWith("buvid3=") || cookie.startsWith("buvid4=") || cookie.startsWith("b_nut=")) {
                        CookieManager.getInstance().setCookie(HOME, cookie);
                    }
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject get(String path, String referer) throws IOException {
        String url = API + path;
        HttpsURLConnection connection = open(url);
        try {
            connection.setRequestProperty("Referer", referer);
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            if (referer.startsWith(SEARCH)) connection.setRequestProperty("Origin", SEARCH);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null && !cookies.isEmpty()) connection.setRequestProperty("Cookie", cookies);
            int status = connection.getResponseCode();
            if (status != 200) throw failure(status);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > 5 * 1024 * 1024) throw new Failure(-1, "响应过大，请缩小搜索范围");
                    bytes.write(buffer, 0, count);
                }
                JSONObject body = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                int code = body.optInt("code", -1);
                if (code != 0) throw failure(code);
                JSONObject data = body.optJSONObject("data");
                if (data == null) throw failure(-1);
                return data;
            } catch (JSONException invalid) {
                throw new Failure(-1, "B 站返回了非预期内容，请稍后再试");
            }
        } finally {
            connection.disconnect();
        }
    }

    private static Failure failure(int code) {
        String message = switch (code) {
            case -101, 401 -> "登录已失效，请重新登录 B 站";
            case -404, 404, 62002 -> "视频不存在或已被删除";
            case -403, 403, 62004 -> "没有访问权限，请确认账号及视频状态";
            case -412, -352, 412, 429 -> "B 站暂时限制了请求，请稍后再试或使用 BV 号";
            case -400 -> "视频编号或链接格式不正确";
            default -> "B 站请求失败（" + code + "），请稍后重试";
        };
        return new Failure(code, message);
    }
}
