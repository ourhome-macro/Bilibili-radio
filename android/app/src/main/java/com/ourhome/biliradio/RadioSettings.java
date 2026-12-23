package com.ourhome.biliradio;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.DefaultMediaNotificationProvider;

import org.json.JSONException;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

@UnstableApi
final class RadioSettings {
    private static final String MEDIA = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID;
    private final Activity activity;
    private final SharedPreferences prefs;
    private final ExecutorService worker;
    private final NotificationManager notifications;
    private boolean checking;

    RadioSettings(Activity activity, ExecutorService worker) {
        this.activity = activity;
        this.worker = worker;
        prefs = activity.getSharedPreferences("settings", Activity.MODE_PRIVATE);
        notifications = activity.getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(MEDIA, activity.getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(PlaylistMatchService.CHANNEL, "歌单匹配", NotificationManager.IMPORTANCE_LOW));
    }

    void onLaunch() {
        if (Intent.ACTION_SEND.equals(activity.getIntent().getAction())) return;
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("askedNotifications", false)) {
            prefs.edit().putBoolean("askedNotifications", true).apply();
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 32);
        }
        long elapsed = System.currentTimeMillis() - prefs.getLong("lastCheck", 0);
        if (prefs.getBoolean("autoCheck", true) && elapsed >= TimeUnit.DAYS.toMillis(1)) check(false);
    }

    void show() {
        Ui ui = new Ui(activity);
        LinearLayout content = ui.column();
        ui.pad(content, 20, 8);
        content.addView(ui.text("通知与锁屏", 14, Ui.MUTED, true));
        content.addView(channel(ui, MEDIA, "播放控制"), Ui.FILL, Ui.WRAP);
        content.addView(channel(ui, PlaylistMatchService.CHANNEL, "歌单匹配"), Ui.FILL, Ui.WRAP);
        CheckBox automatic = new CheckBox(activity);
        automatic.setText("启动时检查新版（每天最多一次）");
        automatic.setTextColor(Ui.INK);
        automatic.setChecked(prefs.getBoolean("autoCheck", true));
        automatic.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean("autoCheck", checked).apply());
        content.addView(automatic);
        content.addView(ui.button("检查更新  ·  v" + BuildConfig.VERSION_NAME, Ui.WHITE, Ui.INK, () -> check(true)), Ui.FILL, Ui.WRAP);
        new AlertDialog.Builder(activity).setTitle("设置").setView(content).setPositiveButton("完成", null).show();
    }

    private android.view.View channel(Ui ui, String id, String label) {
        boolean enabled = notifications.areNotificationsEnabled() && notifications.getNotificationChannel(id).getImportance() > 0;
        return ui.button(label + (enabled ? "  ·  已开启  ›" : "  ·  去开启  ›"), enabled ? Ui.INK : Ui.RED, Ui.PAPER, () -> {
            Intent settings = new Intent(notifications.areNotificationsEnabled() ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    : Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, id);
            open(settings);
        });
    }

    private void open(Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException unavailable) {
            toast("没有可用的应用，请在系统设置或浏览器中打开");
        }
    }

    private void check(boolean manual) {
        if (checking) {
            if (manual) toast("正在检查更新");
            return;
        }
        checking = true;
        if (manual) toast("正在检查更新");
        prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
        worker.execute(() -> {
            try {
                ReleaseUpdate update = ReleaseUpdate.check(BuildConfig.VERSION_NAME);
                activity.runOnUiThread(() -> {
                    checking = false;
                    if (activity.isFinishing() || activity.isDestroyed() || (!manual && !activity.hasWindowFocus())) return;
                    if (update == null) {
                        if (manual) toast("已是最新版本");
                        return;
                    }
                    new AlertDialog.Builder(activity).setTitle("发现新版 v" + update.version())
                            .setMessage("从项目的 GitHub Release 下载安卓安装包，打开后选择“更新”。无需卸载，保留本机歌单和设置。")
                            .setNegativeButton("稍后", null).setPositiveButton("下载更新", (dialog, which) ->
                                    open(new Intent(Intent.ACTION_VIEW, Uri.parse(update.download())))).show();
                });
            } catch (IOException | JSONException failure) {
                activity.runOnUiThread(() -> {
                    checking = false;
                    if (manual && !activity.isDestroyed()) toast("暂时无法读取正式版，请检查 GitHub 连接");
                });
            }
        });
    }

    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
