package com.ourhome.biliradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class PlaylistImport {
    static final int MAX_SONGS = 5000;
    private static final int MAX_FILE = 2 * 1024 * 1024;
    private static final String DEFAULT_NAME = "导入的歌单";
    private static final String[] TITLES = {"歌名", "歌曲", "歌曲名", "音乐标题", "歌曲名称", "标题", "歌曲标题",
            "title", "song", "songname", "song_name", "audio_name", "SongName", "track name", "track_name", "name"};
    private static final String[] ARTISTS = {"歌手", "歌手名", "歌手名称", "艺人", "艺术家", "演唱者", "演唱", "作者",
            "artist", "artists", "artist name(s)", "artist name", "artist_name", "singer", "singername", "singer_name",
            "SingerName", "author_name", "ar", "authors", "singerinfo"};

    record Song(String title, String artist) {
        String query() { return (title + " " + artist).trim(); }
    }

    record Result(String name, List<Song> songs, String warning) {}

    static boolean isShare(String text) {
        return PublicPlaylists.share(text) != null;
    }

    static Result read(String text) throws IOException {
        if (text == null || text.trim().isEmpty()) throw new IOException("请先粘贴歌单分享链接或曲目清单");
        if (text.length() > MAX_FILE) throw new IOException("内容太长，请分批导入");
        String content = text.trim();
        String link = content.startsWith("{") || content.startsWith("[") ? null : PublicPlaylists.share(content);
        return link == null ? local(text) : PublicPlaylists.load(link);
    }

    static Result readFile(InputStream input) throws IOException {
        if (input == null) throw new IOException("无法打开歌单文件");
        byte[] bytes = bytes(input, MAX_FILE);
        if (bytes.length >= 2 && ((bytes[0] == -1 && bytes[1] == -2) || (bytes[0] == -2 && bytes[1] == -1))) {
            return local(new String(bytes, StandardCharsets.UTF_16));
        }
        try {
            return local(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException invalid) {
            try {
                return local(Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            } catch (CharacterCodingException binary) {
                throw new IOException("无法识别文件编码，请另存为 UTF-8 文本");
            }
        }
    }

    static byte[] bytes(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("已取消导入");
            if (output.size() + count > limit) throw new IOException("歌单内容过大，请分成较小的文件导入");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    static Result result(String name, List<Song> songs, int total, boolean preview) throws IOException {
        if (songs.isEmpty()) throw new IOException("未读到曲目。请确认歌单已公开，或用 TXT、CSV、JSON 曲目清单导入");
        if (songs.size() > MAX_SONGS) throw new IOException("单次最多导入 5000 首，请拆分歌单");
        String warning = "";
        if (total > songs.size()) warning = "仅识别到 " + songs.size() + " / " + total + " 首，部分曲目未公开或格式不支持。可改用完整曲目清单。";
        else if (preview) warning = "酷狗网页只提供预览，目前读到 " + songs.size() + " 首。请与原歌单核对，缺歌时可改用完整曲目清单。";
        return new Result(name.trim().isEmpty() ? DEFAULT_NAME : name.trim(), songs, warning);
    }

    private static Result local(String input) throws IOException {
        String text = input.replace("\ufeff", "").trim();
        if (text.isEmpty() || text.indexOf('\0') >= 0 || text.startsWith("PK\u0003\u0004")) {
            throw new IOException("请选择非空 TXT、CSV 或 JSON 歌单文件");
        }
        if (text.startsWith("{") || text.matches("(?s)^\\[\\s*[\\[{\"\\]].*")) {
            try {
                return json(new JSONTokener(text).nextValue());
            } catch (JSONException | StackOverflowError malformed) {
                throw new IOException("JSON 歌单格式不正确，请检查文件");
            }
        }
        String[] lines = text.split("\\r\\n|[\\r\\n]", MAX_SONGS + 3);
        String header = lines[0];
        if (header.length() > 8192) throw new IOException("曲目行过长，请确保每首歌占一行");
        char separator = header.indexOf('\t') >= 0 ? '\t' : ',';
        List<String> first = fields(header, separator);
        int title = column(first, TITLES);
        int artist = column(first, ARTISTS);
        boolean hasHeader = title >= 0 && (first.size() == 1 || artist >= 0 || first.size() > 2);
        if (!hasHeader && text.contains("://")) throw new IOException("请粘贴公开的酷狗或网易云歌单链接，或仅保留歌名、歌手两列");
        boolean table = hasHeader || separator == '\t' || first.size() > 1 && !header.contains(" - ");
        if (!hasHeader) {
            title = 0;
            artist = 1;
        }
        List<Song> songs = new ArrayList<>();
        int total = 0;
        for (int index = hasHeader ? 1 : 0; index < lines.length; index++) {
            String line = lines[index].trim();
            if (line.isEmpty()) continue;
            if (++total > MAX_SONGS || line.length() > 8192) throw new IOException("每次最多 5000 首，请检查格式或分批导入");
            if (table) {
                List<String> cells = fields(line, separator);
                if (title < cells.size()) add(songs, cells.get(title), artist >= 0 && artist < cells.size() ? cells.get(artist) : "");
            } else {
                Song song = byName(line);
                add(songs, song.title, song.artist);
            }
        }
        return result(DEFAULT_NAME, songs, total, false);
    }

    private static List<String> fields(String row, char separator) throws IOException {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < row.length(); index++) {
            char value = row.charAt(index);
            if (value == '"' && (quoted || cell.length() == 0)) {
                if (quoted && index + 1 < row.length() && row.charAt(index + 1) == '"') {
                    cell.append('"');
                    index++;
                } else quoted = !quoted;
            } else if (value == separator && !quoted) {
                cells.add(cell.toString().trim());
                cell.setLength(0);
            } else cell.append(value);
        }
        if (quoted) throw new IOException("CSV 引号未闭合，请确保每首歌占一行");
        cells.add(cell.toString().trim());
        return cells;
    }

    private static int column(List<String> fields, String[] aliases) {
        for (int index = 0; index < fields.size(); index++) {
            if (Arrays.asList(aliases).contains(fields.get(index).toLowerCase(Locale.ROOT))) return index;
        }
        return -1;
    }

    private static Result json(Object value) throws IOException {
        String name = "";
        int total = 0;
        for (int depth = 0; depth < 5 && value instanceof JSONObject object; depth++) {
            String label = first(object, "playlistName", "listname", "specialname", "name", "title");
            if (!label.isEmpty()) name = label;
            total = Math.max(total, object.optInt("trackCount", object.optInt("total", 0)));
            value = null;
            for (String key : new String[]{"tracks", "songs", "playlist", "result", "data", "list", "songlist", "songList", "info"}) {
                Object nested = object.opt(key);
                if (nested instanceof JSONArray || nested instanceof JSONObject) {
                    value = nested;
                    break;
                }
            }
        }
        if (!(value instanceof JSONArray entries)) throw new IOException("JSON 中未找到歌曲数组");
        return result(name, songs(entries), Math.max(total, entries.length()), false);
    }

    static List<Song> songs(JSONArray entries) throws IOException {
        List<Song> result = new ArrayList<>();
        if (entries.length() > MAX_SONGS) throw new IOException("单次最多导入 5000 首，请拆分歌单");
        for (int index = 0; index < entries.length(); index++) {
            Object entry = entries.opt(index);
            if (entry instanceof JSONObject object) {
                Song song = song(object);
                add(result, song.title, song.artist);
            } else if (entry instanceof JSONArray pair) {
                add(result, pair.optString(0), pair.optString(1));
            } else if (entry instanceof String line) {
                Song song = byName(line);
                add(result, song.title, song.artist);
            }
        }
        return result;
    }

    private static void add(List<Song> result, String title, String artist) {
        if (!title.trim().isEmpty() && title.length() <= 512 && artist.length() <= 512) result.add(new Song(title.trim(), artist.trim()));
    }

    private static Song byName(String line) {
        int split = line.indexOf(" - ");
        return split < 1 ? new Song(line.trim(), "") : new Song(line.substring(split + 3).trim(), line.substring(0, split).trim());
    }

    static Song song(JSONObject entry) {
        String title = first(entry, TITLES);
        if (title.isEmpty()) return byName(first(entry, "filename", "fileName", "FileName", "file_name"));
        if (entry.has("singerinfo") && title.contains(" - ")) return byName(title);
        String artist = first(entry, ARTISTS);
        if (artist.isEmpty() && title.contains(" - ")) return byName(title);
        return new Song(title, artist);
    }

    private static String first(JSONObject object, String... names) {
        for (String key : names) {
            Object value = object.opt(key);
            if (value instanceof String string && !string.trim().isEmpty()) return string.trim();
            if (value instanceof JSONArray entries) {
                List<String> parts = new ArrayList<>();
                for (int index = 0; index < entries.length(); index++) {
                    Object item = entries.opt(index);
                    if (item instanceof String text) parts.add(text);
                    else if (item instanceof JSONObject person) parts.add(first(person, "name", "author_name", "singername"));
                }
                if (!parts.isEmpty()) return String.join("、", parts);
            }
        }
        return "";
    }
}
