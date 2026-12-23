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

    void select(Track track, int index) {
        current = track == null ? "" : track.id();
        currentIndex = index;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return entries.size(); }
    @Override public Object getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return position; }

    private record Row(ImageView cover, TextView title, TextView subtitle, Button more) {}

    private View create(ViewGroup parent) {
        LinearLayout row = ui.row();
        ui.pad(row, 10, 9);
        ImageView cover = new ImageView(parent.getContext());
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(ui.background(Ui.CORAL, 12));
        cover.setClipToOutline(true);
        row.addView(cover, ui.dp(54), ui.dp(54));
        LinearLayout labels = ui.column();
        ui.pad(labels, 12, 0);
        TextView title = ui.text("", 15, Ui.INK, true);
        title.setMaxLines(2);
        TextView subtitle = ui.text("", 12, Ui.MUTED, false);
        subtitle.setPadding(0, ui.dp(3), 0, 0);
        labels.addView(title);
        labels.addView(subtitle);
        row.addView(labels, Ui.stretch());
        Button more = ui.button("•••", Ui.MUTED, Color.TRANSPARENT, () -> {});
        more.setFocusable(false);
        ui.pad(more, 0, 0);
        row.addView(more, ui.dp(44), ui.dp(48));
        row.setTag(new Row(cover, title, subtitle, more));
        return row;
    }

    @Override
    public View getView(int position, View reusable, ViewGroup parent) {
        View view = reusable == null ? create(parent) : reusable;
        Row row = (Row) view.getTag();
        Object entry = getItem(position);
        boolean active = false;
        String title;
        String subtitle;
        String cover;
        if (entry instanceof Track track) {
            title = track.label();
            long progress = library.progress(track) / 1000;
            String time = (progress > 0 ? Track.time(progress) + " / " : "") + Track.time(track.duration());
            subtitle = time + "  ·  " + track.owner();
            cover = track.cover();
            active = queue ? position == currentIndex : track.id().equals(current);
        } else if (entry instanceof BiliData.Video video) {
            title = video.title();
            subtitle = video.duration() + "  ·  " + video.owner();
            cover = video.cover();
        } else {
            BiliData.Folder folder = (BiliData.Folder) entry;
            title = folder.title();
            subtitle = folder.count() + " 个收藏";
            cover = folder.cover();
        }
        row.title.setText(title);
        row.title.setTextColor(active ? Ui.RED : Ui.INK);
        row.subtitle.setText(subtitle);
        covers.bind(row.cover, cover);
        view.setBackground(ui.background(active ? Ui.BLUSH : Ui.WHITE, 16));
        row.more.setVisibility(entry instanceof Track ? View.VISIBLE : View.GONE);
        row.more.setContentDescription(title + "，更多操作");
        row.more.setOnClickListener(button -> options.accept(position));
        return view;
    }
}
