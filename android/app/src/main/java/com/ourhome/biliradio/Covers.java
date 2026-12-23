package com.ourhome.biliradio;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

final class Covers {
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> cache = new LruCache<>(64);

    void bind(ImageView image, String cover) {
        if (cover.equals(image.getTag())) return;
        image.setTag(cover);
        image.setImageResource(R.drawable.radio);
        if (cover.isEmpty()) return;
        Bitmap cached = cache.get(cover);
        if (cached != null) {
            image.setImageBitmap(cached);
            return;
        }
        workers.execute(() -> {
            try {
                HttpsURLConnection connection = BiliApi.open(cover + "@180w_180h_1c.jpg");
                try {
                    connection.setRequestProperty("Referer", BiliApi.HOME);
                    if (connection.getResponseCode() != 200) return;
                    try (InputStream input = connection.getInputStream()) {
                        Bitmap bitmap = BitmapFactory.decodeStream(input);
                        if (bitmap == null) return;
                        cache.put(cover, bitmap);
                        image.post(() -> {
                            if (cover.equals(image.getTag())) image.setImageBitmap(bitmap);
                        });
                    }
                } finally {
                    connection.disconnect();
                }
            } catch (IOException ignored) {
                return;
            }
        });
    }

    void close() {
        workers.shutdownNow();
    }
}
