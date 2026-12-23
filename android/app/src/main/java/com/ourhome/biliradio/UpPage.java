package com.ourhome.biliradio;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class UpPage {
    final List<Track> originParts;
    final int originPosition, originReturn;
    final List<BiliData.Video> videos = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    UpProfile profile;
    String offset = "", filter = "", error = "", searchName = "";
    int page;
    boolean more = true;

    UpPage(UpProfile profile, List<Track> originParts, int originPosition, int originReturn) {
        this.profile = profile;
        this.originParts = originParts;
        this.originPosition = originPosition;
        this.originReturn = originReturn;
    }

    void switchSource() {
        searchName = searchName.isEmpty() ? profile.name() : "";
        videos.clear();
        seen.clear();
        page = 0;
        offset = "";
        filter = "";
        error = "";
        more = true;
    }

    void append(UpProfile.Posts posts) {
        for (BiliData.Video video : posts.videos()) {
            if (video.ownerMid() != profile.mid() || !seen.add(video.bvid())) continue;
            videos.add(video);
            if (profile.name().isEmpty()) profile = new UpProfile(profile.mid(), video.owner());
        }
        more = posts.more();
        offset = posts.next();
        error = "";
        page++;
    }

    List<BiliData.Video> visible() {
        if (filter.isEmpty()) return videos;
        String term = filter.toLowerCase(Locale.ROOT);
        List<BiliData.Video> matches = new ArrayList<>();
        for (BiliData.Video video : videos) {
            if (video.title().toLowerCase(Locale.ROOT).contains(term)
                    || video.bvid().toLowerCase(Locale.ROOT).contains(term)) matches.add(video);
        }
        return matches;
    }
}
