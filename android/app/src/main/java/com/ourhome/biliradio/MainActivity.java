package com.ourhome.biliradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

@UnstableApi
public final class MainActivity extends Activity implements Player.Listener {
    private enum Tab {
        SEARCH("搜索"), QUEUE("队列"), LIKES("喜欢"), RECENT("最近"), CLOUD("B 站收藏");
        final String label;
        Tab(String label) { this.label = label; }
    }

    private static final class Browser {
        Tab tab = Tab.SEARCH;
        String input = "";
        String keyword = "";
        final List<BiliData.Video> search = new ArrayList<>();
        final List<BiliData.Video> favorites = new ArrayList<>();
        List<BiliData.Folder> folders = Collections.emptyList();
        BiliData.Folder folder;
        List<Track> parts;
        int searchPage, folderPage, returnPosition;
        boolean moreSearch, moreFavorites;

        void clearCloud() {
            folders = Collections.emptyList();
            folder = null;
            favorites.clear();
            folderPage = 0;
            moreFavorites = false;
            if (tab == Tab.CLOUD) parts = null;
        }
    }

    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Covers covers = new Covers();
    private final Button[] tabs = new Button[Tab.values().length];
    private Library library;
    private Browser browser;
    private Ui ui;
    private Button account, more;
    private EditText query;
    private LinearLayout heading, empty;
    private ListView list;
    private ScrollView message;
    private RadioAdapter adapter;
    private PlayerPanel panel;
    private PlaybackService service;
    private BiliData.User user;
    private boolean bound, loading, destroying;
    private int request, authRequest;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((PlaybackService.LocalBinder) binder).service();
            service.player.addListener(MainActivity.this);
            panel.bind(service);
            refreshLocal();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            panel.bind(null);
        }
    };

    private final Runnable clock = new Runnable() {
        @Override public void run() {
            panel.tick();
            main.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        library = new Library(this);
        browser = getLastNonConfigurationInstance() instanceof Browser retained ? retained : new Browser();
        LinearLayout root = ui.root();
        LinearLayout body = ui.column();
        ui.pad(body, 14, 6);
        root.addView(body, Ui.remaining());
        createHeader(body);
        heading = ui.row();
        ui.pad(heading, 4, 4);
        body.addView(heading);
        list = new ListView(this);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(ui.dp(6));
        list.setVerticalScrollBarEnabled(false);
        LinearLayout footer = ui.column();
        more = ui.button("加载更多", Ui.RED, Ui.BLUSH, this::nextPage);
        footer.addView(more, Ui.FILL, Ui.WRAP);
        list.addFooterView(footer, null, false);
        adapter = new RadioAdapter(ui, covers, library, this::options);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> open(position));
        body.addView(list, Ui.remaining());
        message = new ScrollView(this);
        empty = ui.column();
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.pad(empty, 10, 16);
        message.addView(empty);
        body.addView(message, Ui.remaining());
        panel = new PlayerPanel(this, ui, library, covers, () -> switchTo(Tab.QUEUE), this::refreshLocal);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(Ui.FILL, Ui.WRAP);
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                && getResources().getConfiguration().screenWidthDp >= 650) {
            root.setOrientation(LinearLayout.HORIZONTAL);
            body.setLayoutParams(new LinearLayout.LayoutParams(0, Ui.FILL, 1));
            panelParams.width = ui.dp(304);
            panelParams.gravity = Gravity.CENTER_VERTICAL;
        }
        panelParams.setMargins(ui.dp(10), 0, ui.dp(10), ui.dp(8));
        root.addView(panel.view, panelParams);
        query.setText(browser.input);
        render();
        if (state == null) acceptShare(getIntent());
        checkAccount(false);
    }

    private void createHeader(LinearLayout body) {
        LinearLayout brand = ui.row();
        ui.pad(brand, 2, 5);
        ImageView logo = new ImageView(this);
        logo.setBackground(ui.background(Ui.CORAL, 12));
        logo.setImageResource(R.drawable.radio);
        brand.addView(logo, ui.dp(37), ui.dp(37));
        TextView name = ui.text("Bilibili Radio", 22, Ui.INK, true);
        name.setAutoSizeTextTypeUniformWithConfiguration(13, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        ui.pad(name, 6, 0);
        brand.addView(name, Ui.stretch());
        brand.addView(ui.button("歌单", Ui.INK, Ui.PAPER, () -> openPlaylists(null)));
        account = ui.button("登录", Ui.RED, Ui.BLUSH, this::accountMenu);
        account.setMaxWidth(ui.dp(88));
        brand.addView(account);
        body.addView(brand);
        LinearLayout search = ui.row();
        search.setBackground(ui.background(Ui.WHITE, 18));
        ui.pad(search, 5, 4);
        query = new EditText(this);
        query.setBackground(null);
        query.setHint("搜索视频、BV 号或分享链接");
        query.setTextColor(Ui.INK);
        query.setHintTextColor(Ui.MUTED);
        query.setTextSize(15);
        query.setSingleLine(true);
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            submit();
            return true;
        });
        ui.pad(query, 10, 8);
        search.addView(query, Ui.stretch());
        search.addView(ui.button("搜索", Ui.WHITE, Ui.INK, this::submit));
        body.addView(search);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = ui.row();
        ui.pad(strip, 0, 6);
        for (Tab tab : Tab.values()) {
            Button button = ui.button(tab.label, Ui.MUTED, Ui.PAPER, () -> switchTo(tab));
            ui.pad(button, 11, 6);
            tabs[tab.ordinal()] = button;
            strip.addView(button);
        }
        scroll.addView(strip);
        body.addView(scroll);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        browser.input = query.getText().toString();
        return browser;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptShare(intent);
    }

    private void acceptShare(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction()) || !"text/plain".equals(intent.getType())) return;
        CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String text = shared == null ? null : shared.toString();
        if (text == null || text.isEmpty()) return;
        if (PlaylistImport.isShare(text)) {
            openPlaylists(text);
            return;
        }
        switchTo(Tab.SEARCH);
        query.setText(text.substring(0, Math.min(4096, text.length())));
        toast("已填入分享内容，点搜索打开");
    }

    private void openPlaylists(String shared) {
        dismissKeyboard();
        request++;
        if (loading) {
            loading = false;
            render();
        }
        startActivity(new Intent(this, PlaylistActivity.class).putExtra(Intent.EXTRA_TEXT, shared));
    }

    @Override
    protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, PlaybackService.class).setAction(PlaybackService.LOCAL), connection, BIND_AUTO_CREATE);
        main.post(clock);
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(clock);
        if (service != null) service.player.removeListener(this);
        if (bound) unbindService(connection);
        bound = false;
        service = null;
        panel.bind(null);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        destroying = true;
        main.removeCallbacksAndMessages(null);
        workers.shutdownNow();
        covers.close();
        super.onDestroy();
    }

    @Override
    public void onEvents(Player player, Player.Events events) {
        panel.refresh();
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) refreshLocal();
    }

    private void refreshLocal() {
        if (service == null) return;
        adapter.select(service.current(), service.current() == null ? -1 : service.player.getCurrentMediaItemIndex());
        if (!loading && browser.parts == null && browser.tab != Tab.SEARCH && browser.tab != Tab.CLOUD) render();
    }

    private void dismissKeyboard() {
        query.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(query.getWindowToken(), 0);
    }

    private void switchTo(Tab tab) {
        dismissKeyboard();
        request++;
        loading = false;
        browser.tab = tab;
        browser.parts = null;
        if (tab == Tab.CLOUD) {
            browser.clearCloud();
            if (user != null) {
                loadFolders();
                return;
            }
        }
        render();
        int start = tab == Tab.QUEUE && service != null ? service.player.getCurrentMediaItemIndex() : 0;
        list.setSelection(start);
    }

    @Override
    public void onBackPressed() {
        if (loading) {
            request++;
            loading = false;
            render();
        } else if (browser.parts != null) {
            browser.parts = null;
            render();
            list.setSelection(browser.returnPosition);
        } else if (browser.tab == Tab.CLOUD && browser.folder != null) {
            browser.folder = null;
            render();
        } else if (browser.tab != Tab.SEARCH) {
            switchTo(Tab.SEARCH);
        } else {
            super.onBackPressed();
        }
    }

    private void submit() {
        String text = query.getText().toString().trim();
        if (text.isEmpty()) {
            toast("请输入关键词或 BV 号");
            return;
        }
        if (PlaylistImport.isShare(text)) {
            openPlaylists(text);
            return;
        }
        switchTo(Tab.SEARCH);
        BiliData.VideoRef ref = BiliData.videoRef(text);
        String link = BiliData.shortLink(text);
        if (ref != null) {
            showVideo(ref);
        } else if (link != null) {
            load(() -> BiliApi.resolveShort(link), this::showVideo, this::submit);
        } else {
            browser.keyword = text;
            browser.search.clear();
            browser.searchPage = 0;
            browser.moreSearch = false;
            nextPage();
        }
    }

    private void showVideo(BiliData.VideoRef ref) {
        int previous = list.getFirstVisiblePosition();
        load(() -> BiliApi.parts(ref.bvid()), parts -> {
            browser.returnPosition = previous;
            browser.parts = parts;
            render();
            int start = 0;
            for (int index = 0; index < parts.size(); index++) {
                if (parts.get(index).part() == ref.page()) start = index;
            }
            list.setSelection(start);
            if ((parts.size() == 1 || ref.page() > 1) && service != null) {
                if (ref.page() > 1 && parts.get(start).part() != ref.page()) toast("该分 P 不存在，请从列表选择");
                else service.playTrack(parts.get(start));
            }
        }, () -> showVideo(ref));
    }

    private void nextPage() {
        if (loading) return;
        boolean cloud = browser.tab == Tab.CLOUD;
        if (cloud && browser.folder == null) return;
        int page = (cloud ? browser.folderPage : browser.searchPage) + 1;
        long folder = cloud ? browser.folder.id() : 0;
        String keyword = browser.keyword;
        int position = page == 1 ? 0 : adapter.getCount();
        load(() -> cloud ? BiliApi.favorites(folder, page) : BiliApi.search(keyword, page), result -> {
            if (cloud) {
                browser.favorites.addAll(result.videos());
                browser.folderPage = page;
                browser.moreFavorites = result.more();
            } else {
                browser.search.addAll(result.videos());
                browser.searchPage = page;
                browser.moreSearch = result.more();
            }
            render();
            list.setSelection(position);
        }, this::nextPage);
    }

    private void open(int position) {
        if (position >= adapter.getCount()) return;
        Object item = adapter.getItem(position);
        if (item instanceof BiliData.Video video) {
            showVideo(new BiliData.VideoRef(video.bvid(), 1));
        } else if (item instanceof BiliData.Folder folder) {
            browser.folder = folder;
            browser.favorites.clear();
            browser.folderPage = 0;
            browser.moreFavorites = false;
            nextPage();
        } else if (item instanceof Track track && service != null) {
            if (browser.tab == Tab.QUEUE) service.select(position);
            else service.playTrack(track);
        }
    }

    private void options(int position) {
        if (service == null || position >= adapter.getCount() || !(adapter.getItem(position) instanceof Track track)) return;
        boolean queue = browser.tab == Tab.QUEUE;
        String[] actions = {library.liked(track) ? "取消喜欢" : "加入我喜欢", queue ? "从队列移除" : "加入队列", "下一首播放"};
        new AlertDialog.Builder(this).setTitle(track.label()).setItems(actions, (dialog, which) -> {
            if (service == null) return;
            if (which == 0) {
                library.toggleLike(track);
                panel.refresh();
                refreshLocal();
            } else if (which == 1 && !queue) {
                add(Collections.singletonList(track));
            } else {
                service.editQueue(track, queue ? position : -1, which == 2);
            }
        }).show();
    }

    private void add(List<Track> tracks) {
        if (service == null) return;
        service.append(tracks);
        toast("已加入队列 · " + tracks.size() + " 首");
    }

    private <Result> void load(Callable<Result> task, Consumer<Result> success, Runnable retry) {
        int token = ++request;
        loading = true;
        render();
        workers.execute(() -> {
            try {
                Result value = task.call();
                main.post(() -> {
                    if (destroying || request != token) return;
                    loading = false;
                    success.accept(value);
                });
            } catch (Exception problem) {
                main.post(() -> {
                    if (destroying || request != token) return;
                    loading = false;
                    String hint = problem instanceof BiliApi.Failure ? problem.getMessage() : "请检查网络连接，稍后再试";
                    if (problem instanceof BiliApi.Failure failure && failure.code == -101) {
                        setAccount(null);
                        browser.clearCloud();
                        notice("需要登录", hint, "登录 B 站", this::login);
                    } else {
                        notice("暂时无法加载", hint, "重新加载", retry);
                        empty.addView(ui.button("返回列表", Ui.MUTED, Ui.PAPER, this::render));
                    }
                });
            }
        });
    }

    private void render() {
        for (Tab tab : Tab.values()) {
            boolean selected = browser.tab == tab;
            Button button = tabs[tab.ordinal()];
            button.setSelected(selected);
            button.setTextColor(selected ? Ui.WHITE : Ui.MUTED);
            button.setBackground(ui.ripple(selected ? Ui.INK : Ui.PAPER, 16));
        }
        heading.removeAllViews();
        if (loading) {
            notice("正在加载…", "", "取消", this::onBackPressed);
            empty.addView(new ProgressBar(this), 0, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
            return;
        }
        if (browser.parts != null) {
            backButton();
            tracks(browser.parts, browser.parts.size() > 1 ? "分 P" : "单曲");
            return;
        }
        switch (browser.tab) {
            case SEARCH -> {
                if (browser.keyword.isEmpty()) {
                    notice("想听点什么？", "输入关键词，或从 B 站分享视频到这里。\n不登录也能尝试播放公开视频。", null, null);
                    LinearLayout suggestions = ui.row();
                    for (String keyword : new String[]{"轻音乐", "白噪音", "古典乐"}) {
                        suggestions.addView(ui.button(keyword, Ui.RED, Ui.BLUSH, () -> {
                            query.setText(keyword);
                            submit();
                        }));
                    }
                    empty.addView(suggestions);
                } else {
                    title("“" + browser.keyword + "”");
                    showRows(browser.search, browser.moreSearch, "没有找到视频，换个关键词试试");
                }
            }
            case QUEUE -> {
                List<Track> tracks = service == null ? library.tracks(Library.QUEUE) : service.queue();
                title("播放队列 · " + tracks.size());
                if (!tracks.isEmpty()) {
                    heading.addView(ui.button("定位", Ui.MUTED, Ui.PAPER, () -> {
                        if (service != null) list.setSelection(service.player.getCurrentMediaItemIndex());
                    }));
                    heading.addView(ui.button("清空", Ui.RED, Ui.PAPER, this::confirmClear));
                }
                showRows(tracks, false, "队列还是空的，去搜索添加一首吧");
            }
            case LIKES -> tracks(library.tracks(Library.LIKES), "我喜欢");
            case RECENT -> tracks(library.tracks(Library.RECENT), "最近播放");
            case CLOUD -> {
                if (user == null) {
                    notice("听自己的 B 站收藏", "在本机官方网页登录，无需扫码。\n本地「喜欢」不会修改 B 站收藏。", "登录 B 站", this::accountMenu);
                } else if (browser.folder == null) {
                    title("我的收藏夹");
                    heading.addView(ui.button("刷新", Ui.RED, Ui.PAPER, this::loadFolders));
                    showRows(browser.folders, false, "暂无收藏夹");
                } else {
                    backButton();
                    title(browser.folder.title());
                    showRows(browser.favorites, browser.moreFavorites, "此页没有可播放的视频");
                }
            }
        }
    }

    private void title(String text) {
        heading.addView(ui.text(text, 17, Ui.INK, true), Ui.stretch());
    }

    private void backButton() {
        heading.addView(ui.button("‹ 返回", Ui.MUTED, Ui.PAPER, this::onBackPressed));
    }

    private void tracks(List<Track> tracks, String name) {
        title(name + " · " + tracks.size());
        if (!tracks.isEmpty()) {
            if (tracks.size() > 1) {
                heading.addView(ui.button("播放全部", Ui.RED, Ui.PAPER, () -> {
                    if (service != null) service.playAll(tracks, 0);
                }));
            }
            heading.addView(ui.button("+ 队列", Ui.RED, Ui.BLUSH, () -> add(tracks)));
        }
        showRows(tracks, false, name + "还是空的");
    }

    private void showRows(List<?> entries, boolean hasMore, String emptyText) {
        if (entries.isEmpty()) {
            notice(emptyText, "", hasMore ? "加载下一页" : "去搜索", hasMore ? this::nextPage : () -> switchTo(Tab.SEARCH));
            return;
        }
        list.setVisibility(View.VISIBLE);
        message.setVisibility(View.GONE);
        more.setVisibility(hasMore ? View.VISIBLE : View.GONE);
        adapter.show(entries, browser.tab == Tab.QUEUE);
    }

    private void notice(String title, String description, String action, Runnable callback) {
        list.setVisibility(View.GONE);
        message.setVisibility(View.VISIBLE);
        empty.removeAllViews();
        TextView label = ui.text(title, 20, Ui.INK, true);
        label.setMaxLines(3);
        label.setGravity(Gravity.CENTER);
        ui.pad(label, 0, 10);
        empty.addView(label);
        if (!description.isEmpty()) {
            TextView detail = ui.text(description, 14, Ui.MUTED, false);
            detail.setMaxLines(5);
            detail.setGravity(Gravity.CENTER);
            detail.setLineSpacing(ui.dp(4), 1f);
            ui.pad(detail, 0, 12);
            empty.addView(detail);
        }
        if (action != null) empty.addView(ui.button(action, Ui.WHITE, Ui.INK, callback));
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setTitle("停止播放并清空队列？").setMessage("保留喜欢、最近播放和每集进度。")
                .setNegativeButton("取消", null).setPositiveButton("清空", (dialog, which) -> {
                    if (service != null) service.clearQueue();
                }).show();
    }

    private void accountMenu() {
        if (user == null && !BiliApi.hasSession()) {
            login();
            return;
        }
        new AlertDialog.Builder(this).setTitle(user == null ? "登录状态待确认" : user.name())
                .setItems(new String[]{"重新检查登录", "重新登录", "退出本机账号"}, (dialog, which) -> {
                    if (which == 0) checkAccount(true);
                    else if (which == 1) login();
                    else confirmLogout();
                }).show();
    }

    private void login() {
        request++;
        authRequest++;
        loading = false;
        browser.clearCloud();
        startActivityForResult(new Intent(this, LoginActivity.class), 1);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1) {
            setAccount(null);
            render();
            checkAccount(resultCode == RESULT_OK);
        }
    }

    private void setAccount(BiliData.User value) {
        user = value;
        account.setText(value == null ? (BiliApi.hasSession() ? "检查登录" : "登录") : value.name());
    }

    private void checkAccount(boolean feedback) {
        int token = ++authRequest;
        if (!BiliApi.hasSession()) {
            setAccount(null);
            return;
        }
        account.setText("验证中…");
        workers.execute(() -> {
            try {
                BiliData.User verified = BiliApi.user();
                main.post(() -> {
                    if (destroying || token != authRequest) return;
                    setAccount(verified);
                    if (feedback) toast("已登录 · " + verified.name());
                    if (browser.tab == Tab.CLOUD && browser.parts == null) {
                        browser.clearCloud();
                        loadFolders();
                    }
                });
            } catch (Exception problem) {
                main.post(() -> {
                    if (destroying || token != authRequest) return;
                    setAccount(null);
                    browser.clearCloud();
                    if (browser.tab == Tab.CLOUD) render();
                    if (feedback) toast(problem instanceof BiliApi.Failure ? problem.getMessage() : "无法验证账号，请检查网络");
                });
            }
        });
    }

    private void loadFolders() {
        if (user == null) return;
        long mid = user.mid();
        load(() -> BiliApi.folders(mid), folders -> {
            browser.folders = folders;
            render();
            list.setSelection(0);
        }, this::loadFolders);
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this).setTitle("退出本机账号？")
                .setMessage("停止播放，清除本应用的网页登录数据。队列、喜欢、最近和进度仍留在此设备上。")
                .setNegativeButton("取消", null).setPositiveButton("退出", (dialog, which) -> {
                    authRequest++;
                    request++;
                    loading = false;
                    user = null;
                    account.setEnabled(false);
                    browser.clearCloud();
                    if (service != null) service.resetStreams(false);
                    WebStorage.getInstance().deleteAllData();
                    CookieManager cookies = CookieManager.getInstance();
                    cookies.removeAllCookies(removed -> {
                        cookies.flush();
                        if (destroying) return;
                        account.setEnabled(true);
                        setAccount(null);
                        render();
                        toast(BiliApi.hasSession() ? "未能清除登录，请重试" : "已退出本机账号");
                    });
                }).show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
