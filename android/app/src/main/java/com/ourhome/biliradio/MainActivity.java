package com.ourhome.biliradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

@UnstableApi
public final class MainActivity extends Activity implements Player.Listener {
    private enum Tab {
        SEARCH("首页"), UPS("UP 主"), QUEUE("队列"), LIKES("喜欢"), RECENT("最近"), CLOUD("B 站收藏");
        final String label;
        Tab(String label) { this.label = label; }
    }

    private static final class Browser {
        Tab tab = Tab.SEARCH;
        String input = "";
        String keyword = "";
        String creatorInput = "", creatorKeyword = "";
        final List<UpProfile> creators = new ArrayList<>();
        int creatorPage;
        boolean moreCreators;
        UpPage up;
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
            if (tab == Tab.CLOUD && up == null) parts = null;
        }
    }

    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private RadioSettings settings;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Covers covers = new Covers();
    private final Button[] tabs = new Button[Tab.values().length];
    private Library library;
    private Browser browser;
    private Ui ui;
    private Button account, more;
    private EditText query;
    private LinearLayout header, heading, intro, empty;
    private HorizontalScrollView tabRail;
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
        settings = new RadioSettings(this, workers);
        library = new Library(this);
        browser = getLastNonConfigurationInstance() instanceof Browser retained ? retained : new Browser();
        LinearLayout root = ui.root();
        LinearLayout body = ui.column();
        ui.pad(body, 14, 5);
        root.addView(body, Ui.remaining());
        header = ui.column();
        createHeader(header);
        body.addView(header);
        heading = ui.row();
        ui.pad(heading, 2, 3);
        body.addView(heading);
        intro = ui.column();
        body.addView(intro);
        list = new ListView(this);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(ui.dp(6));
        list.setVerticalScrollBarEnabled(false);
        LinearLayout footer = ui.column();
        more = ui.button("加载更多", Ui.RED, Ui.BLUSH, this::nextPage);
        footer.addView(more, Ui.FILL, Ui.WRAP);
        list.addFooterView(footer, null, false);
        adapter = new RadioAdapter(ui, covers, library, this::options);
        adapter.setOwnerAction(this::openOwner);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> open(position));
        body.addView(list, Ui.remaining());
        message = new ScrollView(this);
        empty = ui.column();
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        message.setVerticalScrollBarEnabled(false);
        message.addView(empty);
        body.addView(message, Ui.remaining());
        panel = new PlayerPanel(this, ui, library, covers, () -> switchTo(Tab.QUEUE), this::refreshLocal);
        panel.setOwnerAction(this::openOwner);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(Ui.FILL, Ui.WRAP);
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                && getResources().getConfiguration().screenWidthDp >= 540) {
            root.setOrientation(LinearLayout.HORIZONTAL);
            body.setLayoutParams(new LinearLayout.LayoutParams(0, Ui.FILL, 1));
            panelParams.width = ui.dp(Math.min(320, getResources().getConfiguration().screenWidthDp / 2 - 22));
            panelParams.gravity = Gravity.CENTER_VERTICAL;
        }
        panelParams.setMargins(ui.dp(10), 0, ui.dp(10), ui.dp(8));
        root.addView(panel.view, panelParams);
        query.setText(browser.tab == Tab.UPS ? browser.creatorInput : browser.input);
        render();
        if (browser.up != null && browser.parts == null && browser.up.page == 0 && browser.up.error.isEmpty()) nextPage();
        if (state == null) acceptShare(getIntent());
        checkAccount(false);
        if (state == null) settings.onLaunch();
    }

    private void createHeader(LinearLayout body) {
        LinearLayout brand = ui.row();
        ui.pad(brand, 2, 5);
        ImageView logo = new ImageView(this);
        logo.setBackground(ui.gradient(Ui.CORAL, 0xfff44d86, 12));
        logo.setImageResource(R.drawable.radio);
        brand.addView(logo, ui.dp(37), ui.dp(37));
        TextView name = ui.text("Bilibili Radio", 22, Ui.INK, true);
        name.setAutoSizeTextTypeUniformWithConfiguration(13, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        ui.pad(name, 6, 0);
        brand.addView(name, Ui.stretch());
        Button playlists = ui.button("歌单", Ui.INK, Ui.PAPER, () -> openPlaylists(null));
        ui.pad(playlists, 9, 4);
        brand.addView(playlists);
        account = ui.button("登录", Ui.RED, Ui.BLUSH, this::accountMenu);
        account.setMaxWidth(ui.dp(getResources().getConfiguration().screenWidthDp < 360 ? 60 : 78));
        ui.pad(account, 10, 4);
        brand.addView(account);
        ImageView preferences = new ImageView(this);
        preferences.setImageResource(R.drawable.settings);
        preferences.setContentDescription("设置");
        preferences.setBackground(ui.ripple(Ui.PAPER, 20));
        ui.pad(preferences, 10, 10);
        preferences.setOnClickListener(view -> settings.show());
        brand.addView(preferences, ui.dp(42), ui.dp(42));
        body.addView(brand);
        LinearLayout search = ui.row();
        search.setBackground(ui.background(Ui.WHITE, 22));
        search.setElevation(ui.dp(1));
        ui.pad(search, 5, 4);
        query = new EditText(this);
        query.setBackground(null);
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
        LinearLayout strip = ui.row();
        ui.pad(strip, 0, 6);
        for (Tab tab : Tab.values()) {
            Button button = ui.button(tab.label, Ui.MUTED, Ui.PAPER, () -> {
                if (tab == Tab.SEARCH) browser.keyword = "";
                if (tab == Tab.UPS) browser.creatorKeyword = "";
                switchTo(tab);
            });
            ui.pad(button, 10, 5);
            button.setMinHeight(ui.dp(38));
            button.setMinimumHeight(ui.dp(38));
            tabs[tab.ordinal()] = button;
            strip.addView(button);
        }
        tabRail = ui.rail(strip);
        body.addView(tabRail);
    }

    private void saveInput() {
        if (browser.tab == Tab.UPS) browser.creatorInput = query.getText().toString();
        else browser.input = query.getText().toString();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        saveInput();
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
        if (player.isPlaying() && events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)
                && !loading && browser.tab == Tab.SEARCH && browser.keyword.isEmpty() && browser.up == null && browser.parts == null) {
            int position = message.getScrollY();
            home();
            message.scrollTo(0, position);
        }
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) refreshLocal();
    }

    private void refreshLocal() {
        if (service == null) return;
        adapter.select(service.current(), service.current() == null ? -1 : service.player.getCurrentMediaItemIndex());
        if (!loading && browser.parts == null && browser.up == null && (browser.tab == Tab.QUEUE
                || browser.tab == Tab.LIKES || browser.tab == Tab.RECENT)) render();
    }

    private void dismissKeyboard() {
        query.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(query.getWindowToken(), 0);
    }

    private void focusSearch() {
        query.requestFocus();
        query.selectAll();
        getSystemService(InputMethodManager.class).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
    }

    private void home() {
        list.setVisibility(View.GONE);
        message.setVisibility(View.VISIBLE);
        message.scrollTo(0, 0);
        empty.removeAllViews();
        ui.pad(empty, 0, 2);
        HomePanel home = new HomePanel(ui, covers, library);
        home.show(empty, () -> openPlaylists(""), () -> {
            browser.creatorKeyword = "";
            switchTo(Tab.UPS);
        }, () -> switchTo(Tab.RECENT), track -> {
            if (service != null) service.playTrack(track);
        }, keyword -> {
            query.setText(keyword);
            submit();
        });
    }

    private void switchTo(Tab tab) {
        dismissKeyboard();
        request++;
        loading = false;
        if ((browser.tab == Tab.UPS) != (tab == Tab.UPS)) {
            saveInput();
            query.setText(tab == Tab.UPS ? browser.creatorInput : browser.input);
        }
        browser.tab = tab;
        browser.parts = null;
        browser.up = null;
        Button selected = tabs[tab.ordinal()];
        tabRail.post(() -> tabRail.smoothScrollTo(Math.max(0, selected.getLeft() - tabRail.getWidth() / 3), 0));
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
        } else if (browser.up != null) {
            UpPage previous = browser.up;
            browser.up = null;
            browser.parts = previous.originParts;
            browser.returnPosition = previous.originReturn;
            render();
            list.setSelection(previous.originPosition);
        } else if (browser.tab == Tab.UPS && !browser.creatorKeyword.isEmpty()) {
            browser.creatorKeyword = "";
            switchTo(Tab.UPS);
        } else if (browser.tab == Tab.CLOUD && browser.folder != null) {
            browser.folder = null;
            render();
        } else if (browser.tab != Tab.SEARCH) {
            switchTo(Tab.SEARCH);
        } else if (!browser.keyword.isEmpty()) {
            browser.keyword = "";
            switchTo(Tab.SEARCH);
        } else {
            super.onBackPressed();
        }
    }

    private void submit() {
        String text = query.getText().toString().trim();
        if (text.isEmpty()) {
            toast(browser.tab == Tab.UPS ? "请输入 UP 主昵称或 UID" : "请输入关键词或 BV 号");
            return;
        }
        if (PlaylistImport.isShare(text)) {
            openPlaylists(text);
            return;
        }
        BiliData.VideoRef ref = BiliData.videoRef(text);
        String link = BiliData.shortLink(text);
        long mid = UpProfile.reference(text, browser.tab == Tab.UPS);
        if (mid > 0 && ref == null) {
            openProfile(new UpProfile(mid, ""));
            return;
        }
        if (browser.tab == Tab.UPS && ref == null && link == null) {
            searchCreators(text);
            return;
        }
        switchTo(Tab.SEARCH);
        query.setText(text);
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
        int top = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        load(() -> BiliApi.parts(ref.bvid()), parts -> {
            if (browser.up != null && parts.size() == 1 && service != null) {
                render();
                list.setSelectionFromTop(previous, top);
                service.playTrack(parts.get(0));
                return;
            }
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

    private void searchCreators(String keyword) {
        switchTo(Tab.UPS);
        query.setText(keyword);
        browser.creatorKeyword = keyword;
        browser.creators.clear();
        browser.creatorPage = 0;
        browser.moreCreators = false;
        nextPage();
    }

    private void openOwner(int position) {
        if (position >= adapter.getCount()) return;
        Object entry = adapter.getItem(position);
        if (entry instanceof Track track) openOwner(track);
        else if (entry instanceof BiliData.Video video) openOwner(video.ownerMid(), video.owner(), video.bvid());
    }

    private void openOwner(Track track) {
        openOwner(track.ownerMid(), track.owner(), track.bvid());
    }

    private void openOwner(long mid, String name, String bvid) {
        if (mid > 0) {
            openProfile(new UpProfile(mid, name));
            return;
        }
        load(() -> BiliApi.parts(bvid).get(0), track -> {
            if (track.ownerMid() > 0) openProfile(new UpProfile(track.ownerMid(), track.owner()));
            else {
                render();
                toast("视频没有提供 UP 主 UID");
            }
        }, () -> openOwner(mid, name, bvid));
    }

    private void openProfile(UpProfile profile) {
        dismissKeyboard();
        request++;
        loading = false;
        UpPage old = browser.up;
        if (old != null && old.profile.mid() == profile.mid()) {
            if (browser.parts != null) onBackPressed();
            else {
                render();
                list.setSelection(0);
            }
            return;
        }
        UpPage page = old == null ? new UpPage(profile, browser.parts, list.getFirstVisiblePosition(), browser.returnPosition)
                : new UpPage(profile, old.originParts, old.originPosition, old.originReturn);
        browser.parts = null;
        browser.up = page;
        if (!BiliApi.hasSession()) {
            if (profile.name().isEmpty()) {
                load(() -> BiliApi.profile(profile.mid()), detail -> {
                    if (detail != null) page.profile = detail;
                    page.switchSource();
                    loadPosts(page);
                }, this::nextPage, message -> {
                    page.error = message;
                    render();
                });
                return;
            }
            page.switchSource();
        }
        workers.execute(() -> {
            try {
                UpProfile detail = BiliApi.profile(profile.mid());
                if (detail == null) return;
                main.post(() -> {
                    if (destroying || browser.up != page) return;
                    page.profile = detail;
                    if (browser.parts == null && !loading) profileIntro(page);
                });
            } catch (java.io.IOException ignored) {
                return;
            }
        });
        loadPosts(page);
    }

    private void loadPosts(UpPage page) {
        long mid = page.profile.mid();
        String offset = page.offset;
        String searchName = page.searchName;
        int number = page.page + 1;
        int start = page.visible().size();
        load(() -> {
            if (searchName.isEmpty()) return BiliApi.posts(mid, offset);
            BiliData.Page results = BiliApi.search(searchName, number);
            return new UpProfile.Posts(results.videos(), "", results.more());
        }, posts -> {
            page.append(posts);
            render();
            int count = adapter.getCount();
            if (count > 0) list.setSelection(Math.min(start, count - 1));
        }, this::nextPage, message -> {
            page.error = message;
            render();
            if (!page.videos.isEmpty()) toast(message);
        });
    }

    private void officialSpace(long mid) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://space.bilibili.com/" + mid)));
        } catch (ActivityNotFoundException unavailable) {
            toast("没有可用的浏览器或 B 站客户端");
        }
    }

    private void filterPosts(UpPage page) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("标题或 BV 号");
        input.setText(page.filter);
        input.selectAll();
        LinearLayout form = ui.column();
        ui.pad(form, 20, 6);
        form.addView(input);
        new AlertDialog.Builder(this).setTitle("筛选已加载的 " + page.videos.size() + " 条投稿").setView(form)
                .setNegativeButton("取消", null).setNeutralButton("清除", (dialog, which) -> {
                    page.filter = "";
                    render();
                    list.setSelection(0);
                }).setPositiveButton("筛选", (dialog, which) -> {
                    page.filter = input.getText().toString().trim();
                    render();
                    list.setSelection(0);
                }).show();
    }

    private void profileIntro(UpPage page) {
        intro.removeAllViews();
        UpProfile profile = page.profile;
        LinearLayout card = ui.column();
        card.setBackground(ui.gradient(0xffffe5ef, 0xffeceaff, 20));
        ui.pad(card, 13, 12);
        LinearLayout identity = ui.row();
        ImageView avatar = ui.artwork(32);
        covers.bind(avatar, profile.face());
        identity.addView(avatar, ui.dp(52), ui.dp(52));
        LinearLayout labels = ui.column();
        ui.pad(labels, 10, 0);
        labels.addView(ui.text(profile.label(), 18, Ui.INK, true));
        labels.addView(ui.text("UID " + profile.mid(), 12, Ui.MUTED, false));
        identity.addView(labels, Ui.stretch());
        boolean saved = library.savedCreator(profile.mid());
        Button bookmark = ui.button(saved ? "已收藏" : "＋ 收藏", saved ? Ui.RED : Ui.WHITE, saved ? Ui.WHITE : Ui.INK, () -> {
            library.saveCreator(page.profile, !saved);
            profileIntro(page);
            toast(saved ? "已从本机常用 UP 主移除" : "已加入本机常用 UP 主");
        });
        ui.pad(bookmark, 10, 4);
        identity.addView(bookmark);
        card.addView(identity);
        boolean compact = getResources().getConfiguration().screenHeightDp < 540;
        if (!compact && (profile.fans() >= 0 || profile.archives() >= 0)) {
            TextView stats = ui.text(profile.totals(), 13, Ui.INK, true);
            stats.setPadding(0, ui.dp(8), 0, 0);
            card.addView(stats);
        }
        if (!profile.sign().trim().isEmpty() && !compact) {
            TextView sign = ui.text(profile.sign().trim(), 13, Ui.MUTED, false);
            sign.setPadding(0, ui.dp(4), 0, 0);
            sign.setOnClickListener(view -> new AlertDialog.Builder(this).setTitle(profile.label()).setMessage(profile.sign())
                    .setPositiveButton("知道了", null).show());
            card.addView(sign);
        }
        intro.addView(card);
        LinearLayout tools = ui.row();
        boolean feed = page.searchName.isEmpty();
        String source = feed ? "视频动态" : "同 UID 搜索";
        String caption = page.filter.isEmpty() ? source + " · " + page.videos.size() : "筛选：“" + page.filter + "”";
        tools.addView(ui.text(caption, 15, Ui.INK, true), Ui.stretch());
        if (!loading && !page.videos.isEmpty()) tools.addView(ui.button("筛选", Ui.RED, Ui.PAPER, () -> filterPosts(page)));
        if (!loading && !profile.name().isEmpty()) {
            tools.addView(ui.button(feed ? "搜投稿" : "看动态", Ui.RED, Ui.PAPER, () -> {
                page.switchSource();
                loadPosts(page);
            }));
        }
        tools.setMinimumHeight(ui.dp(40));
        intro.addView(tools);
    }

    private void nextPage() {
        if (loading) return;
        if (browser.up != null) {
            loadPosts(browser.up);
            return;
        }
        if (browser.tab == Tab.UPS) {
            String keyword = browser.creatorKeyword;
            int page = browser.creatorPage + 1;
            int start = browser.creators.size();
            load(() -> BiliApi.searchUsers(keyword, page), result -> {
                Set<Long> seen = new HashSet<>();
                for (UpProfile creator : browser.creators) seen.add(creator.mid());
                for (UpProfile creator : result.users()) if (seen.add(creator.mid())) browser.creators.add(creator);
                browser.creatorPage = page;
                browser.moreCreators = result.more();
                render();
                list.setSelection(start);
            }, this::nextPage);
            return;
        }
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
        } else if (item instanceof UpProfile profile) {
            openProfile(profile);
        } else if (item instanceof BiliData.Folder folder) {
            browser.folder = folder;
            browser.favorites.clear();
            browser.folderPage = 0;
            browser.moreFavorites = false;
            nextPage();
        } else if (item instanceof Track track && service != null) {
            if (inQueue()) service.select(position);
            else service.playTrack(track);
        }
    }

    private boolean inQueue() {
        return browser.tab == Tab.QUEUE && browser.up == null && browser.parts == null;
    }

    private void options(int position) {
        if (position >= adapter.getCount()) return;
        Object item = adapter.getItem(position);
        if (item instanceof BiliData.Video video) {
            new AlertDialog.Builder(this).setTitle(video.title())
                    .setItems(new String[]{"播放或选择分 P", "加入队列（含全部分 P）", "查看 UP 主"}, (dialog, which) -> {
                        if (which == 0) showVideo(new BiliData.VideoRef(video.bvid(), 1));
                        else if (which == 1) enqueueVideo(video);
                        else openOwner(video.ownerMid(), video.owner(), video.bvid());
                    }).show();
            return;
        }
        if (service == null || !(item instanceof Track track)) return;
        boolean queue = inQueue();
        String[] actions = {library.liked(track) ? "取消喜欢" : "加入我喜欢", queue ? "从队列移除" : "加入队列", "下一首播放", "查看 UP 主"};
        new AlertDialog.Builder(this).setTitle(track.label()).setItems(actions, (dialog, which) -> {
            if (service == null) return;
            if (which == 0) {
                library.toggleLike(track);
                panel.refresh();
                refreshLocal();
            } else if (which == 1 && !queue) {
                add(Collections.singletonList(track));
            } else if (which == 3) {
                openOwner(track);
            } else {
                service.editQueue(track, queue ? position : -1, which == 2);
            }
        }).show();
    }

    private void enqueueVideo(BiliData.Video video) {
        int position = list.getFirstVisiblePosition();
        load(() -> BiliApi.parts(video.bvid()), tracks -> {
            render();
            list.setSelection(position);
            add(tracks);
        }, () -> enqueueVideo(video));
    }

    private void add(List<Track> tracks) {
        if (service == null) return;
        service.append(tracks);
        toast("已加入队列 · " + tracks.size() + " 首");
    }

    private <Result> void load(Callable<Result> task, Consumer<Result> success, Runnable retry) {
        load(task, success, retry, null);
    }

    private <Result> void load(Callable<Result> task, Consumer<Result> success, Runnable retry, Consumer<String> failureHandler) {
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
                    if (failureHandler != null) {
                        failureHandler.accept(hint);
                    } else if (problem instanceof BiliApi.Failure failure && failure.code == -101) {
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
        header.setVisibility(browser.up == null ? View.VISIBLE : View.GONE);
        query.setHint(browser.tab == Tab.UPS ? "昵称、UID 或空间链接" : "搜视频、BV 号或分享链接");
        for (Tab tab : Tab.values()) {
            boolean selected = browser.tab == tab;
            Button button = tabs[tab.ordinal()];
            button.setSelected(selected);
            button.setTextColor(selected ? Ui.RED : Ui.MUTED);
            button.setBackground(ui.ripple(selected ? Ui.BLUSH : Ui.PAPER, 18));
        }
        heading.removeAllViews();
        intro.removeAllViews();
        more.setText("加载更多");
        if (browser.up != null && browser.parts == null) {
            UpPage page = browser.up;
            backButton();
            title("UP 主主页");
            heading.addView(ui.button("官方空间 ↗", Ui.RED, Ui.PAPER, () -> officialSpace(page.profile.mid())));
            profileIntro(page);
        }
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
        if (browser.up != null) {
            UpPage page = browser.up;
            List<BiliData.Video> videos = page.visible();
            if (!videos.isEmpty()) {
                more.setText(page.error.isEmpty() ? "加载第 " + (page.page + 1) + " 页" : "重试加载下一页");
                showRows(videos, page.more, "");
            } else {
                String label = !page.filter.isEmpty() ? "已加载的投稿中没有匹配项" : page.searchName.isEmpty()
                        ? "暂无可展示的视频动态" : "此页没有该 UP 主的投稿";
                String explanation = !page.error.isEmpty() ? page.error : page.searchName.isEmpty()
                        ? "视频动态可能不完整，可试试搜投稿或打开官方空间。" : "按昵称搜索并严格核对 UID，结果并非完整投稿。";
                notice(label, explanation, page.more ? (page.page == 0 ? "重新加载" : "加载下一页") : "打开官方空间",
                        page.more ? this::nextPage : () -> officialSpace(page.profile.mid()));
            }
            return;
        }
        switch (browser.tab) {
            case SEARCH -> {
                if (browser.keyword.isEmpty()) {
                    home();
                } else {
                    title("“" + browser.keyword + "”");
                    heading.addView(ui.button("搜 UP 主", Ui.RED, Ui.BLUSH, () -> searchCreators(browser.keyword)));
                    showRows(browser.search, browser.moreSearch, "没有找到视频，换个关键词试试");
                }
            }
            case UPS -> {
                if (!browser.creatorKeyword.isEmpty()) {
                    backButton();
                    title("UP 主 · " + browser.creatorKeyword);
                    showRows(browser.creators, browser.moreCreators, "没有找到 UP 主，试试 UID");
                } else {
                    List<UpProfile> saved = library.creators();
                    title("常用 UP 主 · " + saved.size());
                    heading.addView(ui.text("仅本机", 12, Ui.MUTED, false));
                    if (!saved.isEmpty()) showRows(saved, false, "");
                    else notice("收藏常听的 UP 主", "在上方搜索昵称、输入 UID，或点歌曲下的 UP 主名字。\n收藏只保存在本机，不会关注 B 站账号。", "搜索 UP 主", this::focusSearch);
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
        Button back = ui.button("‹ 返回", Ui.MUTED, Ui.PAPER, this::onBackPressed);
        ui.pad(back, 6, 4);
        heading.addView(back);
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
        adapter.show(entries, inQueue());
    }

    private void notice(String title, String description, String action, Runnable callback) {
        list.setVisibility(View.GONE);
        message.setVisibility(View.VISIBLE);
        message.scrollTo(0, 0);
        empty.removeAllViews();
        ui.pad(empty, 12, 14);
        if (!loading && browser.up == null) {
            ImageView icon = ui.artwork(21);
            icon.setBackground(ui.gradient(0xfffcb2ca, Ui.CORAL, 21));
            icon.setImageResource(R.drawable.radio);
            empty.addView(icon, ui.dp(64), ui.dp(64));
        }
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
                    if (browser.tab == Tab.CLOUD && browser.parts == null && browser.up == null) {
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
