package com.ourhome.biliradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

@UnstableApi
final class PlayerPanel {
    private static final int SOFT = 0xffc2cad6;
    private static final float[] SPEEDS = {0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
    private static final String[] SPEED_LABELS = {"0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"};
    private final Activity activity;
    private final Ui ui;
    private final Library library;
    private final Covers covers;
    private final ImageView cover;
    private final TextView title, details, elapsed, length;
    private final ImageButton previous, play, next;
    private final Button like, mode, quality, speed;
    private final SeekBar seek;
    final LinearLayout view;
    private PlaybackService service;
    private boolean dragging;

    PlayerPanel(Activity activity, Ui ui, Library library, Covers covers, Runnable showQueue, Runnable onLike) {
        this.activity = activity;
        this.ui = ui;
        this.library = library;
        this.covers = covers;
        view = ui.column();
        view.setBackground(ui.background(Ui.INK, 24));
        ui.pad(view, 12, 8);
        view.setVisibility(View.GONE);
        LinearLayout top = ui.row();
        top.setOnClickListener(view -> showQueue.run());
        cover = new ImageView(activity);
        cover.setBackground(ui.background(Ui.CORAL, 12));
        cover.setClipToOutline(true);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        top.addView(cover, ui.dp(46), ui.dp(46));
        LinearLayout labels = ui.column();
        ui.pad(labels, 10, 0);
        title = ui.text("", 16, Ui.WHITE, true);
        details = ui.text("", 12, SOFT, false);
        labels.addView(title);
        labels.addView(details);
        top.addView(labels, Ui.stretch());
        like = ui.button("♡", Ui.WHITE, Color.TRANSPARENT, () -> {
            if (service != null && service.current() != null) {
                library.toggleLike(service.current());
                refresh();
                onLike.run();
            }
        });
        like.setTextSize(24);
        ui.pad(like, 0, 0);
        top.addView(like, ui.dp(48), ui.dp(48));
        view.addView(top);
        LinearLayout progress = ui.row();
        elapsed = ui.text("00:00", 11, SOFT, false);
        length = ui.text("00:00", 11, SOFT, false);
        progress.addView(elapsed);
        seek = new SeekBar(activity);
        seek.setMax(10000);
        seek.setContentDescription("播放进度");
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0xff626a76));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) elapsed.setText(Track.time(duration() * value / 10000000));
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (service != null && duration() > 0) service.player.seekTo(duration() * bar.getProgress() / 10000);
                dragging = false;
            }
        });
        progress.addView(seek, new LinearLayout.LayoutParams(0, ui.dp(36), 1));
        progress.addView(length);
        view.addView(progress);
        LinearLayout buttons = ui.row();
        buttons.setGravity(Gravity.CENTER);
        mode = ui.button("顺序", SOFT, Color.TRANSPARENT, this::chooseMode);
        ui.pad(mode, 0, 0);
        mode.setTextSize(13);
        buttons.addView(mode, Ui.stretch());
        previous = transport(android.R.drawable.ic_media_previous, "上一首", () -> service.player.seekToPreviousMediaItem());
        play = transport(android.R.drawable.ic_media_play, "播放", () -> {
            if (playing()) service.player.pause();
            else service.play();
        });
        play.setBackground(ui.ripple(Ui.CORAL, 28));
        next = transport(android.R.drawable.ic_media_next, "下一首", () -> service.player.seekToNextMediaItem());
        buttons.addView(previous, ui.dp(46), ui.dp(48));
        buttons.addView(play, ui.dp(50), ui.dp(50));
        buttons.addView(next, ui.dp(46), ui.dp(48));
        speed = ui.button("1×", SOFT, Color.TRANSPARENT, this::chooseSpeed);
        ui.pad(speed, 0, 0);
        speed.setTextSize(13);
        buttons.addView(speed, Ui.stretch());
        quality = ui.button("自动", SOFT, Color.TRANSPARENT, this::chooseQuality);
        ui.pad(quality, 0, 0);
        quality.setTextSize(13);
        buttons.addView(quality, Ui.stretch());
        view.addView(buttons);
    }

    private ImageButton transport(int icon, String description, Runnable action) {
        ImageButton button = new ImageButton(activity);
        button.setImageResource(icon);
        button.setImageTintList(ColorStateList.valueOf(Ui.WHITE));
        button.setBackground(ui.ripple(Color.TRANSPARENT, 24));
        button.setContentDescription(description);
        button.setOnClickListener(view -> { if (service != null) action.run(); });
        return button;
    }

    void bind(PlaybackService service) {
        this.service = service;
        refresh();
    }

    private boolean playing() {
        Player player = service.player;
        return player.getPlayWhenReady() && player.getPlayerError() == null && player.getPlaybackState() != Player.STATE_ENDED;
    }

    void refresh() {
        Track track = service == null ? null : service.current();
        if (track == null) {
            view.setVisibility(View.GONE);
            return;
        }
        view.setVisibility(View.VISIBLE);
        title.setText(track.label());
        details.setText(service.status());
        covers.bind(cover, track.cover());
        boolean liked = library.liked(track);
        like.setText(liked ? "♥" : "♡");
        like.setTextColor(liked ? Ui.CORAL : Ui.WHITE);
        like.setContentDescription(liked ? "取消喜欢" : "我喜欢");
        mode.setText(PlaybackService.MODES[library.mode()]);
        mode.setContentDescription("播放模式：" + mode.getText());
        speed.setText(SPEED_LABELS[speedIndex()]);
        speed.setContentDescription("倍速：" + speed.getText());
        quality.setText(library.quality().label);
        quality.setContentDescription("音质：" + quality.getText());
        previous.setEnabled(service.player.hasPreviousMediaItem());
        next.setEnabled(service.player.hasNextMediaItem());
        previous.setAlpha(previous.isEnabled() ? 1f : 0.3f);
        next.setAlpha(next.isEnabled() ? 1f : 0.3f);
        play.setImageResource(playing() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        play.setContentDescription(playing() ? "暂停" : "播放");
        tick();
    }

    private long duration() {
        if (service == null || service.current() == null) return 0;
        long value = service.player.getDuration();
        return value > 0 ? value : service.current().duration() * 1000L;
    }

    void tick() {
        if (dragging || service == null || service.current() == null) return;
        long position = service.player.getCurrentPosition();
        long total = duration();
        elapsed.setText(Track.time(position / 1000));
        length.setText(Track.time(total / 1000));
        seek.setEnabled(total > 0);
        seek.setProgress(total == 0 ? 0 : (int) (position * 10000 / total));
    }

    private void chooseMode() {
        new AlertDialog.Builder(activity).setTitle("播放模式")
                .setSingleChoiceItems(PlaybackService.MODES, library.mode(), (dialog, which) -> {
                    if (service != null) service.mode(which);
                    refresh();
                    dialog.dismiss();
                }).show();
    }

    private int speedIndex() {
        for (int index = 0; index < SPEEDS.length; index++) if (library.speed() == SPEEDS[index]) return index;
        return 1;
    }

    private void chooseSpeed() {
        new AlertDialog.Builder(activity).setTitle("播放倍速")
                .setSingleChoiceItems(SPEED_LABELS, speedIndex(), (dialog, which) -> {
                    if (service != null) service.speed(SPEEDS[which]);
                    refresh();
                    dialog.dismiss();
                }).show();
    }

    private void chooseQuality() {
        BiliData.Quality[] levels = BiliData.Quality.values();
        String[] labels = new String[levels.length];
        for (int index = 0; index < levels.length; index++) labels[index] = levels[index].label;
        new AlertDialog.Builder(activity).setTitle("音质偏好 · 不可用时自动回退")
                .setSingleChoiceItems(labels, library.quality().ordinal(), (dialog, which) -> {
                    if (service != null && library.quality() != levels[which]) {
                        library.quality(levels[which]);
                        service.resetStreams(true);
                    }
                    refresh();
                    dialog.dismiss();
                }).show();
    }
}
