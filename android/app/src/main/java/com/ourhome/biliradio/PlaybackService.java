package com.ourhome.biliradio;

import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@UnstableApi
public final class PlaybackService extends MediaSessionService implements Player.Listener {
    static final String LOCAL = "com.ourhome.biliradio.LOCAL";
    static final String[] MODES = {"顺序", "列表循环", "单曲循环", "随机"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private Library library;
    private StreamResolver resolver;
    private String lastPlayed = "";
    private boolean retried;
    private String error = "";
    ExoPlayer player;

    final class LocalBinder extends Binder {
        PlaybackService service() {
            return PlaybackService.this;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        IBinder binder = super.onBind(intent);
        return intent != null && LOCAL.equals(intent.getAction()) ? new LocalBinder() : binder;
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controller) {
        return session;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        DefaultMediaNotificationProvider notifications = new DefaultMediaNotificationProvider.Builder(this)
                .setChannelName(R.string.playback_channel).build();
        notifications.setSmallIcon(R.drawable.radio_mono);
        setMediaNotificationProvider(notifications);
        library = new Library(this);
        resolver = new StreamResolver(library.quality());
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent(BiliApi.UA)
                .setConnectTimeoutMs(10000).setReadTimeoutMs(18000).setAllowCrossProtocolRedirects(false);
        ResolvingDataSource.Factory source = new ResolvingDataSource.Factory(http, resolver);
        player = new ExoPlayer.Builder(this).setMediaSourceFactory(new DefaultMediaSourceFactory(source))
                .setAudioAttributes(AudioAttributes.DEFAULT, true).setHandleAudioBecomingNoisy(true)
                .setMaxSeekToPreviousPositionMs(0).setWakeMode(C.WAKE_MODE_NETWORK).build();
        player.setPlaybackSpeed(library.speed());
        mode(library.mode());
        List<Track> saved = library.tracks(Library.QUEUE);
        if (!saved.isEmpty()) {
            int start = Math.min(Math.max(library.currentIndex(), 0), saved.size() - 1);
            player.setMediaItems(items(saved), start, library.progress(saved.get(start)));
        }
        player.addListener(this);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        session = new MediaSession.Builder(this, player).setSessionActivity(open).setCallback(new MediaSession.Callback() {
            @Override
            public MediaSession.ConnectionResult onConnect(MediaSession mediaSession, MediaSession.ControllerInfo controller) {
                Player.Commands controls = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_SET_MEDIA_ITEM).remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).build();
                return new MediaSession.ConnectionResult.AcceptedResultBuilder(mediaSession)
                        .setAvailablePlayerCommands(controls).build();
            }
        }).build();
        addSession(session);
    }

    private static List<MediaItem> items(List<Track> tracks) {
        List<MediaItem> result = new ArrayList<>();
        for (Track track : tracks) {
            MediaMetadata.Builder metadata = new MediaMetadata.Builder().setTitle(track.label()).setArtist(track.owner());
            if (!track.cover().isEmpty()) metadata.setArtworkUri(Uri.parse(track.cover() + "@320w_320h_1c.jpg"));
            result.add(new MediaItem.Builder().setMediaId(track.id()).setMediaMetadata(metadata.build()).setTag(track)
                    .setUri("radio://audio/" + track.bvid() + "/" + track.cid()).setMimeType(MimeTypes.AUDIO_MP4).build());
        }
        return result;
    }

    private static Track track(MediaItem item) {
        if (item == null || item.localConfiguration == null) return null;
        return (Track) item.localConfiguration.tag;
    }

    Track current() {
        return track(player.getCurrentMediaItem());
    }

    List<Track> queue() {
        List<Track> result = new ArrayList<>();
        for (int index = 0; index < player.getMediaItemCount(); index++) result.add(track(player.getMediaItemAt(index)));
        return result;
    }

    void playAll(List<Track> tracks, int index) {
        if (tracks.isEmpty()) return;
        save();
        player.setMediaItems(items(tracks), index, library.progress(tracks.get(index)));
        play();
    }

    void append(List<Track> tracks) {
        if (tracks.isEmpty()) return;
        if (player.getMediaItemCount() == 0) {
            player.setMediaItems(items(tracks), 0, library.progress(tracks.get(0)));
        } else {
            player.addMediaItems(items(tracks));
        }
    }

    void playTrack(Track track) {
        for (int index = 0; index < player.getMediaItemCount(); index++) {
            if (player.getMediaItemAt(index).mediaId.equals(track.id())) {
                select(index);
                return;
            }
        }
        append(Collections.singletonList(track));
        select(player.getMediaItemCount() - 1);
    }

    void select(int index) {
        if (index < 0 || index >= player.getMediaItemCount()) return;
        if (index != player.getCurrentMediaItemIndex()) player.seekToDefaultPosition(index);
        play();
    }

    void clearQueue() {
        save();
        player.pause();
        player.clearMediaItems();
        resolver.reset(library.quality());
    }

    void editQueue(Track track, int index, boolean playNext) {
        if (index >= 0 && (index >= player.getMediaItemCount() || !player.getMediaItemAt(index).mediaId.equals(track.id()))) return;
        int current = player.getCurrentMediaItemIndex();
        if (!playNext && index >= 0) {
            player.removeMediaItem(index);
        } else if (index < 0) {
            player.addMediaItem(Math.min(current + 1, player.getMediaItemCount()), items(Collections.singletonList(track)).get(0));
        } else if (index != current) {
            player.moveMediaItem(index, index < current ? current : current + 1);
        }
    }

    void play() {
        if (current() == null) return;
        error = "";
        retried = false;
        if (player.getPlaybackState() == Player.STATE_ENDED) player.seekToDefaultPosition();
        if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
        player.play();
    }

    void mode(int mode) {
        player.setShuffleModeEnabled(mode == 3);
        player.setRepeatMode(mode == 2 ? Player.REPEAT_MODE_ONE : mode == 0 ? Player.REPEAT_MODE_OFF : Player.REPEAT_MODE_ALL);
        library.mode(mode);
    }

    void speed(float value) {
        player.setPlaybackSpeed(value);
        library.speed(value);
    }

    void resetStreams(boolean resume) {
        boolean playing = player.getPlayWhenReady();
        save();
        player.pause();
        player.stop();
        resolver.reset(library.quality());
        error = "";
        if (resume && playing) play();
    }

    String status() {
        if (!error.isEmpty()) return error;
        if (player.getPlaybackState() == Player.STATE_BUFFERING) return retried ? "正在切换线路…" : "正在加载…";
        Track track = current();
        String quality = track == null ? "" : resolver.actualQuality(track.id());
        return track == null ? "" : track.owner() + (quality.isEmpty() ? "" : "  ·  " + quality);
    }

    private final Runnable heartbeat = new Runnable() {
        @Override
        public void run() {
            save();
            if (player.isPlaying()) main.postDelayed(this, 5000);
        }
    };

    private void save() {
        Track track = current();
        if (track == null) return;
        library.setIndex(player.getCurrentMediaItemIndex());
        library.saveProgress(track.id(), player.getPlaybackState() == Player.STATE_ENDED ? 0 : player.getCurrentPosition());
    }

    @Override
    public void onIsPlayingChanged(boolean playing) {
        main.removeCallbacks(heartbeat);
        if (playing) {
            recordCurrent();
            main.postDelayed(heartbeat, 5000);
        } else {
            save();
        }
    }

    private void recordCurrent() {
        Track track = current();
        if (track != null && !lastPlayed.equals(track.id())) {
            lastPlayed = track.id();
            library.played(track);
        }
    }

    @Override
    public void onTimelineChanged(Timeline timeline, int reason) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            library.saveTracks(Library.QUEUE, queue());
            library.setIndex(player.getCurrentMediaItemIndex());
        }
    }

    @Override
    public void onPositionDiscontinuity(Player.PositionInfo oldPosition, Player.PositionInfo newPosition, int reason) {
        if (oldPosition.mediaItem == null) return;
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            library.saveProgress(oldPosition.mediaItem.mediaId, 0);
        } else if (newPosition.mediaItem == null || !oldPosition.mediaItem.mediaId.equals(newPosition.mediaItem.mediaId)) {
            library.saveProgress(oldPosition.mediaItem.mediaId, oldPosition.positionMs);
        } else if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            library.saveProgress(oldPosition.mediaItem.mediaId, newPosition.positionMs);
        }
    }

    @Override
    public void onMediaItemTransition(MediaItem item, int reason) {
        error = "";
        retried = false;
        library.setIndex(player.getCurrentMediaItemIndex());
        Track next = track(item);
        if (next == null) return;
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && player.getCurrentPosition() == 0) {
            long progress = library.progress(next);
            if (progress > 0) player.seekTo(progress);
        }
        if (player.isPlaying()) recordCurrent();
    }

    @Override
    public void onPlaybackStateChanged(int state) {
        if (state == Player.STATE_ENDED) save();
    }

    @Override
    public void onPlayerError(PlaybackException exception) {
        Track track = current();
        if (track == null) return;
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof BiliApi.Failure failure) {
                error = failure.getMessage();
                return;
            }
        }
        if (retried) {
            error = "播放失败，检查网络或音质后点播放重试";
            return;
        }
        retried = true;
        resolver.retry(track.id());
        main.post(() -> {
            if (current() == track && player.getPlayerError() == exception && player.getPlayWhenReady()) player.prepare();
        });
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        save();
        player.removeListener(this);
        session.release();
        player.release();
        super.onDestroy();
    }
}
