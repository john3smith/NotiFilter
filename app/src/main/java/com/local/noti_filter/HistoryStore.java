package com.local.noti_filter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** Private, bounded history. All database and icon decoding work is off the UI thread. */
public final class HistoryStore extends SQLiteOpenHelper {
    /** Newest rows kept on disk; the history screen shows all of them. */
    static final int RETAINED = 100;
    static final int DISPLAY_LIMIT = RETAINED;
    // Missing boundary (fewer than RETAINED rows) is NULL, so no rows are deleted.
    // The INTEGER PRIMARY KEY permits a range delete below the retained boundary.
    static final String RETAIN_LATEST_SQL = "DELETE FROM history WHERE id < "
            + "(SELECT id FROM history ORDER BY id DESC LIMIT 1 OFFSET " + (RETAINED - 1) + ")";
    static final String UNREADABLE_CONTENT = "(손상되어 내용을 읽을 수 없는 기록)";
    private static HistoryStore instance;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    public static synchronized HistoryStore get(Context context) {
        if (instance == null) instance = new HistoryStore(context.getApplicationContext());
        return instance;
    }
    private HistoryStore(Context context) { super(context, "notification_history.db", null, 3); }
    @Override public void onConfigure(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("PRAGMA secure_delete=ON", null)) {
            if (!cursor.moveToFirst() || cursor.getInt(0) != 1)
                throw new IllegalStateException("Secure deletion unavailable");
        }
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, removed_at INTEGER NOT NULL, package_name TEXT NOT NULL, app_name TEXT NOT NULL, content TEXT NOT NULL, icon BLOB, rule_label TEXT, snooze INTEGER)");
    }
    @Override public void onOpen(SQLiteDatabase db) {
        // Trim rows kept under an older, larger bound without waiting for the next record.
        if (db.isReadOnly()) return;
        try { db.execSQL(RETAIN_LATEST_SQL); }
        catch (RuntimeException error) { Log.w("NotiFilter", "History trim failed"); }
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE history ADD COLUMN rule_label TEXT");
            db.execSQL("ALTER TABLE history ADD COLUMN snooze INTEGER");
        }
        if (oldVersion < 2) {
            // SQLiteOpenHelper wraps upgrades in a transaction: failed encryption
            // rolls back the entire migration rather than dropping any history.
            try (Cursor cursor = db.query("history", new String[]{"id", "content"},
                    null, null, null, null, null)) {
                while (cursor.moveToNext()) {
                    ContentValues values = new ContentValues();
                    values.put("content", HistoryCipher.encrypt(cursor.getString(1)));
                    db.update("history", values, "id=?", new String[]{Long.toString(cursor.getLong(0))});
                }
            }
        }
    }

    public void record(long removedAt, String pkg, String app, String content, Drawable icon) {
        record(removedAt, pkg, app, content, icon, null, false);
    }

    void record(long removedAt, String pkg, String app, String content, Drawable icon,
                String ruleLabel, boolean snooze) {
        IO.execute(() -> {
            try {
                byte[] bytes = null;
                if (icon != null) {
                    Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
                    try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        icon.setBounds(0, 0, 64, 64);
                        icon.draw(new Canvas(bitmap));
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
                        bytes = output.toByteArray();
                    } catch (Exception iconError) {
                        // A broken/removed app icon must not discard the notification history.
                        bytes = null;
                    } finally { bitmap.recycle(); }
                }
                ContentValues values = new ContentValues();
                values.put("removed_at", removedAt); values.put("package_name", pkg);
                values.put("app_name", app); values.put("content", HistoryCipher.encrypt(content)); values.put("icon", bytes);
                if (ruleLabel != null) {
                    values.put("rule_label", HistoryCipher.encrypt(ruleLabel));
                    values.put("snooze", snooze ? 1 : 0);
                }
                SQLiteDatabase db = getWritableDatabase();
                db.beginTransaction();
                try {
                    db.insertOrThrow("history", null, values);
                    db.execSQL(RETAIN_LATEST_SQL);
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
            } catch (Exception error) { Log.w("NotiFilter", "History persistence failed"); }
        });
    }

    public void clear(Runnable success, Runnable failure) {
        IO.execute(() -> {
            try {
                getWritableDatabase().delete("history", null, null);
                MAIN.post(success);
            } catch (RuntimeException error) {
                Log.w("NotiFilter", "History deletion failed");
                MAIN.post(failure);
            }
        });
    }

    public void load(BooleanSupplier current, Consumer<List<Entry>> success, Runnable failure) {
        IO.execute(() -> {
            // Superseded requests must not delay history writes with obsolete reads.
            if (!current.getAsBoolean()) return;
            List<Entry> entries = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().query("history", null, null, null, null, null, "id DESC", Integer.toString(DISPLAY_LIMIT))) {
                int unreadable = 0;
                while (cursor.moveToNext()) {
                    if (!current.getAsBoolean()) return;
                    byte[] icon = cursor.getBlob(cursor.getColumnIndexOrThrow("icon"));
                    String content;
                    try {
                        content = HistoryCipher.decrypt(cursor.getString(cursor.getColumnIndexOrThrow("content")));
                    } catch (RuntimeException damaged) {
                        // One damaged row must not hide the rest of the history.
                        content = UNREADABLE_CONTENT;
                        unreadable++;
                    }
                    android.graphics.Bitmap bitmap = null;
                    try {
                        if (icon != null) bitmap = BitmapFactory.decodeByteArray(icon, 0, icon.length);
                    } catch (RuntimeException badIcon) { bitmap = null; }
                    String ruleLabel = null;
                    String encrypted = cursor.getString(cursor.getColumnIndexOrThrow("rule_label"));
                    if (encrypted != null) {
                        try { ruleLabel = HistoryCipher.decrypt(encrypted); }
                        catch (RuntimeException damaged) { ruleLabel = UNREADABLE_CONTENT; }
                    }
                    entries.add(new Entry(cursor.getLong(cursor.getColumnIndexOrThrow("removed_at")),
                            cursor.getString(cursor.getColumnIndexOrThrow("package_name")),
                            cursor.getString(cursor.getColumnIndexOrThrow("app_name")),
                            content, bitmap, ruleLabel, cursor.getInt(cursor.getColumnIndexOrThrow("snooze")) == 1));
                }
                // Every row failing means the key itself is unavailable: report a load failure.
                if (unreadable > 0 && unreadable == entries.size())
                    throw new IllegalStateException("History key unavailable");
                MAIN.post(() -> { if (current.getAsBoolean()) success.accept(entries); });
            } catch (RuntimeException error) {
                Log.w("NotiFilter", "History load failed: " + error.getClass().getSimpleName());
                MAIN.post(() -> { if (current.getAsBoolean()) failure.run(); });
            }
        });
    }
    public static final class Entry {
        public final long time;
        public final String pkg, app, content;
        public final Bitmap icon;
        final String ruleLabel;
        final boolean snooze;
        Entry(long time, String pkg, String app, String content, Bitmap icon, String ruleLabel, boolean snooze) {
            this.ruleLabel = ruleLabel;
            this.snooze = snooze;
            this.time = time; this.pkg = pkg; this.app = app; this.content = content; this.icon = icon;
        }
    }
}
