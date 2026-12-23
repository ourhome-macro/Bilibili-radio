package com.ourhome.biliradio;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;
import java.util.List;
import java.util.function.Consumer;

final class HomePanel {
    private final Ui ui;
    private final Covers covers;
    private final Library library;

    HomePanel(Ui ui, Covers covers, Library library) {
        this.ui = ui;
        this.covers = covers;
        this.library = library;
    }

    void show(LinearLayout host, Runnable importList, Runnable creators, Runnable allRecent,
              Consumer<Track> play, Consumer<String> search) {
        List<Track> recent = library.tracks(Library.RECENT);
        Track latest = recent.isEmpty() ? null : recent.get(0);
        host.addView(hero(latest, () -> {
            if (latest == null) search.accept("轻音乐");
            else play.accept(latest);
        }));

        LinearLayout shortcuts = ui.row();
        ui.pad(shortcuts, 0, 10);
        shortcuts.addView(shortcut("导入歌单", "酷狗 / 网易云", importList), Ui.stretch());
        LinearLayout.LayoutParams right = Ui.stretch();
        right.setMarginStart(ui.dp(10));
        shortcuts.addView(shortcut("常用 UP 主", "搜索与本机收藏", creators), right);
        host.addView(shortcuts);
        if (!recent.isEmpty()) {
            LinearLayout section = ui.row();
            section.addView(ui.text("最近播放", 17, Ui.INK, true), Ui.stretch());
            section.addView(ui.button("查看全部  ›", Ui.MUTED, Ui.PAPER, allRecent));
            host.addView(section);
            LinearLayout cards = ui.row();
            for (Track track : recent.subList(0, Math.min(5, recent.size()))) {
                LinearLayout card = ui.column();
                card.setBackground(ui.ripple(Ui.WHITE, 15));
                card.setOnClickListener(view -> play.accept(track));
                ui.pad(card, 8, 8);
                ImageView cover = ui.artwork(10);
                covers.bind(cover, track.cover());
                card.addView(cover, Ui.FILL, ui.dp(84));
                TextView label = ui.text(track.label(), 14, Ui.INK, true);
                label.setPadding(0, ui.dp(7), 0, ui.dp(2));
                card.addView(label);
                card.addView(ui.text(track.owner(), 12, Ui.MUTED, false));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ui.dp(146), Ui.WRAP);
                params.setMarginEnd(ui.dp(9));
                cards.addView(card, params);
            }
            host.addView(ui.rail(cards), Ui.FILL, Ui.WRAP);
        }
        TextView heading = ui.text("随心听", 17, Ui.INK, true);
        ui.pad(heading, 2, 10);
        host.addView(heading, Ui.FILL, Ui.WRAP);
        LinearLayout topics = ui.row();
        for (String keyword : new String[]{"轻音乐", "白噪音", "古典乐", "爵士乐", "游戏原声", "有声书"}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
            params.setMarginEnd(ui.dp(8));
            topics.addView(ui.button(keyword, Ui.INK, Ui.WHITE, () -> search.accept(keyword)), params);
        }
        host.addView(ui.rail(topics), Ui.FILL, Ui.WRAP);
        if (recent.isEmpty()) {
            TextView tip = ui.text("从 B 站分享视频到这里，也能直接打开分 P。", 13, Ui.MUTED, false);
            tip.setMaxLines(2);
            ui.pad(tip, 3, 16);
            host.addView(tip, Ui.FILL, Ui.WRAP);
        }
    }

    private View hero(Track latest, Runnable action) {
        LinearLayout hero = ui.row();
        hero.setBackground(ui.gradient(0xffffe5ed, 0xffdddafe, 23));
        hero.setPadding(ui.dp(17), ui.dp(14), ui.dp(7), ui.dp(14));
        LinearLayout copy = ui.column();
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greeting = hour < 6 ? "夜深了" : hour < 12 ? "早上好" : hour < 18 ? "下午好" : "晚上好";
        copy.addView(ui.text(greeting, 23, Ui.INK, true));
        TextView hint = ui.text(latest == null ? "今天想听点什么？" : latest.label(), 14, Ui.MUTED, false);
        hint.setMaxLines(2);
        hint.setPadding(0, ui.dp(4), 0, ui.dp(12));
        copy.addView(hint);
        Button start = ui.button(latest == null ? "搜轻音乐" : "继续播放", Ui.WHITE, Ui.INK, action);
        start.setGravity(Gravity.CENTER);
        copy.addView(start, Ui.WRAP, Ui.WRAP);
        hero.addView(copy, Ui.stretch());
        ImageView art = new ImageView(hero.getContext());
        art.setImageResource(R.drawable.radio_vinyl);
        art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(art, ui.dp(118), ui.dp(115));
        return hero;
    }

    private View shortcut(String title, String subtitle, Runnable action) {
        LinearLayout card = ui.column();
        ui.pad(card, 13, 13);
        card.setBackground(ui.ripple(Ui.WHITE, 17));
        card.setOnClickListener(view -> action.run());
        card.addView(ui.text(title + "  ›", 15, Ui.INK, true));
        TextView hint = ui.text(subtitle, 12, Ui.MUTED, false);
        hint.setPadding(0, ui.dp(4), 0, 0);
        card.addView(hint);
        return card;
    }
}
