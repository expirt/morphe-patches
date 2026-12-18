package org.ungoogled.ui;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Extends downloaded offline map expiration timestamps in Maps' local
 * {@code OfflineManifest} SQLite databases by 10 years and refreshes
 * local offline tile/cache file modification times.
 */
public final class OfflineExpiry {

    private static final long TEN_YEARS_MS = 3650L * 24L * 60L * 60L * 1000L;
    // +9 years (including 3 leap days in 2028/2032/2036) turns Maps' 1-year expiry into 10 years.
    private static final long ADD_NINE_YEARS_MS = 3288L * 86_400_000L;
    private static final long REFRESH_WINDOW_MS = 30L * 86_400_000L;
    private static final long THROTTLE_MS = 60_000L;
    private static final int MAX_TOUCH_NODES = 500;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static volatile long lastRunMs = 0L;

    private OfflineExpiry() {}

    /** Extends a Maps offline region expiration timestamp (normally +1 year) by +9 years (+10y total). */
    public static long extendTimestamp(long originalExpiryMs) {
        if (!Shapes.OFFLINE_EXPIRY || originalExpiryMs <= 0L) return originalExpiryMs;
        return originalExpiryMs + ADD_NINE_YEARS_MS;
    }

    /** Refreshes expiry in the background at most once per minute while Maps is running. */
    public static void refresh(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        if (now - lastRunMs < THROTTLE_MS) return;
        refreshAsync(context.getApplicationContext() != null ? context.getApplicationContext() : context);
    }

    /** Immediately triggers an asynchronous refresh (used when the toggle is enabled). */
    public static void refreshNow(Context context) {
        if (context == null) return;
        lastRunMs = 0L;
        refreshAsync(context.getApplicationContext() != null ? context.getApplicationContext() : context);
    }

    private static void refreshAsync(final Context appContext) {
        if (!RUNNING.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                runInternal(appContext);
                lastRunMs = System.currentTimeMillis();
            } catch (Throwable ignored) {
            } finally {
                RUNNING.set(false);
            }
        }, "ungoogled-offline-expiry");
        t.setDaemon(true);
        t.start();
    }

    static int runInternal(Context ctx) {
        long now = System.currentTimeMillis();
        int[] touched = new int[]{0};
        File dbFile = ctx.getDatabasePath("gmm_offline.db");
        File dbParent = dbFile != null ? dbFile.getParentFile() : null;
        File[] roots = new File[]{
                ctx.getFilesDir(),
                ctx.getCacheDir(),
                ctx.getExternalFilesDir(null),
                dbParent
        };
        for (File root : roots) {
            touchOfflineTree(root, now, 0, false, touched);
        }
        int dbExtended = extendOfflineManifestExpiry(dbParent, now);
        return touched[0] + dbExtended;
    }

    private static boolean isOfflineStorageName(String name) {
        if (name == null || name.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.contains("offline") || n.contains("rasta") || n.contains("tile") || n.contains("geoxp");
    }

    private static void touchOfflineTree(File dir, long now, int depth, boolean insideOffline, int[] touched) {
        if (dir == null || !dir.isDirectory() || depth > 4 || touched[0] >= MAX_TOUCH_NODES) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (touched[0] >= MAX_TOUCH_NODES) break;
            boolean match = insideOffline || isOfflineStorageName(child.getName());
            if (match) {
                if (child.setLastModified(now)) touched[0]++;
                if (child.isDirectory()) {
                    touchOfflineTree(child, now, depth + 1, true, touched);
                }
            } else if (child.isDirectory() && depth < 2) {
                touchOfflineTree(child, now, depth + 1, false, touched);
            }
        }
    }

    static int extendOfflineManifestExpiry(File dbDir, long nowMs) {
        if (dbDir == null || !dbDir.isDirectory()) return 0;
        File[] files = dbDir.listFiles();
        if (files == null) return 0;
        int totalUpdated = 0;
        long targetExpiry = nowMs + TEN_YEARS_MS;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (!n.contains("offline") || n.endsWith("-wal") || n.endsWith("-shm") || n.endsWith("-journal")) {
                continue;
            }
            SQLiteDatabase db = null;
            try {
                db = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
                if (hasTableAndColumn(db, "OfflineManifest", "expirationTime")) {
                    db.execSQL(
                            "UPDATE OfflineManifest SET expirationTime = ? WHERE expirationTime IS NOT NULL AND expirationTime < ?",
                            new Object[]{targetExpiry, targetExpiry - REFRESH_WINDOW_MS});
                    Cursor c = db.rawQuery("SELECT changes()", null);
                    try {
                        if (c != null && c.moveToFirst()) {
                            totalUpdated += Math.max(0, c.getInt(0));
                        }
                    } finally {
                        if (c != null) c.close();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (db != null) {
                    try { db.close(); } catch (Throwable ignored) {}
                }
            }
        }
        return totalUpdated;
    }

    private static boolean hasTableAndColumn(SQLiteDatabase db, String table, String column) {
        Cursor c = null;
        try {
            c = db.rawQuery("PRAGMA table_info(" + table + ")", null);
            if (c == null) return false;
            int nameCol = c.getColumnIndex("name");
            while (c.moveToNext()) {
                if (nameCol >= 0 && column.equalsIgnoreCase(c.getString(nameCol))) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (c != null) c.close();
        }
    }
}
