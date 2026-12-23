package com.ourhome.biliradio;

import android.net.Uri;
import android.os.SystemClock;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.ResolvingDataSource;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@UnstableApi
final class StreamResolver implements ResolvingDataSource.Resolver {
    private record Stream(BiliData.Audio audio, long expires) {}
    private final ConcurrentHashMap<String, Stream> cache = new ConcurrentHashMap<>();
    private volatile BiliData.Quality quality;
    private volatile String retryId = "";
    private volatile int generation;

    StreamResolver(BiliData.Quality quality) {
        this.quality = quality;
    }

    void reset(BiliData.Quality value) {
        quality = value;
        retryId = "";
        generation++;
        cache.clear();
    }

    void retry(String id) {
        retryId = id;
        cache.remove(id);
    }

    String actualQuality(String id) {
        Stream stream = cache.get(id);
        return stream == null ? "" : stream.audio.label();
    }

    @Override
    public DataSpec resolveDataSpec(DataSpec spec) throws IOException {
        List<String> path = spec.uri.getPathSegments();
        if (!"radio".equals(spec.uri.getScheme()) || path.size() != 2) throw new IOException("Invalid media item");
        String bvid = path.get(0);
        long cid;
        try {
            cid = Long.parseLong(path.get(1));
        } catch (NumberFormatException invalid) {
            throw new IOException("Invalid CID");
        }
        String id = bvid + ":" + cid;
        int token = generation;
        boolean retry = retryId.equals(id);
        Stream stream = cache.get(id);
        if (stream == null || stream.expires <= SystemClock.elapsedRealtime()) {
            BiliData.Audio audio = BiliApi.audio(bvid, cid, retry ? BiliData.Quality.HIGH : quality);
            if (generation != token) throw new IOException("Session changed");
            stream = new Stream(audio, SystemClock.elapsedRealtime() + 180000);
            if (cache.size() >= 8) cache.clear();
            cache.put(id, stream);
        }
        List<String> urls = stream.audio.urls();
        String url = urls.get(retry && urls.size() > 1 ? 1 : 0);
        return spec.withUri(Uri.parse(url)).withAdditionalHeaders(
                Collections.singletonMap("Referer", BiliApi.HOME + "video/" + bvid));
    }
}
