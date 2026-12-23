package com.ourhome.biliradio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import androidx.media3.common.util.UnstableApi;

import java.io.IOException;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@UnstableApi
public final class PlaylistMatchService extends Service {
    static final String PLAYLIST = "playlist";
    static final String CHANNEL = "playlist_matching";
    private static final String PAUSE = "pause";
    private static final int NOTIFICATION = 202;
    PlaylistMatcher.Source source = new PlaylistMatcher.Source() {
        @Override public List<BiliData.Video> search(String query) throws IOException {
            return BiliApi.search(query, 1).videos();
        }

        @Override public List<Track> parts(String bvid) throws IOException {
            return BiliApi.parts(bvid);
        }
    };

    interface Listener {
        void changed(long id, PlaylistMatcher.Entry entry, String message);
    }

    final class LocalBinder extends Binder {
        PlaylistMatchService service() { return PlaylistMatchService.this; }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<Long> queue = new LinkedHashSet<>();
    private final Set<Listener> listeners = new LinkedHashSet<>();
    private Match active;

    void subscribe(Listener listener) { listeners.add(listener); }
    void unsubscribe(Listener listener) { listeners.remove(listener); }
    boolean matching(long id) { return queue.contains(id); }

    String progress(long id) {
        if (active != null && active.id == id) return active.progress;
        return matching(id) ? "等待上一张歌单完成" : "";
    }

    @Override public IBinder onBind(Intent intent) { return new LocalBinder(); }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "歌单匹配", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        long id = intent == null ? 0 : intent.getLongExtra(PLAYLIST, 0);
        if (id <= 0) {
            if (active == null) stopSelf();
        } else if (PAUSE.equals(intent.getAction())) {
            pause(id);
            if (active == null) stopSelf();
        } else if (queue.add(id)) {
            if (active == null) startNext();
            notifyListeners(id, null, "");
        }
        return START_NOT_STICKY;
    }

    private void notifyListeners(long id, PlaylistMatcher.Entry entry, String message) {
        for (Listener listener : listeners) listener.changed(id, entry, message);
    }

    private void startNext() {
        if (queue.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        active = new Match(queue.iterator().next());
        startForeground(NOTIFICATION, active.notification());
        active.job = worker.submit(active);
    }

    void pause(long id) {
        if (!queue.remove(id)) return;
        if (active != null && active.id == id) {
            active.cancel();
            active = null;
            startNext();
        }
        notifyListeners(id, null, "已暂停，匹配结果已保存");
    }

    private void stopAll(String message) {
        if (active != null) active.cancel();
        active = null;
        Set<Long> stopped = new LinkedHashSet<>(queue);
        queue.clear();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        for (long id : stopped) notifyListeners(id, null, message);
    }

    @Override public void onTimeout(int startId, int type) {
        stopAll("系统已暂停后台匹配，稍后可继续");
    }

    @Override public void onDestroy() {
        if (active != null) active.cancel();
        active = null;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private final class Match implements Runnable {
        final long id;
        Future<?> job;
        volatile boolean cancelled;
        String progress = "正在准备匹配…";
        int done;
        long lastNotification;

        Match(long id) { this.id = id; }

        void cancel() {
            cancelled = true;
            job.cancel(true);
        }

        Notification notification() {
            Intent pause = new Intent(PlaylistMatchService.this, PlaylistMatchService.class).setAction(PAUSE).putExtra(PLAYLIST, id);
            PendingIntent action = PendingIntent.getService(PlaylistMatchService.this, Long.hashCode(id), pause, PendingIntent.FLAG_IMMUTABLE);
            Intent open = new Intent(PlaylistMatchService.this, PlaylistActivity.class).putExtra(PLAYLIST, id);
            PendingIntent content = PendingIntent.getActivity(PlaylistMatchService.this, Long.hashCode(id), open, PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = new Notification.Builder(PlaylistMatchService.this, CHANNEL).setSmallIcon(R.drawable.radio_mono)
                    .setContentTitle("Bilibili Radio · 歌单匹配").setContentIntent(content).setContentText(progress).setOnlyAlertOnce(true)
                    .setOngoing(true).addAction(new Notification.Action.Builder(null, "暂停", action).build());
            if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
            return builder.build();
        }

        @Override public void run() {
            try {
                PlaylistStore store = PlaylistStore.get(PlaylistMatchService.this);
                List<PlaylistMatcher.Entry> pending = PlaylistMatcher.pending(store.entries(id));
                main.post(() -> update(null, pending.size()));
                PlaylistMatcher.run(pending, source, 1500, () -> cancelled, entry -> {
                    store.save(id, entry);
                    main.post(() -> update(entry, pending.size()));
                });
                main.post(() -> finish("整单已检查完毕"));
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            } catch (ConcurrentModificationException changed) {
                main.post(() -> finish("歌单已变更，已暂停匹配"));
            } catch (IOException | RuntimeException failure) {
                String reason = failure instanceof BiliApi.Failure ? failure.getMessage()
                        : failure instanceof IOException ? "网络异常" : "无法保存歌单";
                main.post(() -> {
                    if (active == this) stopAll(reason + "，已暂停匹配，稍后可继续");
                });
            }
        }

        private void update(PlaylistMatcher.Entry entry, int total) {
            if (active != this) return;
            if (entry != null) done++;
            progress = getString(R.string.playlist_progress, done, total);
            long now = SystemClock.elapsedRealtime();
            if (now - lastNotification >= 1200) {
                lastNotification = now;
                startForeground(NOTIFICATION, notification());
            }
            notifyListeners(id, entry, "");
        }

        private void finish(String message) {
            if (active != this) return;
            active = null;
            queue.remove(id);
            notifyListeners(id, null, message);
            startNext();
        }
    }
}
