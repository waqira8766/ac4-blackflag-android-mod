package org.nxnative.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Xml;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Import / Export Data Manager for the AC4 Black Flag Android mod (v1.4.0).
 *
 * <p>Everything here is deliberately storage-modern: exports are published to the
 * public Downloads collection through {@link MediaStore.Downloads} (no
 * WRITE_EXTERNAL_STORAGE, no MANAGE_EXTERNAL_STORAGE, no legacy path), imports use
 * the Storage Access Framework, and local backups live inside the app sandbox.
 * The manifest is never changed, so installation and package compatibility are
 * identical to v1.3.0.</p>
 *
 * <p>Data is limited to user-visible configuration and save data:
 * mod settings, launcher settings, env/launcher text, the touch layout, the game
 * save folders, and support logs. ROMFS, game code, shaders, the Turnip driver
 * binary and the app's cache are never included.</p>
 */
public final class DataManager {

    static final String PKG = "org.nxnative.game.t010044700deb0000";
    static final String TID = "010044700DEB0000";
    static final String FORMAT = "ac4-data";
    static final String BACKUP_FORMAT = "ac4-backup";
    static final int FORMAT_VERSION = 1;
    static final String APP_VERSION = "1.4.0";

    static final int REQ_IMPORT = 41;
    static final int REQ_CUSTOM = 42;
    static final int REQ_CREATE = 43;

    static final String PREF_GAME = "game";
    static final String PREF_PAD = "nxnative";
    static final String PREF_LAUNCHER = "launcher_" + TID;

    static final String SAVE_STAGE = "saves-import";
    static final String CUSTOM_MARKER = ".last-import-custom";
    static final String SAVES_MARKER = ".last-import-saves";
    static final String DOWNLOAD_SUBDIR = "AC4Mod";
    static final String DOWNLOAD_REL = Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR + "/";

    static final long MAX_ENTRY = 512L * 1024L * 1024L;
    static final long MAX_TOTAL = 1536L * 1024L * 1024L;
    static final long MAX_LOG = 8L * 1024L * 1024L;
    static final long MAX_TEXT = 8L * 1024L * 1024L;
    static final int MAX_ENTRIES = 20000;
    static final int MAX_BACKUPS = 10;

    static final String[] QUALITIES = {"360", "480", "540", "600", "720", "900", "1080"};
    static final String[] FPS_VALUES = {"60", "30", "game", "40exp", "uncapped"};
    static final String[] DRIVERS = {"auto", "system", "turnip"};

    /**
     * Exact allowlist for DM_* keys that may cross the import/export boundary.
     * These are the user-facing port settings and tuning knobs; deliberately
     * excluded are path/loader/debug keys (DM_ROMFS, DM_VK_DRIVER, DM_SPV_DIR,
     * DM_IMPORTS, DM_LAUNCH_PARAM, DM_TEST_*, ...), which a data bundle must
     * never be able to redirect.
     */
    static final String[] SAFE_DM_KEYS = {
            "DM_FPS_TARGET", "DM_VSYNC_HZ", "DM_PRESENT_HZ", "DM_PRESENT_INTERVAL",
            "DM_FPS_HOLD", "DM_OPMODE", "DM_RENDER_SCALE", "DM_SCREEN_ASPECT",
            "DM_LANG", "DM_SHOW_FPS", "DM_PAD_ABXY", "DM_PAD_INSET", "DM_PAD_RAISE",
            "DM_PAD_SCALE", "DM_RUMBLE", "DM_RUMBLE_GAIN", "DM_SHAKE_G",
            "DM_VK_ADPF", "DM_VK_THERMAL", "DM_VK_PRESENT_TIMING", "DM_VK_GPU_FLOOR",
            "DM_VK_MESH_LEAVE_OUT", "DM_AUDIO_PACE", "DM_BRAND"
    };

    private static File sPendingExport;
    private static String sPendingExportName;

    private static String sSummary;
    private static long sSummaryAt;

    private DataManager() {
    }

    public interface Callback {
        void done(boolean ok, String message);
    }

    public interface PreviewCallback {
        void ready(Preview preview);

        void failed(String message);
    }

    public interface DownloadsCallback {
        void done(List<DownloadItem> items, String error);
    }

    public static final class Backup {
        String id;
        File dir;
        String type;
        long created;
        long bytes;
        int files;
        boolean hasSaves;

        public String label() {
            return id;
        }
    }

    public static final class DownloadItem {
        Uri uri;
        String name;
        long bytes;
        long date;
    }

    public static final class CustomItem {
        String id;
        File dir;
        String name;
        long bytes;
        long date;
        String kind;
    }

    public static final class EntryMeta {
        String path;
        long size;
        String sha256;
        boolean truncated;
    }

    public static final class Preview {
        static final int KIND_BUNDLE = 1;
        static final int KIND_SETTINGS = 2;
        static final int KIND_PREFS_XML = 3;
        static final int KIND_TOUCH = 4;
        static final int KIND_CUSTOM = 5;

        int kind;
        String name;
        long bytes;
        File file;
        JSONObject manifest;
        SettingsPlan plan;
        List<EntryMeta> entries = new ArrayList<>();
        boolean hasSaves;
        String note = "";

        void cleanup() {
            if (file != null) {
                file.delete();
                file = null;
            }
        }

        String kindLabel(Context c) {
            switch (kind) {
                case KIND_BUNDLE:
                    return t(c, "AC4 data bundle", "Набор данных AC4");
                case KIND_SETTINGS:
                    return t(c, "Settings JSON", "Настройки JSON");
                case KIND_PREFS_XML:
                    return t(c, "Preferences XML", "Настройки XML");
                case KIND_TOUCH:
                    return t(c, "Touch layout", "Раскладка управления");
                default:
                    return t(c, "Custom file", "Пользовательский файл");
            }
        }
    }

    static final class SettingsPlan {
        final LinkedHashMap<String, LinkedHashMap<String, Object>> groups =
                new LinkedHashMap<>();
        boolean launcherChanged;
        int values;
    }

    private static final class Source {
        File file;
        String logical;
        long cap;
    }

    /* ------------------------------------------------------------------ */
    /* Entry points                                                        */
    /* ------------------------------------------------------------------ */

    static void open(Gamepad g) {
        DataVaultUI.showHub(g);
    }

    /** Cheap enough to be called from the menu renderer: cached for 1.5 s. */
    static String summary(Context c) {
        try {
            long now = System.currentTimeMillis();
            if (sSummary != null && now - sSummaryAt < 1500L) return sSummary;
            File dir = backupsDir(c);
            File[] list = dir.listFiles();
            int n = 0;
            long last = 0L;
            if (list != null) {
                for (File f : list) {
                    if (f.isDirectory() && !f.getName().startsWith(".")) {
                        n++;
                        if (f.lastModified() > last) last = f.lastModified();
                    }
                }
            }
            String s;
            if (n == 0) {
                s = t(c, "No backups yet", "Резервных копий пока нет");
            } else {
                s = n + " " + t(c, n == 1 ? "backup" : "backups", n == 1 ? "копия" : "копий");
                if (last > 0L) s += " · " + fmtDate(last);
            }
            sSummary = s;
            sSummaryAt = now;
            return s;
        } catch (Throwable t) {
            return t(c, "Ready", "Готово");
        }
    }

    static boolean onActivityResult(Activity a, int request, int result, Intent data) {
        if (request != REQ_IMPORT && request != REQ_CUSTOM && request != REQ_CREATE) {
            return false;
        }
        Uri uri = data != null ? data.getData() : null;
        if (result != Activity.RESULT_OK || uri == null) {
            DataVaultUI.toast(a, t(a, "Cancelled", "Отменено"));
            return true;
        }
        if (request == REQ_CREATE) {
            DataVaultUI.showProgress(a, t(a, "Writing to the chosen file…", "Запись в выбранный файл…"));
            writeExportToUri(a, uri, new Callback() {
                @Override
                public void done(boolean ok, String message) {
                    DataVaultUI.dismissProgress();
                    DataVaultUI.showMessage(a, ok
                            ? t(a, "Export saved", "Экспорт сохранён")
                            : t(a, "Export failed", "Ошибка экспорта"), message);
                }
            });
            return true;
        }
        try {
            a.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        DataVaultUI.showProgress(a, t(a, "Reading the selected file…", "Чтение выбранного файла…"));
        prepareImport(a, uri, request == REQ_CUSTOM, new PreviewCallback() {
            @Override
            public void ready(Preview preview) {
                DataVaultUI.dismissProgress();
                DataVaultUI.showPreview(a, preview);
            }

            @Override
            public void failed(String message) {
                DataVaultUI.dismissProgress();
                DataVaultUI.showMessage(a, t(a, "Cannot read that file", "Не удалось прочитать файл"), message);
            }
        });
        return true;
    }

    static void startPicker(Activity a, int request, String mime) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(TextUtils.isEmpty(mime) ? "*/*" : mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            a.startActivityForResult(i, request);
        } catch (ActivityNotFoundException e) {
            DataVaultUI.showMessage(a, t(a, "No file picker", "Нет файлового менеджера"),
                    t(a, "This phone has no app that can pick a file. Install a file manager and try again.",
                            "На этом устройстве нет приложения для выбора файлов. Установите файловый менеджер."));
        } catch (Throwable t) {
            DataVaultUI.showMessage(a, t(a, "Cannot open the picker", "Не удалось открыть выбор файла"),
                    String.valueOf(t.getMessage()));
        }
    }

    /** Drop a stale fallback export (cache file) before starting a new one. */
    private static void clearPendingExport() {
        File f = sPendingExport;
        sPendingExport = null;
        sPendingExportName = null;
        if (f != null && f.isFile()) {
            try {
                f.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    /** True when a freshly built bundle is waiting for the SAF fallback. */
    static boolean hasPendingExport() {
        return sPendingExport != null && sPendingExport.isFile();
    }

    static void startCreateDocument(final Activity a, final Callback cb) {
        if (sPendingExport == null || !sPendingExport.isFile()) {
            cb.done(false, t(a, "The export file is no longer available. Build a new export.",
                    "Файл экспорта больше недоступен. Создайте экспорт заново."));
            return;
        }        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, sPendingExportName != null
                    ? sPendingExportName : "AC4-Data.zip");
            a.startActivityForResult(i, REQ_CREATE);
        } catch (Throwable t) {
            cb.done(false, String.valueOf(t.getMessage()));
        }
    }

    /* ------------------------------------------------------------------ */
    /* Public Downloads + export                                           */
    /* ------------------------------------------------------------------ */

    static void exportToDownloads(final Context c, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                File zip = null;
                boolean built = false;
                try {
                    clearPendingExport();
                    long estimate = estimateSources(c, true);
                    checkFreeSpace(c, Math.min(MAX_TOTAL, estimate + 32L * 1024L * 1024L));
                    checkExternalFreeSpace(c, Math.min(MAX_TOTAL, estimate + 16L * 1024L * 1024L));
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
                    String name = "AC4-Data-" + stamp + ".zip";
                    zip = new File(c.getCacheDir(), name);
                    writeBundleZip(c, zip);
                    built = true;
                    long size = zip.length();
                    String display = publishToDownloads(c, zip, name);
                    zip.delete();
                    zip = null;
                    sPendingExport = null;
                    sPendingExportName = null;
                    log(c, "[Data] export " + name + " -> " + display + " (" + size + " bytes)");
                    cb.done(true, t(c, "Saved to public Downloads:\n", "Сохранено в общедоступные Загрузки:\n")
                            + display
                            + "\n" + fmtBytes(size));
                } catch (Throwable t) {
                    if (built && zip != null && zip.isFile()) {
                        sPendingExport = zip;
                        sPendingExportName = zip.getName();
                    } else if (zip != null) {
                        zip.delete();
                    }
                    log(c, "[Data] export failed: " + t);
                    cb.done(false, t(c, "Could not write to public Downloads: ", "Не удалось записать в Загрузки: ")
                            + message(t));
                }
            }
        }, "ac4-data-export").start();
    }

    private static Uri downloadsUri() {
        try {
            return MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        } catch (Throwable t) {
            return MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        }
    }

    private static String publishToDownloads(Context c, File zip, String name) throws IOException {
        ContentResolver cr = c.getContentResolver();
        cleanupPending(c);
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, DOWNLOAD_REL);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(downloadsUri(), v);
            if (uri == null) throw new IOException("MediaStore.Downloads insert returned null");
            OutputStream out = cr.openOutputStream(uri, "w");
            if (out == null) throw new IOException("Downloads provider returned no stream");
            try {
                long written = copyFile(zip, out, zip.length());
                out.flush();
                if (written != zip.length()) {
                    throw new IOException("short write to Downloads ("
                            + written + " of " + zip.length() + " bytes)");
                }
                if (out instanceof FileOutputStream) {
                    try {
                        ((FileOutputStream) out).getFD().sync();
                    } catch (Throwable ignored) {
                    }
                }
            } finally {
                out.close();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            int n = cr.update(uri, done, null, null);
            if (n <= 0) throw new IOException("could not finalize the Downloads entry");
            String actual = queryDisplayName(c, uri);
            return DOWNLOAD_REL + (actual == null ? name : actual);
        } catch (Throwable t) {
            if (uri != null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
            if (t instanceof IOException) throw (IOException) t;
            throw new IOException(String.valueOf(t.getMessage()), t);
        }
    }

    private static String queryDisplayName(Context c, Uri uri) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri,
                    new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) {
                try {
                    cur.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** Remove unfinished MediaStore rows left by a killed export. */
    private static void cleanupPending(Context c) {
        Cursor cur = null;
        try {
            ContentResolver cr = c.getContentResolver();
            String sel = MediaStore.MediaColumns.RELATIVE_PATH + "=? AND "
                    + MediaStore.MediaColumns.IS_PENDING + "=1";
            cur = cr.query(downloadsUri(), new String[]{MediaStore.MediaColumns._ID},
                    sel, new String[]{DOWNLOAD_REL}, null);
            while (cur != null && cur.moveToNext()) {
                Uri u = ContentUris.withAppendedId(downloadsUri(), cur.getLong(0));
                try {
                    cr.delete(u, null, null);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) {
                try {
                    cur.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static void writeExportToUri(final Context c, final Uri uri, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                File src = sPendingExport;
                boolean ok = false;
                try {
                    if (src == null || !src.isFile()) throw new IOException("no pending export");
                    OutputStream out = c.getContentResolver().openOutputStream(uri, "w");
                    if (out == null) throw new IOException("the picked location cannot be written");
                    try {
                        long written = copyFile(src, out, src.length());
                        out.flush();
                        if (written != src.length()) {
                            throw new IOException("short write (" + written + " of "
                                    + src.length() + " bytes)");
                        }
                        if (out instanceof FileOutputStream) {
                            try {
                                ((FileOutputStream) out).getFD().sync();
                            } catch (Throwable ignored) {
                            }
                        }
                    } finally {
                        out.close();
                    }
                    ok = true;
                    cb.done(true, t(c, "Export saved: ", "Экспорт сохранён: ") + fmtBytes(src.length()));
                } catch (Throwable t) {
                    cb.done(false, message(t));
                } finally {
                    // Keep a failed bundle for a retry; clear it only after a
                    // verified write. The next export attempt deletes stale ones.
                    if (ok && src != null) src.delete();
                    if (ok) {
                        sPendingExport = null;
                        sPendingExportName = null;
                    }
                }
            }
        }, "ac4-data-write").start();
    }

    static void listDownloads(final Context c, final DownloadsCallback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<DownloadItem> out = new ArrayList<>();
                String error = null;
                Cursor cur = null;
                try {
                    ContentResolver cr = c.getContentResolver();
                    String[] projection = {
                            MediaStore.MediaColumns._ID,
                            MediaStore.MediaColumns.DISPLAY_NAME,
                            MediaStore.MediaColumns.SIZE,
                            MediaStore.MediaColumns.DATE_ADDED
                    };
                    String sel = MediaStore.MediaColumns.RELATIVE_PATH + "=? AND "
                            + MediaStore.MediaColumns.IS_PENDING + "=0";
                    String[] args = {DOWNLOAD_REL};
                    try {
                        cur = cr.query(downloadsUri(), projection,
                                sel, args, MediaStore.MediaColumns.DATE_ADDED + " DESC");
                    } catch (Throwable strict) {
                        cur = null;
                    }
                    boolean haveFirst = cur != null && cur.moveToFirst();
                    if (!haveFirst) {
                        if (cur != null) cur.close();
                        cur = cr.query(downloadsUri(), projection,
                                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND "
                                        + MediaStore.MediaColumns.IS_PENDING + "=0",
                                new String[]{DOWNLOAD_REL + "%"},
                                MediaStore.MediaColumns.DATE_ADDED + " DESC");
                        haveFirst = cur != null && cur.moveToFirst();
                    }
                    if (haveFirst) {
                        int idCol = cur.getColumnIndex(MediaStore.MediaColumns._ID);
                        int nameCol = cur.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
                        int sizeCol = cur.getColumnIndex(MediaStore.MediaColumns.SIZE);
                        int dateCol = cur.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
                        if (idCol < 0 || nameCol < 0) {
                            throw new IOException("Downloads provider returned an incomplete projection");
                        }
                        do {
                            DownloadItem d = new DownloadItem();
                            d.uri = ContentUris.withAppendedId(downloadsUri(), cur.getLong(idCol));
                            d.name = cur.getString(nameCol);
                            d.bytes = sizeCol >= 0 ? cur.getLong(sizeCol) : 0L;
                            long sec = dateCol >= 0 ? cur.getLong(dateCol) : 0L;
                            d.date = sec > 0L ? sec * 1000L : 0L;
                            if (d.name == null) d.name = "AC4-Data.zip";
                            out.add(d);
                        } while (out.size() < 200 && cur.moveToNext());
                    }
                } catch (Throwable t) {
                    error = message(t);
                } finally {
                    if (cur != null) {
                        try {
                            cur.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                cb.done(out, error);
            }
        }, "ac4-data-downloads").start();
    }

    static void openDownload(Activity a, DownloadItem item) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(item.uri, "application/zip");
            i.setClipData(ClipData.newRawUri(item.name, item.uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
        } catch (Throwable t) {
            shareDownload(a, item);
        }
    }

    static void shareDownload(Activity a, DownloadItem item) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_STREAM, item.uri);
            i.setClipData(ClipData.newRawUri(item.name, item.uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i,
                    t(a, "Share AC4 data", "Поделиться данными AC4")));
        } catch (Throwable t) {
            DataVaultUI.toast(a, message(t));
        }
    }

    static void deleteDownload(final Context c, final DownloadItem item, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int n = c.getContentResolver().delete(item.uri, null, null);
                    cb.done(n > 0, n > 0
                            ? t(c, "Deleted from Downloads.", "Удалено из Загрузок.")
                            : t(c, "The file was already gone.", "Файл уже отсутствовал."));
                } catch (Throwable t) {
                    cb.done(false, message(t));
                }
            }
        }, "ac4-data-delete-download").start();
    }

    /* ------------------------------------------------------------------ */
    /* Backups                                                             */
    /* ------------------------------------------------------------------ */

    static File backupsDir(Context c) {
        File f = new File(c.getFilesDir(), "backups");
        if (!f.isDirectory()) f.mkdirs();
        return f;
    }

    static List<Backup> backups(Context c) {
        List<Backup> out = new ArrayList<>();
        File[] list = backupsDir(c).listFiles();
        if (list == null) return out;
        for (File f : list) {
            if (!f.isDirectory() || f.getName().startsWith(".")) continue;
            Backup b = readBackup(c, f);
            if (b != null) out.add(b);
        }
        // Manual insertion sort: avoids a D8 8.2.2 defect with generic Comparator
        // bridge methods in anonymous/inner classes.
        for (int i = 1; i < out.size(); i++) {
            Backup x = out.get(i);
            int j = i - 1;
            while (j >= 0 && out.get(j).created < x.created) {
                out.set(j + 1, out.get(j));
                j--;
            }
            out.set(j + 1, x);
        }
        return out;
    }

    private static Backup readBackup(Context c, File dir) {
        try {
            Backup b = new Backup();
            b.id = dir.getName();
            b.dir = dir;
            File mf = new File(dir, "manifest.json");
            if (mf.isFile()) {
                JSONObject m = new JSONObject(readText(mf, 1024 * 1024));
                b.type = m.optString("type", "manual");
                b.created = m.optLong("created", dir.lastModified());
                b.bytes = m.optLong("bytes", 0L);
                b.files = m.optInt("files", 0);
                b.hasSaves = m.optBoolean("hasSaves", false);
            } else {
                b.type = "manual";
                b.created = dir.lastModified();
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    static void createBackup(final Context c, final String type, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Backup b = createSnapshot(c, type);
                    pruneBackups(c);
                    cb.done(true, t(c, "Backup created: ", "Резервная копия создана: ")
                            + b.id + "\n" + b.files + " " + t(c, "files", "файлов")
                            + " · " + fmtBytes(b.bytes));
                } catch (Throwable t) {
                    cb.done(false, t(c, "Backup failed: ", "Ошибка резервной копии: ") + message(t));
                }
            }
        }, "ac4-data-backup").start();
    }

    static void restoreBackup(final Context c, final Backup b, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Backup pre = null;
                try {
                    pre = createSnapshot(c, "pre-rollback");
                    applySnapshot(c, b.dir, true);
                    clearMarker(c);
                    clearCustomMarker(c);
                    pruneBackups(c);
                    cb.done(true, t(c, "Backup restored: ", "Копия восстановлена: ")
                            + b.id + "\n" + t(c, "Fully restart the game to apply settings and saves.",
                                    "Полностью перезапустите игру, чтобы применить настройки и сохранения."));
                } catch (Throwable t) {
                    if (pre != null) {
                        try {
                            applySnapshot(c, pre.dir, true);
                        } catch (Throwable ignored) {
                        }
                    }
                    cb.done(false, t(c, "Restore failed: ", "Ошибка восстановления: ") + message(t));
                }
            }
        }, "ac4-data-restore").start();
    }

    static Backup lastImportBackup(Context c) {
        String id = readMarker(c);
        if (id == null) return null;
        List<Backup> list = backups(c);
        for (Backup b : list) if (b.id.equals(id)) return b;
        return null;
    }

    static void rollbackLastImport(final Context c, final Callback cb) {
        final Backup b = lastImportBackup(c);
        if (b == null) {
            cb.done(false, t(c, "No pre-import backup is available yet.",
                    "Резервной копии перед импортом пока нет."));
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                Backup pre = null;
                final boolean withSaves = lastImportHadSaves(c);
                try {
                    pre = createSnapshot(c, "pre-rollback");
                    applySnapshot(c, b.dir, true, withSaves);
                    String customId = readCustomMarker(c);
                    if (customId != null) {
                        File dir = customDirForId(c, customId);
                        if (dir != null) deleteTree(dir);
                    }
                    clearCustomMarker(c);
                    clearMarker(c);
                    pruneBackups(c);
                    cb.done(true, t(c, "Rolled back the last import.\nFully restart the game.",
                                    "Последний импорт отменён.\nПолностью перезапустите игру.")
                            + "\n" + b.id);
                } catch (Throwable t) {
                    if (pre != null) {
                        try {
                            applySnapshot(c, pre.dir, true, withSaves);
                        } catch (Throwable ignored) {
                        }
                    }
                    cb.done(false, t(c, "Rollback failed: ", "Ошибка отката: ") + message(t));
                }
            }
        }, "ac4-data-rollback").start();
    }

    static void deleteBackup(final Context c, final Backup b, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    deleteTree(b.dir);
                    if (b.id.equals(readMarker(c))) clearMarker(c);
                    cb.done(true, t(c, "Backup deleted.", "Резервная копия удалена."));
                } catch (Throwable t) {
                    cb.done(false, message(t));
                }
            }
        }, "ac4-data-delete-backup").start();
    }

    private static Backup createSnapshot(Context c, String type) throws Exception {
        synchronized (DataManager.class) {
            File root = backupsDir(c);
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
            String id = stamp + "-" + type;
            File dest = new File(root, id);
            for (int i = 2; dest.exists(); i++) dest = new File(root, id + "-" + i);
            File tmp = new File(root, "." + dest.getName() + ".tmp");
            deleteTree(tmp);
            if (!tmp.mkdirs()) throw new IOException("cannot create backup directory");
            try {
                byte[] settings = settingsJson(c).getBytes(StandardCharsets.UTF_8);
                writeBytes(new File(tmp, "settings.json"), settings);
                List<EntryMeta> metas = new ArrayList<>();
                long total = 0L;
                List<Source> sources = collectSources(c, false);
                long estimate = 24L * 1024L * 1024L;
                for (Source s : sources) {
                    estimate += s.cap > 0 ? Math.min(s.file.length(), s.cap) : s.file.length();
                }
                checkFreeSpace(c, Math.min(MAX_TOTAL, estimate + 16L * 1024L * 1024L));
                for (Source s : sources) {
                    File dst = new File(tmp, "payload/" + s.logical);
                    File parent = dst.getParentFile();
                    if (parent != null && !parent.mkdirs() && !parent.isDirectory()) {
                        throw new IOException("cannot create " + parent);
                    }
                    EntryMeta m = new EntryMeta();
                    m.path = s.logical;
                    m.size = copyFileCapped(s.file, dst, s.cap);
                    m.sha256 = sha256(dst);
                    m.truncated = s.cap > 0 && s.file.length() > s.cap;
                    metas.add(m);
                    total += m.size;
                    if (total > MAX_TOTAL) throw new IOException("backup is too large");
                }
                JSONObject mf = new JSONObject();
                mf.put("format", BACKUP_FORMAT);
                mf.put("formatVersion", FORMAT_VERSION);
                mf.put("package", PKG);
                mf.put("appVersion", APP_VERSION);
                mf.put("type", type);
                mf.put("created", System.currentTimeMillis());
                mf.put("device", deviceJson());
                mf.put("files", metas.size());
                mf.put("bytes", total);
                mf.put("hasSaves", hasSaves(metas));
                mf.put("settingsSha256", sha256(settings));
                JSONArray arr = new JSONArray();
                for (EntryMeta e : metas) {
                    JSONObject o = new JSONObject();
                    o.put("path", e.path);
                    o.put("size", e.size);
                    o.put("sha256", e.sha256);
                    if (e.truncated) o.put("truncated", true);
                    arr.put(o);
                }
                mf.put("entries", arr);
                writeBytes(new File(tmp, "manifest.json"),
                        mf.toString(2).getBytes(StandardCharsets.UTF_8));
                if (!tmp.renameTo(dest)) {
                    throw new IOException("cannot finish backup " + dest);
                }
                Backup b = readBackup(c, dest);
                if (b == null) throw new IOException("backup manifest unreadable");
                log(c, "[Data] backup " + b.id + " (" + b.files + " files, " + b.bytes + " bytes)");
                return b;
            } catch (Throwable t) {
                deleteTree(tmp);
                if (t instanceof Exception) throw (Exception) t;
                throw new IOException(String.valueOf(t), t);
            }
        }
    }

    private static void applySnapshot(Context c, File dir, boolean verify) throws Exception {
        applySnapshot(c, dir, verify, true);
    }

    /**
     * Restore a snapshot. {@code includeSaves=false} is used when a settings /
     * touch / custom import fails: those imports never touched the save staging
     * area, so their rollback must not discard saves staged by an earlier
     * successful import.
     */
    private static void applySnapshot(Context c, File dir, boolean verify, boolean includeSaves)
            throws Exception {
        JSONObject mf = new JSONObject(readText(new File(dir, "manifest.json"), 1024 * 1024));
        if (!BACKUP_FORMAT.equals(mf.optString("format"))) {
            throw new IOException("not an AC4 backup");
        }
        if (mf.has("package") && !PKG.equals(mf.optString("package"))) {
            throw new IOException("backup is for another package");
        }
        File sf = new File(dir, "settings.json");
        if (sf.isFile()) {
            String text = readText(sf, MAX_TEXT);
            if (mf.has("settingsSha256") && verify
                    && !mf.optString("settingsSha256").equals(sha256(text.getBytes(StandardCharsets.UTF_8)))) {
                throw new IOException("settings checksum mismatch");
            }
            applySettingsPlan(c, normalizePlan(new JSONObject(text)), true);
        }
        JSONArray arr = mf.optJSONArray("entries");
        boolean hasLauncherFile = false;
        boolean hasSaves = false;
        Set<String> present = new HashSet<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String path = arr.getJSONObject(i).getString("path");
                present.add(path);
                if (("external/games/" + TID + "/launcher.txt").equals(path)) hasLauncherFile = true;
                if (path.startsWith("saves/")) hasSaves = true;
            }
        }
        if (includeSaves) clearSaveStaging(c);
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String path = o.getString("path");
                if (path.startsWith("saves/") && !includeSaves) continue;
                File src = new File(dir, "payload/" + path);
                if (!src.isFile()) throw new IOException("backup is missing " + path);
                if (verify && !o.optString("sha256").equals(sha256(src))) {
                    throw new IOException("checksum mismatch: " + path);
                }
                File dst = mapLogical(c, path, true);
                if (dst == null) throw new IOException("unsupported backup path: " + path);
                validateSnapshotContent(path, src);
                copyAtomic(src, dst);
            }
        }
        pruneAbsentConfig(c, present);
        if (!hasLauncherFile) writeLauncherTxt(c);
        if (includeSaves && hasSaves) markPendingSaves(c);
    }

    /** Remove allowlisted config files that did not exist at snapshot time. */
    private static void pruneAbsentConfig(Context c, Set<String> present) {
        File files = c.getFilesDir();
        if (!present.contains("files/black-flag-touch.json")) {
            new File(files, "black-flag-touch.json").delete();
        }
        File ext = c.getExternalFilesDir(null);
        if (ext != null) {
            if (!present.contains("external/env.txt")) new File(ext, "env.txt").delete();
            if (!present.contains("external/games/" + TID + "/vk_start.txt")) {
                new File(ext, "games/" + TID + "/vk_start.txt").delete();
            }
            if (!present.contains("external/games/" + TID + "/launcher.txt")) {
                // writeLauncherTxt() rebuilds launcher.txt from the restored prefs.
                new File(ext, "games/" + TID + "/launcher.txt").delete();
            }
        }
    }

    private static void pruneBackups(Context c) {
        List<Backup> list = backups(c);
        if (list.size() <= MAX_BACKUPS) return;
        String marker = readMarker(c);
        Set<String> keep = new HashSet<>();
        if (marker != null) keep.add(marker);
        int preImport = 0, preRollback = 0;
        for (Backup b : list) {
            if ("pre-import".equals(b.type) && preImport++ == 0) keep.add(b.id);
            if ("pre-rollback".equals(b.type) && preRollback++ == 0) keep.add(b.id);
        }
        int kept = 0;
        for (Backup b : list) {
            if (keep.contains(b.id)) {
                kept++;
                continue;
            }
            if (kept < MAX_BACKUPS) {
                kept++;
                continue;
            }
            deleteTree(b.dir);
        }
    }

    private static String readMarker(Context c) {
        try {
            File f = new File(backupsDir(c), ".last-import");
            if (!f.isFile()) return null;
            String s = readText(f, 256).trim();
            return s.length() == 0 ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeMarker(Context c, String id) {
        try {
            writeBytes(new File(backupsDir(c), ".last-import"),
                    id.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static void clearMarker(Context c) {
        try {
            new File(backupsDir(c), ".last-import").delete();
            new File(backupsDir(c), SAVES_MARKER).delete();
        } catch (Throwable ignored) {
        }
    }

    private static boolean lastImportHadSaves(Context c) {
        return new File(backupsDir(c), SAVES_MARKER).isFile();
    }

    private static void markImportSaves(Context c, boolean hasSaves) {
        File f = new File(backupsDir(c), SAVES_MARKER);
        try {
            if (hasSaves) {
                writeBytes(f, "1".getBytes(StandardCharsets.UTF_8));
            } else {
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readCustomMarker(Context c) {
        try {
            File f = new File(backupsDir(c), CUSTOM_MARKER);
            if (!f.isFile()) return null;
            String s = readText(f, 256).trim();
            return s.length() == 0 ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeCustomMarker(Context c, String id) {
        try {
            writeBytes(new File(backupsDir(c), CUSTOM_MARKER),
                    id.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static void clearCustomMarker(Context c) {
        try {
            new File(backupsDir(c), CUSTOM_MARKER).delete();
        } catch (Throwable ignored) {
        }
    }

    /** Resolve a stored import id without ever escaping files/imports. */
    private static File customDirForId(Context c, String id) {
        if (id == null || id.length() == 0 || id.length() > 160
                || id.indexOf('/') >= 0 || id.indexOf('\\') >= 0 || id.startsWith(".")) {
            return null;
        }
        try {
            File root = new File(c.getFilesDir(), "imports");
            File dir = new File(root, id);
            String base = root.getCanonicalPath() + File.separator;
            return dir.getCanonicalPath().startsWith(base) ? dir : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /* ------------------------------------------------------------------ */
    /* Import                                                              */
    /* ------------------------------------------------------------------ */

    static void prepareImport(final Activity a, final Uri uri, final boolean custom,
                              final PreviewCallback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                File tmp = null;
                try {
                    String name = displayName(a, uri);
                    tmp = copyUriToTemp(a, uri);
                    Preview p = custom ? inspectCustom(a, tmp, name) : inspectBundle(a, tmp, name);
                    p.file = tmp;
                    cb.ready(p);
                } catch (Throwable t) {
                    if (tmp != null) tmp.delete();
                    cb.failed(message(t));
                }
            }
        }, "ac4-data-import-read").start();
    }

    static void applyImport(final Context c, final Preview p, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Backup pre = null;
                CustomItem created = null;
                try {
                    pre = createSnapshot(c, "pre-import");
                    if (p.kind == Preview.KIND_BUNDLE) {
                        applyBundle(c, p);
                    } else if (p.kind == Preview.KIND_SETTINGS || p.kind == Preview.KIND_PREFS_XML) {
                        if (p.plan == null) throw new IOException("no settings in this file");
                        applySettingsPlan(c, p.plan);
                        writeLauncherTxt(c);
                    } else if (p.kind == Preview.KIND_TOUCH) {
                        validateTouch(p.file);
                        copyAtomic(p.file, new File(c.getFilesDir(), "black-flag-touch.json"));
                    } else {
                        created = storeCustom(c, p.file, p.name, p.kindLabel(c));
                    }
                    writeMarker(c, pre.id);
                    markImportSaves(c, p.kind == Preview.KIND_BUNDLE && p.hasSaves);
                    clearCustomMarker(c);
                    if (created != null) writeCustomMarker(c, created.id);
                    pruneBackups(c);
                    String msg = t(c, "Import complete.\nFully restart the game to apply settings and save data.",
                            "Импорт завершён.\nПолностью перезапустите игру, чтобы применить настройки и сохранения.");
                    if (p.kind == Preview.KIND_BUNDLE && p.hasSaves) {
                        msg += "\n" + t(c, "Save data is staged and will be installed at the next game start.",
                                "Сохранения подготовлены и будут установлены при следующем запуске игры.");
                    }
                    msg += "\n" + t(c, "Rollback point: ", "Точка отката: ") + pre.id;
                    log(c, "[Data] import ok kind=" + p.kind + " rollback=" + pre.id);
                    cb.done(true, msg);
                } catch (Throwable t) {
                    if (created != null) {
                        deleteTree(created.dir);
                        clearCustomMarker(c);
                    }
                    if (pre != null) {
                        try {
                            // Failure recovery restores settings/files only. The live
                            // save directory was never touched, and staging the
                            // pre-import saves would silently rewind the player's
                            // progress at the next launch.
                            applySnapshot(c, pre.dir, true, false);
                        } catch (Throwable ignored) {
                        }
                    }
                    log(c, "[Data] import failed: " + t);
                    cb.done(false, t(c, "Import failed, previous data kept: ",
                                    "Ошибка импорта, прежние данные сохранены: ") + message(t));
                } finally {
                    p.cleanup();
                }
            }
        }, "ac4-data-import-apply").start();
    }

    private static Preview inspectBundle(Context c, File file, String name) throws Exception {
        if (!isZip(file)) throw new IOException("not a ZIP file");
        ZipFile zf = new ZipFile(file);
        try {
            ZipEntry me = zf.getEntry("manifest.json");
            if (me == null) throw new IOException("manifest.json is missing");
            if (me.getSize() > 1024 * 1024) throw new IOException("manifest is too large");
            JSONObject m = new JSONObject(readEntry(zf, me, 1024 * 1024));
            if (!FORMAT.equals(m.optString("format"))) throw new IOException("not an AC4 data bundle");
            if (m.optInt("formatVersion", 0) != FORMAT_VERSION) {
                throw new IOException("unsupported bundle version " + m.optInt("formatVersion", 0));
            }
            String pkg = m.optString("package", "");
            if (!PKG.equals(pkg)) throw new IOException("bundle is for another package: " + pkg);
            JSONArray arr = m.optJSONArray("entries");
            if (arr == null) throw new IOException("manifest has no entries");
            if (arr.length() > MAX_ENTRIES) throw new IOException("too many entries");
            LinkedHashMap<String, EntryMeta> map = new LinkedHashMap<>();
            long total = 0L;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                EntryMeta e = new EntryMeta();
                e.path = o.getString("path");
                e.size = o.optLong("size", -1L);
                e.sha256 = o.optString("sha256", "");
                e.truncated = o.optBoolean("truncated", false);
                safeLogical(e.path);
                if (e.size < 0L || e.size > MAX_ENTRY) throw new IOException("bad size for " + e.path);
                if (e.sha256.length() != 64) throw new IOException("bad checksum for " + e.path);
                if (map.put(e.path, e) != null) throw new IOException("duplicate entry " + e.path);
                total += e.size;
                if (total > MAX_TOTAL) throw new IOException("bundle is too large");
            }
            int seen = 0;
            int zipEntries = 0;
            Set<String> zipNames = new HashSet<>();
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (++zipEntries > MAX_ENTRIES + 2) throw new IOException("too many ZIP entries");
                if (!zipNames.add(ze.getName())) throw new IOException("duplicate ZIP entry " + ze.getName());
                if (ze.isDirectory()) throw new IOException("directory entry not allowed: " + ze.getName());
                if ("manifest.json".equals(ze.getName())) continue;
                EntryMeta e = map.get(ze.getName());
                if (e == null) throw new IOException("unexpected entry " + ze.getName());
                if (ze.getSize() > MAX_ENTRY) throw new IOException("entry too large: " + ze.getName());
                if (ze.getSize() >= 0 && ze.getSize() != e.size) {
                    throw new IOException("size mismatch: " + ze.getName());
                }
                if (ze.getSize() > 0 && ze.getCompressedSize() > 0
                        && ze.getSize() / Math.max(1L, ze.getCompressedSize()) > 300L) {
                    throw new IOException("suspicious compression ratio: " + ze.getName());
                }
                seen++;
            }
            if (seen != map.size()) throw new IOException("bundle is missing files");
            if (!map.containsKey("settings.json")) throw new IOException("settings.json is missing");
            ZipEntry se = zf.getEntry("settings.json");
            JSONObject settings = new JSONObject(readEntry(zf, se, MAX_TEXT));
            Preview p = new Preview();
            p.kind = Preview.KIND_BUNDLE;
            p.name = name;
            p.bytes = file.length();
            p.manifest = m;
            p.plan = normalizePlan(settings);
            p.entries = new ArrayList<>(map.values());
            p.hasSaves = hasSaves(p.entries);
            p.note = p.entries.size() + " " + t(c, "files", "файлов")
                    + (p.hasSaves ? " · " + t(c, "includes saves", "включая сохранения") : "");
            return p;
        } finally {
            zf.close();
        }
    }

    private static Preview inspectCustom(Context c, File file, String name) throws Exception {
        Preview p = new Preview();
        p.name = name;
        p.bytes = file.length();
        if (isZip(file)) {
            boolean hasManifest = false;
            try {
                ZipFile zf = new ZipFile(file);
                try {
                    hasManifest = zf.getEntry("manifest.json") != null;
                } finally {
                    zf.close();
                }
            } catch (IOException e) {
                throw e;
            }
            if (hasManifest) return inspectBundle(c, file, name);
            p.kind = Preview.KIND_CUSTOM;
            p.note = t(c, "ZIP archive without an AC4 manifest; stored safely, not extracted.",
                    "ZIP-архив без манифеста AC4; сохранён безопасно, без распаковки.");
            return p;
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        byte[] head = head(file, 4096);
        String text = new String(head, StandardCharsets.UTF_8).trim();
        if (lower.endsWith(".json") || text.startsWith("{")) {
            JSONObject json = new JSONObject(readText(file, MAX_TEXT));
            if (json.has("items") && json.has("version")) {
                validateTouch(file);
                p.kind = Preview.KIND_TOUCH;
                p.note = t(c, "Touch layout will be applied after a restart.",
                        "Раскладка управления будет применена после перезапуска.");
                return p;
            }
            p.kind = Preview.KIND_SETTINGS;
            p.plan = normalizePlan(json);
            p.note = p.plan.values + " " + t(c, "settings", "настроек");
            return p;
        }
        if (lower.endsWith(".xml") || text.startsWith("<")) {
            JSONObject json = parsePrefsXml(file);
            p.kind = Preview.KIND_PREFS_XML;
            p.plan = normalizePlan(json);
            p.note = p.plan.values + " " + t(c, "settings", "настроек");
            return p;
        }
        p.kind = Preview.KIND_CUSTOM;
        p.note = t(c, "Stored in the app's import folder; never executed.",
                "Сохранён в папке импорта приложения; никогда не запускается.");
        return p;
    }

    private static void applyBundle(Context c, Preview p) throws Exception {
        File stageRoot = new File(c.getFilesDir(), SAVE_STAGE);
        File stageBak = new File(c.getFilesDir(), SAVE_STAGE + ".bak");
        boolean moved = false;
        boolean ok = false;
        if (p.hasSaves) {
            deleteTree(stageBak);
            if (stageRoot.exists()) {
                if (!stageRoot.renameTo(stageBak)) {
                    throw new IOException("cannot preserve the current save staging area");
                }
                moved = true;
            }
        }
        try {
            applyBundleInner(c, p);
            ok = true;
        } catch (Exception e) {
            if (moved) {
                deleteTree(stageRoot);
                if (!stageBak.renameTo(stageRoot)) {
                    log(c, "[Data] could not restore the previous save staging area");
                }
            }
            throw e;
        } finally {
            // Keep the preserved staging directory if the rename-back failed.
            if (moved && ok) deleteTree(stageBak);
        }
    }

    private static void applyBundleInner(Context c, Preview p) throws Exception {
        ZipFile zf = new ZipFile(p.file);
        try {
            ZipEntry se = zf.getEntry("settings.json");
            if (se == null) throw new IOException("settings.json is missing");
            byte[] settingsBytes = readEntryBytes(zf, se, MAX_TEXT);
            for (EntryMeta e : p.entries) {
                if ("settings.json".equals(e.path)) {
                    if (!e.sha256.equals(sha256(settingsBytes))) {
                        throw new IOException("settings checksum mismatch");
                    }
                    break;
                }
            }
            applySettingsPlan(c, p.plan);
            boolean hasLauncherFile = false;
            for (EntryMeta e : p.entries) {
                if ("manifest.json".equals(e.path) || "settings.json".equals(e.path)) continue;
                if (("external/games/" + TID + "/launcher.txt").equals(e.path)) hasLauncherFile = true;
                ZipEntry ze = zf.getEntry(e.path);
                if (ze == null) throw new IOException("missing " + e.path);
                File dst = mapLogical(c, e.path, true);
                if (dst == null) throw new IOException("unsupported path " + e.path);
                File parent = dst.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("cannot create " + parent);
                }
                File tmp = new File(parent, "." + dst.getName() + ".ac4tmp");
                try {
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    InputStream in = zf.getInputStream(ze);
                    OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp));
                    try {
                        copyStrict(in, out, md, e.size);
                        out.flush();
                        if (out instanceof FileOutputStream) {
                            try {
                                ((FileOutputStream) out).getFD().sync();
                            } catch (Throwable ignored) {
                            }
                        }
                    } finally {
                        try {
                            in.close();
                        } catch (Throwable ignored) {
                        }
                        out.close();
                    }
                    String got = hex(md.digest());
                    if (!got.equals(e.sha256)) throw new IOException("checksum mismatch: " + e.path);
                    if (tmp.length() != e.size) throw new IOException("size mismatch: " + e.path);
                    validateContent(e.path, tmp);
                    if (!tmp.renameTo(dst)) {
                        dst.delete();
                        if (!tmp.renameTo(dst)) throw new IOException("cannot replace " + dst);
                    }
                } finally {
                    tmp.delete();
                }
            }
            if (!hasLauncherFile) writeLauncherTxt(c);
            if (p.hasSaves) markPendingSaves(c);
        } finally {
            zf.close();
        }
    }

    /* ------------------------------------------------------------------ */
    /* Custom imports                                                      */
    /* ------------------------------------------------------------------ */

    static List<CustomItem> customItems(Context c) {
        List<CustomItem> out = new ArrayList<>();
        File root = new File(c.getFilesDir(), "imports");
        File[] list = root.listFiles();
        if (list == null) return out;
        for (File f : list) {
            if (!f.isDirectory() || f.getName().startsWith(".")) continue;
            CustomItem i = new CustomItem();
            i.id = f.getName();
            i.dir = f;
            i.name = f.getName();
            i.date = f.lastModified();
            try {
                JSONObject m = new JSONObject(readText(new File(f, "manifest.json"), 1024 * 1024));
                i.name = m.optString("name", i.name);
                i.bytes = m.optLong("bytes", 0L);
                i.date = m.optLong("created", i.date);
                i.kind = m.optString("kind", "custom");
            } catch (Throwable t) {
                File[] kids = f.listFiles();
                if (kids != null && kids.length > 0 && kids[0].isFile()) i.bytes = kids[0].length();
            }
            out.add(i);
        }
        for (int i = 1; i < out.size(); i++) {
            CustomItem x = out.get(i);
            int j = i - 1;
            while (j >= 0 && out.get(j).date < x.date) {
                out.set(j + 1, out.get(j));
                j--;
            }
            out.set(j + 1, x);
        }
        return out;
    }

    private static CustomItem storeCustom(Context c, File src, String name, String kind) throws Exception {
        File root = new File(c.getFilesDir(), "imports");
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("cannot create import folder");
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        String safe = safeName(name);
        File dir = new File(root, stamp + "-" + safe);
        for (int i = 2; dir.exists(); i++) dir = new File(root, stamp + "-" + safe + "-" + i);
        if (!dir.mkdirs()) throw new IOException("cannot create import folder");
        try {
            // Fixed payload name: a user file called manifest.json (or any other
            // reserved name) must never overwrite our metadata.
            File dst = new File(dir, "payload.bin");
            copyAtomic(src, dst);
            JSONObject m = new JSONObject();
            m.put("format", "ac4-custom");
            m.put("formatVersion", FORMAT_VERSION);
            m.put("name", name == null ? safe : name);
            m.put("storedAs", safe);
            m.put("bytes", dst.length());
            m.put("sha256", sha256(dst));
            m.put("kind", kind == null ? "custom" : kind);
            m.put("created", System.currentTimeMillis());
            writeBytes(new File(dir, "manifest.json"), m.toString(2).getBytes(StandardCharsets.UTF_8));
            CustomItem i = new CustomItem();
            i.id = dir.getName();
            i.dir = dir;
            i.name = name;
            i.bytes = dst.length();
            i.date = System.currentTimeMillis();
            i.kind = kind;
            log(c, "[Data] custom import " + i.id);
            return i;
        } catch (Exception e) {
            deleteTree(dir);
            throw e;
        }
    }

    static void deleteCustom(final Context c, final CustomItem item, final Callback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    deleteTree(item.dir);
                    if (item.id.equals(readCustomMarker(c))) clearCustomMarker(c);
                    cb.done(true, t(c, "Custom file deleted.", "Пользовательский файл удалён."));
                } catch (Throwable t) {
                    cb.done(false, message(t));
                }
            }
        }, "ac4-data-delete-custom").start();
    }

    static void startCustomPicker(Activity a) {
        startPicker(a, REQ_CUSTOM, "*/*");
    }

    static void startBundlePicker(Activity a) {
        startPicker(a, REQ_IMPORT, "*/*");
    }

    /* ------------------------------------------------------------------ */
    /* Bundle writing                                                      */
    /* ------------------------------------------------------------------ */

    private static void writeBundleZip(Context c, File out) throws Exception {
        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)));
        try {
            zos.setLevel(6);
            List<EntryMeta> metas = new ArrayList<>();
            byte[] settings = settingsJson(c).getBytes(StandardCharsets.UTF_8);
            writeZipBytes(zos, "settings.json", settings);
            EntryMeta sm = new EntryMeta();
            sm.path = "settings.json";
            sm.size = settings.length;
            sm.sha256 = sha256(settings);
            metas.add(sm);
            long total = settings.length;
            for (Source s : collectSources(c, true)) {
                EntryMeta m = writeZipFile(zos, s);
                metas.add(m);
                total += m.size;
                if (total > MAX_TOTAL) throw new IOException("data is too large");
            }
            JSONObject mf = new JSONObject();
            mf.put("format", FORMAT);
            mf.put("formatVersion", FORMAT_VERSION);
            mf.put("package", PKG);
            mf.put("appVersion", APP_VERSION);
            mf.put("created", System.currentTimeMillis());
            mf.put("device", deviceJson());
            mf.put("bytes", total);
            mf.put("count", metas.size());
            mf.put("hasSaves", hasSaves(metas));
            JSONArray arr = new JSONArray();
            for (EntryMeta e : metas) {
                JSONObject o = new JSONObject();
                o.put("path", e.path);
                o.put("size", e.size);
                o.put("sha256", e.sha256);
                if (e.truncated) o.put("truncated", true);
                arr.put(o);
            }
            mf.put("entries", arr);
            writeZipBytes(zos, "manifest.json",
                    mf.toString(2).getBytes(StandardCharsets.UTF_8));
        } finally {
            zos.close();
        }
    }

    private static EntryMeta writeZipFile(ZipOutputStream zos, Source s) throws Exception {
        long len = s.file.length();
        long cap = s.cap > 0 ? Math.min(len, s.cap) : len;
        ZipEntry ze = new ZipEntry(s.logical);
        ze.setTime(System.currentTimeMillis());
        zos.putNextEntry(ze);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new BufferedInputStream(new FileInputStream(s.file));
        long n;
        try {
            n = copy(in, zos, md, cap);
        } finally {
            in.close();
            try {
                zos.closeEntry();
            } catch (Throwable ignored) {
            }
        }
        EntryMeta m = new EntryMeta();
        m.path = s.logical;
        m.size = n;
        m.sha256 = hex(md.digest());
        m.truncated = cap < len;
        return m;
    }

    private static void writeZipBytes(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry ze = new ZipEntry(name);
        ze.setTime(System.currentTimeMillis());
        zos.putNextEntry(ze);
        zos.write(data);
        zos.closeEntry();
    }

    private static long estimateSources(Context c, boolean includeLogs) {
        long total = 16L * 1024L * 1024L; // settings + zip overhead
        for (Source s : collectSources(c, includeLogs)) {
            long n = s.file.length();
            if (s.cap > 0) n = Math.min(n, s.cap);
            total += n;
            if (total >= MAX_TOTAL) return MAX_TOTAL;
        }
        return total;
    }

    private static List<Source> collectSources(Context c, boolean includeLogs) {
        List<Source> out = new ArrayList<>();
        File files = c.getFilesDir();
        File ext = c.getExternalFilesDir(null);
        File touch = new File(files, "black-flag-touch.json");
        if (touch.isFile()) add(out, touch, "files/black-flag-touch.json", 0L);
        File saves = new File(files, "saves");
        addTree(out, new File(saves, TID), "saves/" + TID, 0L);
        addTree(out, new File(saves, TID + "_device"), "saves/" + TID + "_device", 0L);
        if (ext != null) {
            addConfigIfValid(c, out, new File(ext, "env.txt"), "external/env.txt",
                    2L * 1024L * 1024L);
            File game = new File(ext, "games/" + TID);
            addConfigIfValid(c, out, new File(game, "launcher.txt"),
                    "external/games/" + TID + "/launcher.txt", 2L * 1024L * 1024L);
            addIf(out, new File(game, "vk_start.txt"), "external/games/" + TID + "/vk_start.txt",
                    256L * 1024L);
            if (includeLogs) {
                addIf(out, new File(ext, "ac4_diag.log"), "logs/ac4_diag.log", MAX_LOG);
                addIf(out, new File(ext, "ac4_diag.prev.log"), "logs/ac4_diag.prev.log", MAX_LOG);
                addIf(out, new File(game, "log.txt"), "logs/host-log.txt", MAX_LOG);
                addIf(out, new File(game, "log.prev.txt"), "logs/host-log.prev.txt", MAX_LOG);
            }
        }
        if (includeLogs) {
            File logs = new File(files, "logs");
            addIf(out, new File(logs, "last_session.log"), "logs/last_session.log", MAX_LOG);
            addIf(out, new File(logs, "prev_session.log"), "logs/prev_session.log", MAX_LOG);
        }
        for (int i = 1; i < out.size(); i++) {
            Source x = out.get(i);
            int j = i - 1;
            while (j >= 0 && out.get(j).logical.compareTo(x.logical) > 0) {
                out.set(j + 1, out.get(j));
                j--;
            }
            out.set(j + 1, x);
        }
        return out;
    }

    private static void addTree(List<Source> out, File dir, String logical, long cap) {
        if (dir == null || !dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            String n = f.getName();
            if (n.startsWith(".") || n.contains(".work")) continue;
            String p = logical + "/" + n;
            if (f.isDirectory()) {
                addTree(out, f, p, cap);
            } else if (f.isFile() && f.length() <= MAX_ENTRY) {
                add(out, f, p, cap);
            }
        }
    }

    private static void addIf(List<Source> out, File f, String logical, long cap) {
        if (f != null && f.isFile()) add(out, f, logical, cap);
    }

    /** Export only env/launcher files that pass the same allowlist as import. */
    private static void addConfigIfValid(Context c, List<Source> out, File f, String logical,
                                         long cap) {
        if (f == null || !f.isFile()) return;
        try {
            validateConfigFile(logical, f);
            add(out, f, logical, cap);
        } catch (Throwable t) {
            log(c, "[Data] export skipped non-allowlisted config " + logical + ": " + t);
        }
    }

    private static void add(List<Source> out, File f, String logical, long cap) {
        Source s = new Source();
        s.file = f;
        s.logical = logical;
        s.cap = cap;
        out.add(s);
    }

    /* ------------------------------------------------------------------ */
    /* Settings                                                            */
    /* ------------------------------------------------------------------ */

    static String settingsJson(Context c) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("format", FORMAT);
        root.put("formatVersion", FORMAT_VERSION);
        root.put("package", PKG);
        root.put("appVersion", APP_VERSION);
        JSONObject prefs = new JSONObject();
        String[] names = {PREF_GAME, PREF_PAD, PREF_LAUNCHER};
        for (String name : names) {
            JSONObject group = new JSONObject();
            Map<String, ?> all = c.getSharedPreferences(name, 0).getAll();
            for (Map.Entry<String, ?> e : new TreeMap<>(all).entrySet()) {
                if (!allowedKey(name, e.getKey())) continue;
                Object v = typed(e.getValue());
                if (v != null) group.put(e.getKey(), v);
            }
            if (PREF_GAME.equals(name)) {
                // Always carry the effective defaults so an untouched install still
                // produces an importable bundle with at least one setting.
                if (!group.has("render_quality")) group.put("render_quality", typed("720"));
                if (!group.has("frame_rate")) group.put("frame_rate", typed("60"));
            }
            prefs.put(name, group);
        }
        root.put("prefs", prefs);
        return root.toString(2);
    }

    private static boolean isSafeLauncherKey(String key) {
        if (key == null || key.length() > 64 || !key.matches("DM_[A-Z0-9_]+")) return false;
        for (String allowed : SAFE_DM_KEYS) if (allowed.equals(key)) return true;
        return false;
    }

    private static boolean allowedKey(String group, String key) {
        if (key == null) return false;
        if (PREF_GAME.equals(group)) {
            return "render_quality".equals(key) || "frame_rate".equals(key)
                    || "bundled_turnip".equals(key) || "vulkan_driver".equals(key)
                    || "black_flag_text_language".equals(key) || "welcome_done".equals(key)
                    || "unlock_uplay_rewards".equals(key);
        }
        if (PREF_PAD.equals(group)) {
            return key.equals("DmPadLayout") || key.equals("BlackFlagTouchLayout");
        }
        return PREF_LAUNCHER.equals(group) && isSafeLauncherKey(key);
    }

    private static Object typed(Object v) throws JSONException {
        JSONObject o = new JSONObject();
        if (v instanceof String) {
            o.put("t", "s");
            o.put("v", v);
        } else if (v instanceof Boolean) {
            o.put("t", "b");
            o.put("v", v);
        } else if (v instanceof Integer) {
            o.put("t", "i");
            o.put("v", v);
        } else if (v instanceof Long) {
            o.put("t", "l");
            o.put("v", v);
        } else if (v instanceof Float) {
            o.put("t", "f");
            o.put("v", ((Float) v).doubleValue());
        } else if (v instanceof Set) {
            o.put("t", "set");
            JSONArray a = new JSONArray();
            for (Object s : (Set<?>) v) a.put(String.valueOf(s));
            o.put("v", a);
        } else {
            return null;
        }
        return o;
    }

    private static SettingsPlan normalizePlan(JSONObject root) throws JSONException, IOException {
        if (root == null) throw new IOException("empty settings");
        JSONObject prefs = root.optJSONObject("prefs");
        if (prefs == null) {
            JSONObject grouped = new JSONObject();
            boolean any = false;
            for (String g : new String[]{PREF_GAME, PREF_PAD, PREF_LAUNCHER, "game", "launcher"}) {
                JSONObject o = root.optJSONObject(g);
                if (o != null) {
                    String target = g.equals("launcher") ? PREF_LAUNCHER : g;
                    grouped.put(target, o);
                    any = true;
                }
            }
            if (!any) {
                JSONObject plain = new JSONObject();
                JSONObject launcher = new JSONObject();
                JSONArray names = root.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String k = names.getString(i);
                        if ("format".equals(k) || "formatVersion".equals(k) || "package".equals(k)
                                || "appVersion".equals(k) || "device".equals(k) || "entries".equals(k)
                                || "created".equals(k) || "bytes".equals(k) || "count".equals(k)
                                || "hasSaves".equals(k)) continue;
                        if (k.startsWith("DM_")) launcher.put(k, root.get(k));
                        else plain.put(k, root.get(k));
                    }
                }
                if (plain.length() > 0) grouped.put(PREF_GAME, plain);
                if (launcher.length() > 0) grouped.put(PREF_LAUNCHER, launcher);
            }
            prefs = grouped;
        }
        SettingsPlan plan = new SettingsPlan();
        java.util.Iterator<String> it = prefs.keys();
        while (it.hasNext()) {
            String group = it.next();
            if (!PREF_GAME.equals(group) && !PREF_PAD.equals(group) && !PREF_LAUNCHER.equals(group)) {
                throw new IOException("unsupported settings group: " + group);
            }
            JSONObject g = prefs.optJSONObject(group);
            if (g == null) continue;
            LinkedHashMap<String, Object> values = new LinkedHashMap<>();
            java.util.Iterator<String> keys = g.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!allowedKey(group, key)) continue;
                Object value = parseValue(g.get(key));
                if (value == null) continue;
                validateValue(group, key, value);
                values.put(key, value);
                plan.values++;
            }
            if (!values.isEmpty()) {
                plan.groups.put(group, values);
                if (PREF_LAUNCHER.equals(group)) plan.launcherChanged = true;
            }
        }
        if (plan.values == 0) throw new IOException("no compatible settings found");
        return plan;
    }

    private static Object parseValue(Object v) throws JSONException {
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            String t = o.optString("t");
            if ("set".equals(t)) {
                JSONArray a = o.optJSONArray("v");
                Set<String> set = new HashSet<>();
                if (a != null) for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
                return set;
            }
            if ("s".equals(t)) return o.optString("v", "");
            if ("b".equals(t)) return o.optBoolean("v", false);
            if ("i".equals(t)) return o.optInt("v", 0);
            if ("l".equals(t)) return o.optLong("v", 0L);
            if ("f".equals(t)) return (float) o.optDouble("v", 0d);
            Object inner = o.opt("v");
            if (inner != null) return parseValue(inner);
            return null;
        }
        if (v instanceof JSONArray) {
            Set<String> set = new HashSet<>();
            JSONArray a = (JSONArray) v;
            for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
            return set;
        }
        if (v instanceof Boolean || v instanceof String) return v;
        if (v instanceof Integer) return v;
        if (v instanceof Long) return v;
        if (v instanceof Double) {
            double d = (Double) v;
            if (d == Math.rint(d) && Math.abs(d) < Integer.MAX_VALUE) return (int) d;
            return (float) d;
        }
        return null;
    }

    private static void validateValue(String group, String key, Object v) throws IOException {
        if (PREF_LAUNCHER.equals(group)) {
            if (!(v instanceof String)) throw new IOException("invalid launcher value for " + key);
            String s = (String) v;
            if (s.length() > 256 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0
                    || s.indexOf('\0') >= 0) {
                throw new IOException("invalid launcher value for " + key);
            }
            return;
        }
        if (PREF_PAD.equals(group)) {
            if (!(v instanceof Integer)) throw new IOException("invalid touch value for " + key);
            return;
        }
        if ("render_quality".equals(key)) {
            if (!(v instanceof String) || !in(QUALITIES, (String) v)) {
                throw new IOException("invalid render quality");
            }
        } else if ("frame_rate".equals(key)) {
            if (!(v instanceof String) || !in(FPS_VALUES, (String) v)) {
                throw new IOException("invalid frame rate");
            }
        } else if ("vulkan_driver".equals(key)) {
            if (!(v instanceof String) || !in(DRIVERS, (String) v)) {
                throw new IOException("invalid driver mode");
            }
        } else if ("welcome_done".equals(key) || "unlock_uplay_rewards".equals(key)) {
            if (!(v instanceof Boolean)) throw new IOException("invalid boolean for " + key);
        } else if ("black_flag_text_language".equals(key) || "bundled_turnip".equals(key)) {
            if (!(v instanceof String)) throw new IOException("invalid string for " + key);
            String s = (String) v;
            if (s.length() > 64 || s.indexOf('\r') >= 0 || s.indexOf('\n') >= 0) {
                throw new IOException("invalid value for " + key);
            }
        } else if (v instanceof String) {
            String s = (String) v;
            if (s.length() > 512 || s.indexOf('\r') >= 0) throw new IOException("invalid value for " + key);
        }
    }

    private static void applySettingsPlan(Context c, SettingsPlan plan) throws IOException {
        applySettingsPlan(c, plan, false);
    }

    /**
     * Apply a settings plan. In replace mode (backup restore / rollback) every
     * allowlisted key is removed first, so values added after the snapshot do
     * not survive and the restored point is authoritative.
     */
    private static void applySettingsPlan(Context c, SettingsPlan plan, boolean replace)
            throws IOException {
        if (plan == null) throw new IOException("no settings plan");
        if (replace) {
            String[] groups = {PREF_GAME, PREF_PAD, PREF_LAUNCHER};
            for (String group : groups) {
                SharedPreferences.Editor ed = c.getSharedPreferences(group, 0).edit();
                Map<String, ?> all = c.getSharedPreferences(group, 0).getAll();
                for (String key : all.keySet()) {
                    boolean remove = PREF_LAUNCHER.equals(group)
                            ? key.startsWith("DM_") : allowedKey(group, key);
                    if (remove) ed.remove(key);
                }
                if (!ed.commit()) throw new IOException("cannot reset " + group + " settings");
            }
        }
        for (Map.Entry<String, LinkedHashMap<String, Object>> e : plan.groups.entrySet()) {
            String group = e.getKey();
            SharedPreferences.Editor ed = c.getSharedPreferences(group, 0).edit();
            for (Map.Entry<String, Object> v : e.getValue().entrySet()) {
                String k = v.getKey();
                Object o = v.getValue();
                if (o instanceof String) ed.putString(k, (String) o);
                else if (o instanceof Boolean) ed.putBoolean(k, (Boolean) o);
                else if (o instanceof Integer) ed.putInt(k, (Integer) o);
                else if (o instanceof Long) ed.putLong(k, (Long) o);
                else if (o instanceof Float) ed.putFloat(k, (Float) o);
                else if (o instanceof Set) {
                    Set<String> set = new HashSet<>();
                    for (Object x : (Set<?>) o) set.add(String.valueOf(x));
                    ed.putStringSet(k, set);
                }
            }
            if (!ed.commit()) throw new IOException("cannot save " + group + " settings");
        }
        log(c, "[Data] settings applied: " + plan.values + " values"
                + (replace ? " (replace mode)" : ""));
    }

    private static void writeLauncherTxt(Context c) {
        try {
            File ext = c.getExternalFilesDir(null);
            if (ext == null) return;
            File dir = new File(ext, "games/" + TID);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            Map<String, ?> all = c.getSharedPreferences(PREF_LAUNCHER, 0).getAll();
            TreeMap<String, Object> sorted = new TreeMap<>(all);
            StringBuilder sb = new StringBuilder();
            sb.append("# written by the AC4 Data Manager; env.txt wins over these values\n");
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                if (!isSafeLauncherKey(e.getKey()) || e.getValue() == null) continue;
                String v = String.valueOf(e.getValue());
                if (v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0 || v.indexOf('\0') >= 0) continue;
                sb.append(e.getKey()).append('=').append(v).append('\n');
            }
            writeBytes(new File(dir, "launcher.txt"), sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            log(c, "[Data] launcher.txt update failed: " + t);
        }
    }

    private static JSONObject parsePrefsXml(File file) throws Exception {
        byte[] data = readBytes(file, MAX_TEXT);
        XmlPullParser p = Xml.newPullParser();
        try {
            p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        } catch (Throwable ignored) {
        }
        p.setInput(new ByteArrayInputStream(data), "UTF-8");
        JSONObject root = new JSONObject();
        JSONObject game = new JSONObject();
        JSONObject launcher = new JSONObject();
        boolean map = false;
        int event = p.getEventType();
        String key = null;
        String tag = null;
        Set<String> set = null;
        StringBuilder text = new StringBuilder();
        int count = 0;
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String name = p.getName();
                if ("map".equals(name)) {
                    map = true;
                } else if ("set".equals(name)) {
                    key = p.getAttributeValue(null, "name");
                    tag = "set";
                    set = new HashSet<>();
                    text.setLength(0);
                    if (++count > 512) throw new IOException("too many preferences");
                } else if ("string".equals(name) && set != null) {
                    set.add(p.nextText());
                    event = p.getEventType();
                    continue;
                } else if ("string".equals(name) || "int".equals(name) || "long".equals(name)
                        || "float".equals(name) || "boolean".equals(name)) {
                    key = p.getAttributeValue(null, "name");
                    tag = name;
                    text.setLength(0);
                    String attr = p.getAttributeValue(null, "value");
                    if (attr != null) text.append(attr);
                    if (++count > 512) throw new IOException("too many preferences");
                }
            } else if (event == XmlPullParser.TEXT) {
                if (key != null && tag != null && !"set".equals(tag)) text.append(p.getText());
            } else if (event == XmlPullParser.END_TAG) {
                String name = p.getName();
                if ("set".equals(name) && key != null && set != null) {
                    putPref(game, launcher, key, new JSONArray(set));
                    key = null;
                    tag = null;
                    set = null;
                    text.setLength(0);
                } else if (tag != null && name.equals(tag) && key != null) {
                    String s = text.toString();
                    Object value;
                    if ("int".equals(tag)) value = Integer.parseInt(s.trim());
                    else if ("long".equals(tag)) value = Long.parseLong(s.trim());
                    else if ("float".equals(tag)) value = Float.parseFloat(s.trim());
                    else if ("boolean".equals(tag)) value = Boolean.parseBoolean(s.trim());
                    else value = s;
                    putPref(game, launcher, key, value);
                    key = null;
                    tag = null;
                    text.setLength(0);
                }
            }
            event = p.next();
        }
        if (!map) throw new IOException("not a SharedPreferences XML");
        if (game.length() > 0) root.put(PREF_GAME, game);
        if (launcher.length() > 0) root.put(PREF_LAUNCHER, launcher);
        return root;
    }

    private static void putPref(JSONObject game, JSONObject launcher, String key, Object value)
            throws JSONException {
        if (key == null || key.length() == 0) return;
        if (key.startsWith("DM_")) launcher.put(key, value);
        else game.put(key, value);
    }

    /* ------------------------------------------------------------------ */
    /* Validation / mapping                                                */
    /* ------------------------------------------------------------------ */

    private static void safeLogical(String path) throws IOException {
        if (path == null || path.length() == 0 || path.length() > 512) throw new IOException("bad path");
        if (path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0 || path.startsWith("/")) {
            throw new IOException("bad path " + path);
        }
        String[] parts = path.split("/");
        for (String p : parts) {
            if (p.length() == 0 || ".".equals(p) || "..".equals(p)) throw new IOException("bad path " + path);
        }
        if (!(path.startsWith("settings.json") || path.startsWith("external/")
                || path.startsWith("files/") || path.startsWith("logs/") || path.startsWith("saves/"))) {
            throw new IOException("unsupported path " + path);
        }
    }

    private static File mapLogical(Context c, String path) throws IOException {
        return mapLogical(c, path, false);
    }

    private static File mapLogical(Context c, String path, boolean stageSaves) throws IOException {
        File files = c.getFilesDir();
        File ext = c.getExternalFilesDir(null);
        if ("external/env.txt".equals(path) && ext != null) {
            return new File(ext, "env.txt");
        }
        if (("external/games/" + TID + "/launcher.txt").equals(path) && ext != null) {
            return new File(ext, "games/" + TID + "/launcher.txt");
        }
        if (("external/games/" + TID + "/vk_start.txt").equals(path) && ext != null) {
            return new File(ext, "games/" + TID + "/vk_start.txt");
        }
        if ("external/ac4_diag.log".equals(path) && ext != null) {
            return new File(ext, "ac4_diag.log");
        }
        if ("external/ac4_diag.prev.log".equals(path) && ext != null) {
            return new File(ext, "ac4_diag.prev.log");
        }
        if ("files/black-flag-touch.json".equals(path)) {
            return new File(files, "black-flag-touch.json");
        }
        if (path.startsWith("logs/")) {
            String n = path.substring("logs/".length());
            if ("last_session.log".equals(n) || "prev_session.log".equals(n)) {
                return new File(files, "logs/" + n);
            }
            if ("ac4_diag.log".equals(n) && ext != null) {
                return new File(ext, "ac4_diag.log");
            }
            if ("ac4_diag.prev.log".equals(n) && ext != null) {
                return new File(ext, "ac4_diag.prev.log");
            }
            if ("host-log.txt".equals(n) && ext != null) {
                return new File(ext, "games/" + TID + "/log.txt");
            }
            if ("host-log.prev.txt".equals(n) && ext != null) {
                return new File(ext, "games/" + TID + "/log.prev.txt");
            }
            return null;
        }
        if (path.startsWith("saves/")) {
            String rel = path.substring("saves/".length());
            String first = rel.indexOf('/') >= 0 ? rel.substring(0, rel.indexOf('/')) : rel;
            if (!TID.equals(first) && !(TID + "_device").equals(first)) return null;
            if (rel.contains(".work")) return null;
            File base = new File(files, stageSaves ? SAVE_STAGE : "saves");
            File dst = new File(base, rel);
            String basePath = base.getCanonicalPath() + File.separator;
            if (!dst.getCanonicalPath().startsWith(basePath)) throw new IOException("bad save path");
            return dst;
        }
        return null;
    }

    private static void clearSaveStaging(Context c) {
        deleteTree(new File(c.getFilesDir(), SAVE_STAGE));
    }

    private static void markPendingSaves(Context c) throws IOException {
        File root = new File(c.getFilesDir(), SAVE_STAGE);
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new IOException("cannot create save staging folder");
        }
        writeBytes(new File(root, ".pending"), "1".getBytes(StandardCharsets.UTF_8));
        log(c, "[Data] save data staged for the next game start");
    }

    /**
     * Applies a staged save restore safely: this runs at game start before the
     * engine mounts its save directory, so a live session can never overwrite
     * imported saves half-way. Renames are atomic on the app's filesystem.
     */
    static void applyPendingSaves(Context c) {
        synchronized (DataManager.class) {
            try {
                File root = new File(c.getFilesDir(), SAVE_STAGE);
                File pending = new File(root, ".pending");
                if (!pending.isFile()) return;
                File saves = new File(c.getFilesDir(), "saves");
                if (!saves.isDirectory() && !saves.mkdirs()) throw new IOException("cannot create saves");
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
                boolean ok = true;
                File[] list = root.listFiles();
                if (list != null) {
                    for (File staged : list) {
                        String name = staged.getName();
                        if (!staged.isDirectory() || name.startsWith(".")) continue;
                        if (!TID.equals(name) && !(TID + "_device").equals(name)) continue;
                        File live = new File(saves, name);
                        File old = new File(saves, "." + name + ".before-import-" + stamp);
                        if (live.exists() && !live.renameTo(old)) {
                            ok = false;
                            log(c, "[Data] cannot move the old save " + name);
                            continue;
                        }
                        if (!staged.renameTo(live)) {
                            if (old.exists()) {
                                try {
                                    old.renameTo(live);
                                } catch (Throwable ignored) {
                                }
                            }
                            ok = false;
                            log(c, "[Data] cannot install the staged save " + name);
                        }
                    }
                }
                if (ok) {
                    pending.delete();
                    deleteTree(root);
                    pruneOldSaves(saves, stamp);
                    log(c, "[Data] staged save data applied");
                } else {
                    log(c, "[Data] staged save data kept for another retry");
                }
            } catch (Throwable t) {
                log(c, "[Data] staged save apply failed: " + t);
            }
        }
    }

    private static void pruneOldSaves(File saves, String stamp) {
        File[] list = saves.listFiles();
        if (list == null) return;
        List<File> old = new ArrayList<>();
        for (File f : list) {
            if (f.isDirectory() && f.getName().startsWith(".")
                    && f.getName().contains(".before-import-")) old.add(f);
        }
        // Two snapshots are kept for rollback. A snapshot from an older stamp on device may
        // share the modification time of the one just created, so file names (either order)
        // are the final tie-breaker: the snapshot of THIS import can never displace the
        // previous one.
        for (int i = 1; i < old.size(); i++) {
            File x = old.get(i);
            int j = i - 1;
            while (j >= 0 && (old.get(j).lastModified() < x.lastModified()
                    || (old.get(j).lastModified() == x.lastModified()
                        && (stamp == null ? old.get(j).getName().compareTo(x.getName()) < 0
                                          : old.get(j).getName().contains("-" + stamp))))) {
                old.set(j + 1, old.get(j));
                j--;
            }
            old.set(j + 1, x);
        }
        for (int i = 2; i < old.size(); i++) deleteTree(old.get(i));
    }

    private static boolean hasSaves(List<EntryMeta> entries) {
        for (EntryMeta e : entries) if (e.path != null && e.path.startsWith("saves/")) return true;
        return false;
    }

    private static void validateContent(String path, File file) throws Exception {
        if ("files/black-flag-touch.json".equals(path)) {
            validateTouch(file);
        } else {
            validateConfigFile(path, file);
        }
    }

    /**
     * Backups are app-private, checksum-verified snapshots of files this app
     * wrote itself. Restore them byte-for-byte (only the touch layout still
     * needs structural validation); do not re-apply the untrusted-import DM_*
     * key allowlist, or a legitimate env.txt with a non-DM key would make the
     * rollback permanently unrestorable.
     */
    private static void validateSnapshotContent(String path, File file) throws Exception {
        if ("files/black-flag-touch.json".equals(path)) validateTouch(file);
    }

    private static void validateConfigFile(String path, File file) throws IOException {
        if (!(path.endsWith("/env.txt") || path.endsWith("/launcher.txt"))) return;
        String text = readText(file, 2L * 1024L * 1024L);
        String[] lines = text.split("\n", -1);
        int n = 0;
        for (String line : lines) {
            String s = line.trim();
            if (s.length() == 0 || s.startsWith("#")) continue;
            int eq = s.indexOf('=');
            if (eq <= 0) throw new IOException("invalid line in " + path);
            String key = s.substring(0, eq).trim();
            String value = s.substring(eq + 1).trim();
            if (!isSafeLauncherKey(key)) {
                throw new IOException("refusing non-allowlisted key in " + path + ": " + key);
            }
            if (value.length() > 4096 || value.indexOf('\0') >= 0) {
                throw new IOException("invalid value for " + key);
            }
            if (++n > 512) throw new IOException("too many lines in " + path);
        }
    }

    private static void validateTouch(File file) throws Exception {
        if (file.length() > 2L * 1024L * 1024L) throw new IOException("touch layout is too large");
        JSONObject o = new JSONObject(readText(file, 2L * 1024L * 1024L));
        int v = o.getInt("version");
        if (v != 1 && v != 2) throw new IOException("unknown touch layout version " + v);
        JSONArray a = o.getJSONArray("items");
        if (a.length() < 1 || a.length() > 64) throw new IOException("bad touch item count");
        for (int i = 0; i < a.length(); i++) {
            JSONArray row = a.getJSONArray(i);
            if (row.length() < 4) throw new IOException("bad touch item " + i);
            for (int j = 0; j < 4; j++) {
                double d = row.getDouble(j);
                if (Double.isNaN(d) || Double.isInfinite(d) || Math.abs(d) > 100000d) {
                    throw new IOException("bad touch value at " + i + "," + j);
                }
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Utility                                                             */
    /* ------------------------------------------------------------------ */

    static String t(Context c, String en, String ru) {
        return "ru".equals(Locale.getDefault().getLanguage()) ? ru : en;
    }

    static String fmtBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double v = bytes / 1024.0;
        if (v < 1024.0) return String.format(Locale.ROOT, "%.1f KB", v);
        v /= 1024.0;
        if (v < 1024.0) return String.format(Locale.ROOT, "%.1f MB", v);
        return String.format(Locale.ROOT, "%.2f GB", v / 1024.0);
    }

    static String fmtDate(long ms) {
        if (ms <= 0L) return "—";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
    }

    private static String message(Throwable t) {
        String s = t.getMessage();
        if (s == null || s.length() == 0) s = t.getClass().getSimpleName();
        return s;
    }

    private static boolean in(String[] a, String s) {
        for (String x : a) if (x.equals(s)) return true;
        return false;
    }

    private static String safeName(String name) {
        if (name == null || name.trim().length() == 0) name = "import.bin";
        name = name.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        String s = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.length() > 80) s = s.substring(s.length() - 80);
        if (s.length() == 0 || ".".equals(s) || "..".equals(s)) s = "import.bin";
        if (s.startsWith(".")) s = "f_" + s;
        return s;
    }

    private static String displayName(Context c, Uri uri) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri, new String[]{
                    android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) {
                String n = cur.getString(0);
                if (!TextUtils.isEmpty(n)) return n;
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) {
                try {
                    cur.close();
                } catch (Throwable ignored) {
                }
            }
        }
        String s = uri.getLastPathSegment();
        return s == null ? "import.bin" : s;
    }

    private static File copyUriToTemp(Context c, Uri uri) throws IOException {
        File dir = new File(c.getCacheDir(), "ac4data");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create temp folder");
        File out = new File(dir, "import-" + System.currentTimeMillis() + ".tmp");
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("the selected file cannot be opened");
        try {
            OutputStream os = new BufferedOutputStream(new FileOutputStream(out));
            long n;
            try {
                n = copy(in, os, null, MAX_TOTAL);
                if (n >= MAX_TOTAL && in.read() >= 0) {
                    throw new IOException("the selected file is too large");
                }
            } finally {
                os.close();
            }
            if (n == 0) throw new IOException("the selected file is empty");
            return out;
        } catch (IOException e) {
            out.delete();
            throw e;
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static long copyFile(File src, OutputStream out, long limit) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(src));
        try {
            return copy(in, out, null, limit);
        } finally {
            in.close();
        }
    }

    private static long copyFileCapped(File src, File dst, long cap) throws IOException {
        long limit = cap > 0 ? Math.min(src.length(), cap) : src.length();
        OutputStream out = new BufferedOutputStream(new FileOutputStream(dst));
        try {
            return copyFile(src, out, limit);
        } finally {
            out.close();
        }
    }

    private static long copy(InputStream in, OutputStream out, MessageDigest md, long limit)
            throws IOException {
        byte[] buf = new byte[65536];
        long total = 0L;
        while (total < limit) {
            int want = (int) Math.min(buf.length, limit - total);
            int r = in.read(buf, 0, want);
            if (r < 0) break;
            out.write(buf, 0, r);
            if (md != null) md.update(buf, 0, r);
            total += r;
        }
        return total;
    }

    /**
     * Copy exactly {@code size} bytes and reject streams that are shorter or
     * longer than the declared entry size. ZipFile reports sizes from the
     * central directory; a crafted archive must not be able to smuggle extra
     * bytes past a checksum computed over a smaller declared entry.
     */
    private static long copyStrict(InputStream in, OutputStream out, MessageDigest md, long size)
            throws IOException {
        long n = copy(in, out, md, size);
        if (n != size) throw new IOException("entry is truncated");
        if (in.read() >= 0) throw new IOException("entry is larger than declared");
        return n;
    }

    private static void copyAtomic(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        File tmp = new File(parent, "." + dst.getName() + ".ac4tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                copyFile(src, out, src.length());
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(dst)) {
                dst.delete();
                if (!tmp.renameTo(dst)) throw new IOException("cannot replace " + dst);
            }
        } finally {
            tmp.delete();
        }
    }

    private static byte[] readBytes(File f, long max) throws IOException {
        if (f.length() > max) throw new IOException("file is too large");
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(f.length(), 65536));
        InputStream in = new BufferedInputStream(new FileInputStream(f));
        try {
            copy(in, out, null, max);
        } finally {
            in.close();
        }
        return out.toByteArray();
    }

    private static String readText(File f, long max) throws IOException {
        return new String(readBytes(f, max), StandardCharsets.UTF_8);
    }

    private static String readEntry(ZipFile zf, ZipEntry e, long max) throws IOException {
        return new String(readEntryBytes(zf, e, max), StandardCharsets.UTF_8);
    }

    private static byte[] readEntryBytes(ZipFile zf, ZipEntry e, long max) throws IOException {
        long declared = e.getSize();
        if (declared > max) throw new IOException("entry is too large: " + e.getName());
        long limit = declared >= 0 ? declared : max;
        InputStream in = zf.getInputStream(e);
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                (int) Math.min(limit, 65536));
        try {
            long n = copy(in, out, null, limit);
            if (n != limit) throw new IOException("entry is truncated: " + e.getName());
            if (in.read() >= 0) throw new IOException("entry is larger than declared: " + e.getName());
        } finally {
            in.close();
        }
        return out.toByteArray();
    }

    private static byte[] head(File f, int n) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[n];
            int r = in.read(b);
            if (r <= 0) return new byte[0];
            byte[] out = new byte[r];
            System.arraycopy(b, 0, out, 0, r);
            return out;
        } finally {
            in.close();
        }
    }

    private static boolean isZip(File f) {
        try {
            byte[] h = head(f, 4);
            return h.length >= 4 && h[0] == 'P' && h[1] == 'K';
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new BufferedInputStream(new FileInputStream(f));
        try {
            byte[] b = new byte[65536];
            int r;
            while ((r = in.read(b)) > 0) md.update(b, 0, r);
        } finally {
            in.close();
        }
        return hex(md.digest());
    }

    private static String sha256(byte[] b) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return sb.toString();
    }

    private static void writeBytes(File f, byte[] b) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(b);
            out.getFD().sync();
        } finally {
            out.close();
        }
    }

    private static void checkFreeSpace(Context c, long needed) throws IOException {
        StatFs st = new StatFs(c.getFilesDir().getAbsolutePath());
        long free = st.getAvailableBytes();
        if (free < needed) throw new IOException("not enough free space: " + fmtBytes(free));
    }

    private static void checkExternalFreeSpace(Context c, long needed) throws IOException {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) return;
        StatFs st = new StatFs(ext.getAbsolutePath());
        long free = st.getAvailableBytes();
        if (free < needed) throw new IOException("not enough space in shared storage: " + fmtBytes(free));
    }

    static JSONObject deviceJson() throws JSONException {
        JSONObject d = new JSONObject();
        d.put("model", Build.MODEL);
        d.put("manufacturer", Build.MANUFACTURER);
        d.put("device", Build.DEVICE);
        d.put("sdk", Build.VERSION.SDK_INT);
        d.put("release", Build.VERSION.RELEASE);
        d.put("pageSize", android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE));
        return d;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        try {
            f.delete();
        } catch (Throwable ignored) {
        }
    }

    private static void log(Context c, String s) {
        try {
            Diag.log(c, s + "\n");
        } catch (Throwable ignored) {
        }
    }
}
