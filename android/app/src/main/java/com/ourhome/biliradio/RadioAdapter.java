package com.ourhome.biliradio;

import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;

final class RadioAdapter extends BaseAdapter {
    private final Ui ui;
    private final Covers covers;
    private final Library library;
    private final IntConsumer options;
    private IntConsumer ownerAction;
    private List<?> entries = Collections.emptyList();
    private String current = "";
    private int currentIndex = -1;
    private boolean queue;

    RadioAdapter(Ui ui, Covers covers, Library library, IntConsumer options) {
        this.ui = ui;
        this.covers = covers;
        this.library = library;
        this.options = options;
    }

    void show(List<?> entries, boolean queue) {
        this.entries = entries;
        this.queue = queue;
        notifyDataSetChanged();
    }

    void setOwnerAction(IntConsumer action) {
        ownerAction = action;
    }

    void select(Track track, int index) {
        current = track == null ? "" : track.id();
        currentIndex = index;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return entries.size(); }
    @Override public Object getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return position; }

    private record Row(ImageView cover, TextView title, TextView owner, TextView subtitle, Button more) {}

    private View create(ViewGroup parent) {
        LinearLayout row = ui.row();
        ui.pad(row, 10, 10);
        ImageView cover = ui.artwork(12);
        row.addView(cover, ui.dp(58), ui.dp(58));
        LinearLayout labels = ui.column();
        labels.setPadding(ui.dp(11), 0, ui.dp(3), 0);
        TextView title = ui.text("", 15, Ui.INK, true);
        title.setMaxLines(2);
        LinearLayout meta = ui.row();
        TextView owner = ui.text("", 12, Ui.RED, true);
        owner.setFocusable(false);
        owner.setBackground(ui.ripple(Color.TRANSPARENT, 8));
        owner.setPadding(0, ui.dp(6), ui.dp(6), ui.dp(5));
        TextView subtitle = ui.text("", 12, Ui.MUTED, false);
        labels.addView(title);
        meta.addView(owner, Ui.stretch());
        meta.addView(subtitle);
        meta.setMinimumHeight(ui.dp(25));
        labels.addView(meta);
        row.addView(labels, Ui.stretch());
        Button more = ui.button("•••", Ui.MUTED, Color.TRANSPARENT, () -> {});
        more.setFocusable(false);
        ui.pad(more, 0, 0);
        row.addView(more, ui.dp(42), ui.dp(48));
        row.setTag(new Row(cover, title, owner, subtitle, more));
        return row;
    }

    @Override
    public View getView(int position, View reusable, ViewGroup parent) {
        View view = reusable == null ? create(parent) : reusable;
        Row row = (Row) view.getTag();
        Object entry = getItem(position);
        boolean active = false;
        String owner = "";
        String title;
        String subtitle;
        String cover;
        if (entry instanceof Track track) {
            title = track.label();
            long progress = library.progress(track) / 1000;
            subtitle = progress > 0 ? "续听 " + Track.time(progress) : Track.time(track.duration());
            owner = track.owner();
            cover = track.cover();
            active = queue ? position == currentIndex : track.id().equals(current);
        } else if (entry instanceof BiliData.Video video) {
            title = video.title();
            subtitle = video.duration();
            owner = video.owner();
            cover = video.cover();
        } else if (entry instanceof UpProfile profile) {
            title = profile.label();
            subtitle = profile.stats();
            cover = profile.face();
        } else {
            BiliData.Folder folder = (BiliData.Folder) entry;
            title = folder.title();
            subtitle = folder.count() + " 个收藏";
            cover = folder.cover();
        }
        row.title.setText(title);
        row.title.setTextColor(active ? Ui.RED : Ui.INK);
        boolean playable = entry instanceof Track || entry instanceof BiliData.Video;
        row.owner.setVisibility(playable ? View.VISIBLE : View.GONE);
        row.owner.setText(owner.isEmpty() ? "查看 UP 主 ›" : "UP  " + owner + "  ›");
        row.owner.setContentDescription("查看 UP 主：" + owner);
        row.owner.setOnClickListener(button -> { if (ownerAction != null) ownerAction.accept(position); });
        row.owner.setFocusable(false);
        row.owner.setClickable(ownerAction != null);
        row.subtitle.setText(subtitle);
        row.cover.setBackground(ui.background(Ui.CORAL, entry instanceof UpProfile ? 32 : 12));
        covers.bind(row.cover, cover);
        view.setBackground(ui.ripple(active ? Ui.BLUSH : Ui.WHITE, 16));
        row.more.setVisibility(playable ? View.VISIBLE : View.GONE);
        row.more.setContentDescription(title + "，更多操作");
        row.more.setOnClickListener(button -> options.accept(position));
        return view;
    }
}
