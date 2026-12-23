package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public class ReleaseUpdateTest {
    private static final String NAME = "Bilibili.Radio_0.10.0_android.apk";
    private static final String URL = "https://github.com/ourhome-macro/Bilibili-radio/releases/download/v0.10.0/" + NAME;

    private JSONObject release(String url) throws JSONException {
        JSONObject asset = new JSONObject().put("name", NAME).put("browser_download_url", url);
        return new JSONObject().put("tag_name", "v0.10.0").put("assets", new JSONArray().put(asset));
    }

    @Test public void offersOnlyANewerStableVersion() throws Exception {
        assertEquals(URL, ReleaseUpdate.parse("0.9.99", release(URL)).download());
        assertNull(ReleaseUpdate.parse("0.10.0", release(URL)));
        assertNull(ReleaseUpdate.parse("1.0.0", release(URL)));
        assertNull(ReleaseUpdate.parse("0.3.0", release(URL).put("draft", true)));
        assertNull(ReleaseUpdate.parse("0.3.0", release(URL).put("prerelease", true)));
    }

    @Test public void rejectsOtherHostsAndWrongAssets() {
        assertThrows(IOException.class, () -> ReleaseUpdate.parse("0.3.0", release(URL.replace("github.com", "example.com"))));
        assertThrows(IOException.class, () -> ReleaseUpdate.parse("0.3.0", release(URL.replace("android.apk", "other.apk"))));
    }
}
