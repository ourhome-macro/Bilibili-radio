package com.ourhome.biliradio;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.List;

final class PlaylistStore extends SQLiteOpenHelper {
    record Summary(long id, String name, int count, int matched) {}

    private static PlaylistStore instance;

    static synchronized PlaylistStore get(Context context) {
        if (instance == null) instance = new PlaylistStore(context.getApplicationContext());
        return instance;
    }

    private PlaylistStore(Context context) {
        super(context, "playlists.db", null, 1);
    }

    @Override public void onConfigure(SQLiteDatabase database) {
        database.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase database) {
        database.execSQL("CREATE TABLE playlists(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL)");
        database.execSQL("CREATE TABLE songs(playlist INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE, "
                + "position INTEGER NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, "
                + "track TEXT, PRIMARY KEY(playlist, position))");
    }

    @Override public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
        throw new IllegalStateException("未知歌单数据库版本");
    }

    Summary saveList(String name, List<PlaylistImport.Song> songs, Summary existing) throws InterruptedException {
        if (name.trim().isEmpty() || songs.isEmpty()) throw new IllegalArgumentException();
        SQLiteDatabase database = getWritableDatabase();
        database.beginTransaction();
        try (SQLiteStatement insert = database.compileStatement(
                "INSERT INTO songs(playlist,position,title,artist) VALUES(?,?,?,?)")) {
            long id;
            if (existing == null) {
                ContentValues values = new ContentValues();
                values.put("name", name.trim());
                id = database.insertOrThrow("playlists", null, values);
            } else {
                id = existing.id();
                if (DatabaseUtils.queryNumEntries(database, "songs", "playlist=?", new String[]{Long.toString(id)}) != existing.count()) {
                    throw new ConcurrentModificationException();
                }
            }
            insert.bindLong(1, id);
            int position = existing == null ? 0 : existing.count();
            if (position + songs.size() > PlaylistImport.MAX_SONGS) throw new IllegalArgumentException();
            for (PlaylistImport.Song song : songs) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                insert.bindLong(2, position++);
                insert.bindString(3, song.title());
                insert.bindString(4, song.artist());
                insert.executeInsert();
            }
            database.setTransactionSuccessful();
            return new Summary(id, name.trim(), position, existing == null ? 0 : existing.matched());
        } finally {
            database.endTransaction();
        }
    }

    List<Summary> lists() {
        List<Summary> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT p.id,p.name,count(*),count(s.track) "
                + "FROM playlists p JOIN songs s ON s.playlist=p.id GROUP BY p.id ORDER BY p.id DESC", null)) {
            while (cursor.moveToNext()) {
                result.add(new Summary(cursor.getLong(0), cursor.getString(1), cursor.getInt(2), cursor.getInt(3)));
            }
        }
        return result;
    }

    List<PlaylistMatcher.Entry> entries(long id) {
        List<PlaylistMatcher.Entry> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT position,title,artist,attempts,track "
                + "FROM songs WHERE playlist=? ORDER BY position", new String[]{Long.toString(id)})) {
            while (cursor.moveToNext()) {
                List<Track> tracks = cursor.isNull(4) ? Collections.emptyList() : Track.decode(cursor.getString(4));
                PlaylistImport.Song song = new PlaylistImport.Song(cursor.getString(1), cursor.getString(2));
                result.add(new PlaylistMatcher.Entry(cursor.getInt(0), song, cursor.getInt(3),
                        tracks.isEmpty() ? null : tracks.get(0)));
            }
        }
        return result;
    }

    void save(long id, PlaylistMatcher.Entry entry) {
        ContentValues values = new ContentValues();
        values.put("attempts", entry.attempts());
        if (entry.track() == null) values.putNull("track");
        else values.put("track", Track.encode(Collections.singletonList(entry.track())));
        int changed = getWritableDatabase().update("songs", values, "playlist=? AND position=? AND attempts=?",
                new String[]{Long.toString(id), Integer.toString(entry.position()), Integer.toString(entry.attempts() - 1)});
        if (changed != 1) throw new ConcurrentModificationException();
    }

    void delete(long id) {
        getWritableDatabase().delete("playlists", "id=?", new String[]{Long.toString(id)});
    }
}
