package com.ourhome.biliradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

@UnstableApi
public final class PlaylistActivity extends Activity {
    private enum Page { LIBRARY, IMPORT, PREVIEW, DETAIL, SEARCH, PARTS }
    private static final int PICK_FILE = 1;

    private static final class State {
        Page page = Page.LIBRARY;
        List<PlaylistStore.Summary> lists = Collections.emptyList();
        String draft = "", name = "", query = "", searched = "";
        PlaylistImport.Result preview;
        PlaylistStore.Summary selected;
        List<PlaylistMatcher.Entry> entries = Collections.emptyList();
        int detailScroll, songIndex, searchScroll, searchPage;
        boolean more;
        boolean autoMatch = true;
        boolean extending;
        long openPlaylist;
        final List<BiliData.Video> videos = new ArrayList<>();
        List<Track> parts = Collections.emptyList();
    }

    private record Line(String title, String subtitle, boolean matched) {}

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private PlaylistStore store;
    private PlaybackService service;
    private boolean bound;
    private Ui ui;
    private LinearLayout content;
    private State state;
    private EditText input;
    private ListView rows;
    private Future<?> job;
    private int generation;
    private PlaylistMatchService matcher;
    private boolean matcherBound;
    private TextView matchedCount, matchProgress;
    private Button matchButton;
    private LinearLayout playButtons;
    private int matched;
    private final PlaylistMatchService.Listener matchListener = this::matchChanged;

    private final ServiceConnection matchConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            matcher = ((PlaylistMatchService.LocalBinder) binder).service();
            matcher.subscribe(matchListener);
            updateMatching();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            matcher = null;
            updateMatching();
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((PlaybackService.LocalBinder) binder).service();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new Ui(this);
        content = ui.column();
        ui.pad(content, 14, 8);
        ui.root().addView(content, Ui.remaining());
        store = PlaylistStore.get(this);
        if (getLastNonConfigurationInstance() instanceof State retained) {
            state = retained;
        } else {
            state = new State();
            state.openPlaylist = getIntent().getLongExtra(PlaylistMatchService.PLAYLIST, 0);
            String shared = getIntent().getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null || (saved != null && saved.getBoolean("picking"))) {
                state.draft = shared == null ? "" : shared;
                state.page = Page.IMPORT;
            }
        }
    }

    @Override protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, PlaybackService.class).setAction(PlaybackService.LOCAL), connection, BIND_AUTO_CREATE);
        matcherBound = bindService(new Intent(this, PlaylistMatchService.class), matchConnection, BIND_AUTO_CREATE);
        if (job == null) resumePage();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("picking", state.page == Page.IMPORT);
        super.onSaveInstanceState(out);
    }

    @Override public Object onRetainNonConfigurationInstance() { return state; }

    @Override protected void onStop() {
        remember();
        cancel();
        if (matcher != null) matcher.unsubscribe(matchListener);
        if (matcherBound) unbindService(matchConnection);
        matcherBound = false;
        matcher = null;
        if (bound) unbindService(connection);
        bound = false;
        service = null;
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancel();
        disk.shutdownNow();
        network.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void remember() {
        if (input != null) {
            String value = input.getText().toString();
            if (state.page == Page.IMPORT) state.draft = value;
            if (state.page == Page.PREVIEW) state.name = value;
            if (state.page == Page.SEARCH) state.query = value;
        }
        if (rows != null) {
            if (state.page == Page.DETAIL) state.detailScroll = rows.getFirstVisiblePosition();
            if (state.page == Page.SEARCH) state.searchScroll = rows.getFirstVisiblePosition();
        }
    }

    private void cancel() {
        generation++;
        if (job != null) job.cancel(true);
        job = null;
    }

    private void resumePage() {
        if (state.page == Page.LIBRARY) library();
        else if (state.page == Page.DETAIL) detail(state.selected);
        else render();
    }

    @Override public void onBackPressed() {
        if (job != null) {
            cancel();
            render();
            return;
        }
        switch (state.page) {
            case LIBRARY -> finish();
            case IMPORT -> {
                if (state.extending) {
                    state.extending = false;
                    state.draft = "";
                    detail(state.selected);
                } else library();
            }
            case DETAIL -> library();
            case PREVIEW -> show(Page.IMPORT);
            case SEARCH -> show(Page.DETAIL);
            case PARTS -> show(Page.SEARCH);
        }
    }

    private void clear() {
        if (input != null) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        content.removeAllViews();
        rows = null;
        input = null;
    }

    private <Result> void task(ExecutorService executor, String label, Callable<Result> work, Consumer<Result> success) {
        remember();
        cancel();
        int token = generation;
        clear();
        LinearLayout loading = ui.column();
        loading.setGravity(Gravity.CENTER);
        loading.addView(new ProgressBar(this), ui.dp(42), ui.dp(42));
        TextView progress = note(label);
        progress.setGravity(Gravity.CENTER);
        progress.setMaxLines(5);
        loading.addView(progress);
        loading.addView(ui.button("取消", Ui.RED, Ui.BLUSH, this::onBackPressed));
        content.addView(loading, Ui.remaining());
        job = executor.submit(() -> {
            try {
                Result result = work.call();
                main.post(() -> {
                    if (token != generation) return;
                    job = null;
                    success.accept(result);
                });
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            } catch (Exception failure) {
                main.post(() -> {
                    if (token != generation) return;
                    job = null;
                    if (failure instanceof ConcurrentModificationException) {
                        toast("歌单已发生变化，请重新打开");
                        library();
                        return;
                    }
                    render();
                    String reason = failure instanceof IOException ? failure.getMessage() : "操作失败，请检查文件或设备可用空间";
                    new AlertDialog.Builder(this).setTitle("操作已停止").setMessage(reason)
                            .setPositiveButton("知道了", null).show();
                });
            }
        });
    }

    private void show(Page page) {
        state.page = page;
        render();
    }

    private void render() {
        clear();
        switch (state.page) {
            case LIBRARY -> showLibrary();
            case IMPORT -> showImport();
            case PREVIEW -> showPreview();
            case DETAIL -> showDetail();
            case SEARCH -> showSearch();
            case PARTS -> showParts();
        }
    }

    private LinearLayout header(String title) {
        LinearLayout bar = ui.row();
        bar.addView(ui.button("‹ 返回", Ui.MUTED, Ui.PAPER, this::onBackPressed));
        bar.addView(ui.text(title, 20, Ui.INK, true), Ui.stretch());
        content.addView(bar);
        return bar;
    }

    private TextView note(String text) {
        TextView label = ui.text(text, 14, Ui.MUTED, false);
        label.setMaxLines(Integer.MAX_VALUE);
        label.setEllipsize(null);
        label.setLineSpacing(ui.dp(3), 1f);
        ui.pad(label, 6, 10);
        return label;
    }

    private EditText field(String value, String hint, boolean multiline) {
        input = new EditText(this);
        input.setBackground(ui.background(Ui.WHITE, 14));
        input.setHint(hint);
        input.setTextColor(Ui.INK);
        input.setHintTextColor(Ui.MUTED);
        input.setTextSize(16);
        input.setSingleLine(!multiline);
        input.setSaveEnabled(false);
        if (multiline) {
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setMinLines(5);
            input.setMaxLines(9);
        }
        ui.pad(input, 12, 10);
        input.setText(value);
        return input;
    }

    private void list(int size, IntFunction<Line> line, IntConsumer click, View intro, View footer) {
        rows = new ListView(this);
        rows.setDivider(new ColorDrawable(Color.TRANSPARENT));
        rows.setDividerHeight(ui.dp(5));
        rows.setFastScrollEnabled(size > 60);
        if (intro != null) rows.addHeaderView(intro, null, false);
        if (footer != null) rows.addFooterView(footer, null, false);
        rows.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return size; }
            @Override public Object getItem(int index) { return line.apply(index); }
            @Override public long getItemId(int index) { return index; }
            @Override public View getView(int index, View recycled, ViewGroup parent) {
                LinearLayout row = (LinearLayout) recycled;
                if (row == null) {
                    row = ui.column();
                    row.setBackground(ui.background(Ui.WHITE, 14));
                    ui.pad(row, 14, 11);
                    TextView title = ui.text("", 16, Ui.INK, true);
                    title.setMaxLines(2);
                    row.addView(title);
                    TextView detail = ui.text("", 13, Ui.MUTED, false);
                    detail.setMaxLines(2);
                    detail.setPadding(0, ui.dp(4), 0, 0);
                    row.addView(detail);
                }
                Line value = line.apply(index);
                ((TextView) row.getChildAt(0)).setText(value.title);
                TextView subtitle = (TextView) row.getChildAt(1);
                subtitle.setText(value.subtitle);
                subtitle.setTextColor(value.matched ? Ui.RED : Ui.MUTED);
                return row;
            }
        });
        rows.setOnItemClickListener((parent, view, position, id) -> {
            int index = position - (intro == null ? 0 : 1);
            if (index >= 0 && index < size) click.accept(index);
        });
        content.addView(rows, Ui.remaining());
    }

    private void library() {
        task(disk, "读取本地歌单…", store::lists, lists -> {
            state.lists = lists;
            state.extending = false;
            long open = state.openPlaylist;
            state.openPlaylist = 0;
            if (open > 0) {
                for (PlaylistStore.Summary playlist : lists) {
                    if (playlist.id() == open) {
                        detail(playlist);
                        return;
                    }
                }
            }
            state.preview = null;
            state.entries = Collections.emptyList();
            state.videos.clear();
            state.parts = Collections.emptyList();
            show(Page.LIBRARY);
        });
    }

    private void showLibrary() {
        header("本地歌单").addView(ui.button("＋ 导入", Ui.WHITE, Ui.INK, () -> show(Page.IMPORT)));
        String text = state.lists.isEmpty() ? "从酷狗概念版、酷狗音乐或网易云音乐迁移歌单。\n可粘贴公开分享、逐行歌单，或选择本地文件。" : "仅保存在本机 · 点歌单管理和匹配曲目";
        list(state.lists.size(), index -> {
            PlaylistStore.Summary playlist = state.lists.get(index);
            String progress = matcher == null ? "" : matcher.progress(playlist.id());
            return new Line(playlist.name(), progress.isEmpty() ? "已匹配 " + playlist.matched() + " / " + playlist.count() + " 首" : progress, false);
        }, index -> {
            state.detailScroll = 0;
            detail(state.lists.get(index));
        }, note(text), null);
    }

    private void showImport() {
        header(state.extending ? "补全歌单" : "导入歌单");
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = ui.column();
        scroll.addView(form);
        form.addView(note(state.extending ? "重新粘贴原歌单分享，或选择完整清单。核对开头的 " + state.entries.size() + " 首后，只追加缺少的部分，保留已选版本。"
                : "粘贴酷狗概念版、酷狗音乐或网易云音乐的公开歌单分享，或每行输入一首歌。只迁移歌名和歌手，不需要其他平台的账号或密码。"));
        form.addView(field(state.draft, "公开歌单链接，或：\n歌手 - 歌名\n歌手 - 歌名", true));
        form.addView(note("确认导入后默认自动匹配整单，可在预览时关闭。不会自动播放。"));
        form.addView(ui.button("读取并预览", Ui.WHITE, Ui.INK, () -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) input.setError("请先粘贴或输入歌单");
            else task(network, "正在读取歌单…", () -> PlaylistImport.read(text), this::preview);
        }), Ui.FILL, Ui.WRAP);
        form.addView(ui.button("选择文件 · TXT / CSV / JSON", Ui.RED, Ui.PAPER, this::pickFile), Ui.FILL, Ui.WRAP);
        content.addView(scroll, Ui.remaining());
    }

    private void pickFile() {
        remember();
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(pick, PICK_FILE);
        } catch (ActivityNotFoundException missing) {
            toast("系统文件选择器不可用，请改用粘贴导入");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_FILE || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            toast("请选择系统文件选择器中的文件");
            return;
        }
        task(network, "读取所选文件…", () -> {
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IOException("无法打开所选文件");
                return PlaylistImport.readFile(stream);
            }
        }, this::preview);
    }

    private void preview(PlaylistImport.Result result) {
        if (result.songs().isEmpty()) {
            render();
            new AlertDialog.Builder(this).setTitle("没有可导入的曲目").setMessage(result.warning())
                    .setPositiveButton("返回", null).show();
            return;
        }
        if (state.extending) {
            List<PlaylistImport.Song> additions = PlaylistMatcher.additions(state.entries, result.songs());
            if (additions.isEmpty()) {
                render();
                new AlertDialog.Builder(this).setTitle("没有可安全追加的歌曲")
                        .setMessage("新清单没有更多歌曲，或开头与原歌单的曲名、歌手、顺序不一致。原歌单未改动，可改用完整清单另建歌单。")
                        .setPositiveButton("知道了", null).show();
                return;
            }
            result = new PlaylistImport.Result(state.selected.name(), additions, result.warning());
        }
        state.preview = result;
        state.autoMatch = true;
        state.name = result.name().trim().isEmpty() ? "新歌单" : result.name();
        show(Page.PREVIEW);
    }

    private void showPreview() {
        PlaylistImport.Result preview = state.preview;
        header((state.extending ? "新增 · " : "预览 · ") + preview.songs().size() + " 首");
        content.addView(field(state.name, "输入歌单名称", false));
        input.setEnabled(!state.extending);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        TextView warning = note(preview.warning().isEmpty() ? "按原顺序保存，重复曲目也会保留。" : preview.warning());
        if (!preview.warning().isEmpty()) warning.setTextColor(Ui.RED);
        list(preview.songs().size(), index -> {
            PlaylistImport.Song song = preview.songs().get(index);
            return new Line((index + 1) + ".  " + song.title(), artist(song), false);
        }, index -> {}, warning, null);
        CheckBox automatic = new CheckBox(this);
        automatic.setText("自动匹配整单 · 用歌名和歌手搜索 B 站，取首条可用结果（多 P 取第一集）");
        automatic.setTextColor(Ui.INK);
        automatic.setChecked(state.autoMatch);
        automatic.setOnCheckedChangeListener((button, checked) -> state.autoMatch = checked);
        content.addView(automatic, Ui.FILL, Ui.WRAP);
        content.addView(ui.button(state.extending ? "确认补全歌单" : "确认创建本地歌单", Ui.WHITE, Ui.INK, () -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("请填写歌单名称");
                return;
            }
            PlaylistStore.Summary existing = state.extending ? state.selected : null;
            task(disk, "正在保存…", () -> store.saveList(name, preview.songs(), existing), created -> {
                state.draft = "";
                state.extending = false;
                state.preview = null;
                state.page = Page.DETAIL;
                state.selected = created;
                state.entries = Collections.emptyList();
                state.detailScroll = 0;
                if (state.autoMatch) startMatching(created.id());
                detail(created);
            });
        }), Ui.FILL, Ui.WRAP);
    }

    private static String artist(PlaylistImport.Song song) {
        return song.artist().isEmpty() ? "未知歌手" : song.artist();
    }

    private void detail(PlaylistStore.Summary selected) {
        task(disk, "读取曲目…", () -> store.entries(selected.id()), entries -> {
            state.selected = selected;
            state.entries = entries;
            show(Page.DETAIL);
        });
    }

    private void showDetail() {
        header(state.selected.name()).addView(ui.button("删除", Ui.RED, Ui.PAPER, this::delete));
        matched = PlaylistMatcher.playable(state.entries).size();
        LinearLayout actions = ui.row();
        matchedCount = ui.text("", 14, Ui.MUTED, true);
        actions.addView(matchedCount, Ui.stretch());
        actions.addView(ui.button("补全", Ui.MUTED, Ui.PAPER, () -> {
            if (matcher != null && matcher.matching(state.selected.id())) {
                toast("请先暂停匹配再补全歌单");
                return;
            }
            remember();
            state.draft = "";
            state.extending = true;
            show(Page.IMPORT);
        }));
        matchButton = ui.button("全部匹配", Ui.RED, Ui.BLUSH, () -> {
            long id = state.selected.id();
            if (matcher != null && matcher.matching(id)) matcher.pause(id);
            else startMatching(id);
        });
        actions.addView(matchButton);
        content.addView(actions);
        matchProgress = ui.text("", 14, Ui.RED, false);
        content.addView(matchProgress);
        list(state.entries.size(), index -> {
            PlaylistMatcher.Entry entry = state.entries.get(index);
            Track track = entry.track();
            String status = track != null ? "已匹配 · " + track.label()
                    : entry.attempts() == 0 ? "待匹配" : "未找到 · 点此手选";
            return new Line((index + 1) + ".  " + entry.song().title(), artist(entry.song()) + "  /  " + status, track != null);
        }, this::songActions, note("整单匹配取 B 站首条可用结果，不改已选版本。点歌曲可播放或换版本。"), null);
        rows.setSelection(state.detailScroll);
        playButtons = ui.row();
        playButtons.addView(ui.button("播放已匹配", Ui.WHITE, Ui.INK, () -> enqueue(PlaylistMatcher.playable(state.entries), true)), Ui.stretch());
        playButtons.addView(ui.button("＋ 追加到队列", Ui.RED, Ui.BLUSH, () -> enqueue(PlaylistMatcher.playable(state.entries), false)), Ui.stretch());
        content.addView(playButtons);
        updateMatching();
    }

    private void enqueue(List<Track> tracks, boolean play) {
        if (service == null) {
            toast("播放器尚未就绪，请稍后再试");
            return;
        }
        int start = service.player.getMediaItemCount();
        if (!play && (start == 0 || service.player.getPlaybackState() == Player.STATE_ENDED)) service.player.pause();
        service.append(tracks);
        if (play) {
            service.select(start);
            finish();
        } else {
            toast("已追加 " + tracks.size() + " 首，保留原队列");
        }
    }

    private void delete() {
        long id = state.selected.id();
        new AlertDialog.Builder(this).setTitle("删除本地歌单？")
                .setMessage("将删除「" + state.selected.name() + "」和匹配记录。不会清空队列，也不会修改原平台歌单。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    if (matcher != null) matcher.pause(id);
                    task(disk, "删除歌单…", () -> {
                        store.delete(id);
                        return store.lists();
                    }, lists -> {
                        state.lists = lists;
                        state.entries = Collections.emptyList();
                        show(Page.LIBRARY);
                    });
                }).show();
    }

    private void startMatching(long id) {
        try {
            startForegroundService(new Intent(this, PlaylistMatchService.class).putExtra(PlaylistMatchService.PLAYLIST, id));
        } catch (IllegalStateException | SecurityException unavailable) {
            toast("系统暂不允许后台匹配，请回到歌单稍后再试");
        }
    }

    private void updateMatching() {
        if (job != null || rows == null) return;
        if (state.page == Page.LIBRARY) rows.invalidateViews();
        if (state.page != Page.DETAIL) return;
        String progress = matcher == null ? "" : matcher.progress(state.selected.id());
        matchedCount.setText(getString(R.string.playlist_matched, matched, state.entries.size()));
        matchButton.setText(progress.isEmpty() ? (matched == 0 ? "全部匹配" : "匹配剩余") : "暂停匹配");
        matchButton.setVisibility(!progress.isEmpty() || matched < state.entries.size() ? View.VISIBLE : View.GONE);
        matchProgress.setText(progress);
        matchProgress.setVisibility(progress.isEmpty() ? View.GONE : View.VISIBLE);
        playButtons.setVisibility(matched == 0 ? View.GONE : View.VISIBLE);
    }

    private void matchChanged(long id, PlaylistMatcher.Entry entry, String message) {
        if (state.page == Page.LIBRARY) {
            if (job == null && !message.isEmpty()) library();
            else updateMatching();
            return;
        }
        if (state.selected == null || state.selected.id() != id) return;
        if (entry != null && entry.position() < state.entries.size()) {
            PlaylistMatcher.Entry previous = state.entries.get(entry.position());
            if (previous.attempts() < entry.attempts()) {
                state.entries.set(entry.position(), entry);
                if (entry.track() != null) matched++;
                if (state.page == Page.DETAIL && rows != null) rows.invalidateViews();
            }
        }
        if (state.page == Page.DETAIL && !message.isEmpty()) {
            toast(message);
            if (job == null) detail(state.selected);
        } else updateMatching();
    }

    private void songActions(int index) {
        remember();
        state.songIndex = index;
        PlaylistMatcher.Entry entry = state.entries.get(index);
        Track track = entry.track();
        if (track == null) {
            if (matcher != null && matcher.matching(state.selected.id())) {
                toast("正在自动匹配，暂停后可手选版本");
                return;
            }
            chooseVersion();
            return;
        }
        new AlertDialog.Builder(this).setTitle(entry.song().query() + "\n" + track.label())
                .setItems(new String[]{"播放此曲", "追加到队列", "重新搜索 / 换版本", "解除匹配"}, (dialog, which) -> {
                    if (which == 2) chooseVersion();
                    else if (which == 3) saveChoice(null);
                    else enqueue(Collections.singletonList(track), which == 0);
                }).show();
    }

    private void chooseVersion() {
        state.query = state.entries.get(state.songIndex).song().query();
        state.searched = "";
        state.videos.clear();
        state.searchScroll = 0;
        state.more = false;
        show(Page.SEARCH);
        search(false);
    }

    private void showSearch() {
        header("在 B 站选版本");
        LinearLayout search = ui.row();
        search.addView(field(state.query, "歌名或歌手", false), Ui.stretch());
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            search(false);
            return true;
        });
        search.addView(ui.button("搜索", Ui.WHITE, Ui.INK, () -> search(false)));
        content.addView(search);
        String original = state.entries.get(state.songIndex).song().query();
        String help = state.videos.isEmpty() && !state.searched.isEmpty() ? "没有找到视频，可修改关键词。" : "点视频查看分 P，不会自动播放。";
        View footer = state.more ? ui.button("加载更多", Ui.RED, Ui.BLUSH, () -> search(true)) : null;
        list(state.videos.size(), index -> {
            BiliData.Video video = state.videos.get(index);
            return new Line(video.title(), video.duration() + "  ·  " + video.owner() + "  ·  " + video.bvid(), false);
        }, index -> {
            String bvid = state.videos.get(index).bvid();
            task(network, "正在读取分 P…", () -> BiliApi.parts(bvid), parts -> {
                state.parts = parts;
                show(Page.PARTS);
            });
        }, note("原曲：" + original + "\n" + help), footer);
        rows.setSelection(state.searchScroll);
    }

    private void search(boolean more) {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            input.setError("请输入搜索关键词");
            return;
        }
        int page = more && text.equals(state.searched) ? state.searchPage + 1 : 1;
        task(network, "正在搜索 B 站…", () -> BiliApi.search(text, page), result -> {
            state.searched = text;
            state.searchPage = page;
            state.more = result.more();
            if (page == 1) state.videos.clear();
            state.searchScroll = page == 1 ? 0 : state.videos.size() + 1;
            state.videos.addAll(result.videos());
            render();
        });
    }

    private void showParts() {
        header("选择曲目");
        String original = state.entries.get(state.songIndex).song().query();
        list(state.parts.size(), index -> {
            Track track = state.parts.get(index);
            return new Line(track.label(), Track.time(track.duration()) + "  ·  " + track.owner() + "  ·  " + track.bvid(), false);
        }, index -> {
            Track track = state.parts.get(index);
            new AlertDialog.Builder(this).setTitle("使用这个版本？")
                    .setMessage("原曲：" + original + "\n\nB 站：" + track.label() + "\n" + track.owner() + " · " + Track.time(track.duration()))
                    .setNegativeButton("再看看", null).setPositiveButton("确认匹配", (dialog, which) -> saveChoice(track)).show();
        }, note("为「" + original + "」选择一个版本，原曲名和歌手会保留。"), null);
    }

    private void saveChoice(Track track) {
        long id = state.selected.id();
        PlaylistMatcher.Entry updated = state.entries.get(state.songIndex).withTrack(track);
        task(disk, "保存选择…", () -> {
            store.save(id, updated);
            return updated;
        }, saved -> {
            state.entries.set(saved.position(), saved);
            state.parts = Collections.emptyList();
            state.videos.clear();
            show(Page.DETAIL);
            toast(track == null ? "已解除匹配" : "已保存版本");
        });
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
