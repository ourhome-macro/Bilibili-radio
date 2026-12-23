package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

record ReleaseUpdate(String version, String download) {
    private static final String REPO = "ourhome-macro/Bilibili-radio";
    private static final Pattern STABLE = Pattern.compile("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");

    static ReleaseUpdate check(String current) throws IOException, JSONException {
        URL url = new URL("https://api.github.com/repos/" + REPO + "/releases/latest");
        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "Bilibili-Radio-Android");
        connection.setConnectTimeout(6500);
        connection.setReadTimeout(6500);
        try {
            if (connection.getResponseCode() != 200) throw new IOException();
            try (InputStream stream = connection.getInputStream()) {
                return parse(current, new JSONObject(new String(PlaylistImport.bytes(stream, 512 * 1024), StandardCharsets.UTF_8)));
            }
        } finally {
            connection.disconnect();
        }
    }

    static ReleaseUpdate parse(String current, JSONObject release) throws IOException {
        String tag = release.optString("tag_name");
        if (release.optBoolean("draft") || release.optBoolean("prerelease") || !tag.startsWith("v")) return null;
        String version = tag.substring(1);
        if (!STABLE.matcher(version).matches() || !STABLE.matcher(current).matches()) return null;
        String[] target = version.split("\\.");
        String[] installed = current.split("\\.");
        for (int index = 0; index < target.length; index++) {
            int delta = Integer.parseInt(target[index]) - Integer.parseInt(installed[index]);
            if (delta < 0 || (delta == 0 && index == target.length - 1)) return null;
            if (delta > 0) break;
        }
        String name = "Bilibili.Radio_" + version + "_android.apk";
        String url = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + name;
        JSONArray assets = release.optJSONArray("assets");
        if (assets != null) {
            for (int index = 0; index < assets.length(); index++) {
                JSONObject asset = assets.optJSONObject(index);
                if (asset != null && name.equals(asset.optString("name")) && url.equals(asset.optString("browser_download_url"))) {
                    return new ReleaseUpdate(version, url);
                }
            }
        }
        throw new IOException("此版本没有正式 APK");
    }
}
