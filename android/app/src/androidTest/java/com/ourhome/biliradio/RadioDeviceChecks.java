package com.ourhome.biliradio;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.source.SilenceMediaSource;
import androidx.media3.session.DefaultMediaNotificationProvider;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

@UnstableApi
public final class RadioDeviceChecks extends Instrumentation {
    private static final Track TRACK = new Track("BV16A4y1D7fW", 42L, "Radio fixture", "Artist", "", 60, 1);
    private final CountDownLatch ready = new CountDownLatch(2);
    private final CountDownLatch releaseSearch = new CountDownLatch(1);
    private final CountDownLatch completed = new CountDownLatch(1);
    private PlaybackService player;
    private PlaylistMatchService matcher;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder instanceof PlaybackService.LocalBinder playback) player = playback.service();
            if (binder instanceof PlaylistMatchService.LocalBinder playlists) matcher = playlists.service();
            ready.countDown();
        }

        @Override public void onServiceDisconnected(ComponentName name) {}
    };

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            checkServices();
            result.putString("status", "RADIO_DEVICE_CHECKS_OK");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("failure", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void checkServices() throws Exception {
        Context context = getTargetContext();
        Activity activity = startActivitySync(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        context.bindService(new Intent(context, PlaybackService.class).setAction(PlaybackService.LOCAL), connection, Context.BIND_AUTO_CREATE);
        context.bindService(new Intent(context, PlaylistMatchService.class), connection, Context.BIND_AUTO_CREATE);
        if (!ready.await(10, TimeUnit.SECONDS)) throw new AssertionError("Services not bound");
        PlaylistStore store = PlaylistStore.get(context);
        PlaylistImport.Song song = new PlaylistImport.Song("Morning", "Artist");
        long id = store.saveList("Radio test", Collections.nCopies(105, song), null).id();
        runOnMainSync(() -> {
            SilenceMediaSource audio = new SilenceMediaSource.Factory().setDurationUs(60000000).setTag(TRACK).createMediaSource();
            audio.updateMediaItem(audio.getMediaItem().buildUpon().setMediaId(TRACK.id())
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle(TRACK.title()).setArtist(TRACK.owner()).build()).build());
            player.player.setMediaSource(audio);
            player.play();
            matcher.source = new PlaylistMatcher.Source() {
                @Override public List<BiliData.Video> search(String query) throws IOException {
                    try {
                        if (!releaseSearch.await(25, TimeUnit.SECONDS)) throw new IOException("Notification timeout");
                    } catch (InterruptedException cancelled) {
                        throw new IOException(cancelled);
                    }
                    return Collections.singletonList(new BiliData.Video(TRACK.bvid(), TRACK.title(), TRACK.owner(), "", "01:00"));
                }
                @Override public List<Track> parts(String bvid) { return Collections.singletonList(TRACK); }
            };
            matcher.subscribe((playlist, entry, message) -> {
                if (playlist == id && !message.isEmpty()) completed.countDown();
            });
            context.startForegroundService(new Intent(context, PlaylistMatchService.class).putExtra(PlaylistMatchService.PLAYLIST, id));
        });
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        await(() -> visible(manager, DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID, true), "media notification with session token");
        await(() -> visible(manager, PlaylistMatchService.CHANNEL, false), "playlist notification with pause action");
        runOnMainSync(() -> activity.moveTaskToBack(true));
        releaseSearch.countDown();
        if (!completed.await(20, TimeUnit.SECONDS)) throw new AssertionError("Background matching timed out");
        List<PlaylistMatcher.Entry> entries = store.entries(id);
        if (entries.size() != 105 || !TRACK.equals(entries.get(104).track()) || PlaylistMatcher.playable(entries).size() != 105) {
            throw new AssertionError("Incomplete playlist");
        }
        await(() -> !visible(manager, PlaylistMatchService.CHANNEL, false), "matching notification removal");
        if (!visible(manager, DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID, true)) throw new AssertionError("Lost media notification");
        runOnMainSync(() -> player.clearQueue());
        context.unbindService(connection);
        store.delete(id);
    }

    private static boolean visible(NotificationManager manager, String channel, boolean media) {
        for (StatusBarNotification status : manager.getActiveNotifications()) {
            Notification notice = status.getNotification();
            if (!channel.equals(notice.getChannelId())) continue;
            if (media ? notice.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) : notice.actions != null && notice.actions.length > 0) return true;
        }
        return false;
    }

    private static void await(BooleanSupplier condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (!condition.getAsBoolean()) {
            if (SystemClock.elapsedRealtime() > deadline) throw new AssertionError(message);
            SystemClock.sleep(100);
        }
    }
}
