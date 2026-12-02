package org.nxnative.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * Premium, dependency-free UI for the v1.4.0 Import / Export Data Manager.
 * All views are built in code (no resources, no AndroidX) so the APK manifest
 * and resources stay untouched.
 */
final class DataVaultUI {

    private static final int PANEL_TOP = 0xFF122033;
    private static final int PANEL_BOT = 0xFF090F18;
    private static final int CARD = 0x1AE2BE68;
    private static final int CARD_LINE = 0x33E2BE68;
    private static final int ROW = 0x14FFFFFF;
    private static final int ROW_LINE = 0x26E2BE68;
    private static final int GOLD = 0xFFE2BE68;
    private static final int GOLD_DIM = 0x99E2BE68;
    private static final int INK = 0xFFF4F7FB;
    private static final int MUTED = 0xFF9AA8BA;
    private static final int DANGER = 0xFFE07A6A;
    private static final int DARK = 0xFF101820;

    private static Dialog sProgress;

    private DataVaultUI() {
    }

    static void showHub(final Gamepad g) {
        final Activity a = activity(g != null ? g.getContext() : null);
        if (a == null) return;
        post(a, new Runnable() {
            @Override
            public void run() {
                try {
                    final Dialog d = base(a);
                    LinearLayout root = panel(a);
                    ScrollView scroll = new ScrollView(a);
                    scroll.setVerticalScrollBarEnabled(false);
                    LinearLayout content = new LinearLayout(a);
                    content.setOrientation(LinearLayout.VERTICAL);
                    content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 8));
                    scroll.addView(content, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    root.addView(scroll, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

                    header(a, content, t(a, "AC4 BLACK FLAG · DATA VAULT", "AC4 BLACK FLAG · ХРАНИЛИЩЕ"),
                            t(a, "Import / Export", "Импорт / Экспорт"),
                            t(a, "Settings · saves · backups · Android 16 ready",
                                    "Настройки · сохранения · копии · Android 16"));

                    statusCard(a, content);

                    row(a, content,
                            t(a, "Export to Downloads", "Экспорт в Загрузки"),
                            t(a, "Settings, touch layout, saves and logs → Download/AC4Mod",
                                    "Настройки, раскладка, сохранения и логи → Download/AC4Mod"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    doExport(a);
                                }
                            });

                    row(a, content,
                            t(a, "Import bundle", "Импорт набора"),
                            t(a, "Pick an AC4 data bundle from Downloads or any file manager",
                                    "Выберите набор AC4 из Загрузок или любого файлового менеджера"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    DataManager.startBundlePicker(a);
                                }
                            });

                    row(a, content,
                            t(a, "Create backup", "Создать копию"),
                            t(a, "Snapshot now; stored inside the app, no permission needed",
                                    "Снимок сейчас; хранится внутри приложения, без разрешений"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    doBackup(a);
                                }
                            });

                    row(a, content,
                            t(a, "Backups & rollback", "Копии и откат"),
                            DataManager.summary(a) + " · " + t(a, "restore any point", "восстановить любую точку"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    showBackups(a);
                                }
                            });

                    row(a, content,
                            t(a, "Custom file import", "Импорт своего файла"),
                            t(a, "JSON · XML · touch layout · any file (stored, never executed)",
                                    "JSON · XML · раскладка · любой файл (сохраняется, не запускается)"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    DataManager.startCustomPicker(a);
                                }
                            });

                    row(a, content,
                            t(a, "Imported files", "Импортированные файлы"),
                            DataManager.customItems(a).size() + " " + t(a, "stored files · view or delete",
                                    "сохранённых файлов · просмотр и удаление"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    showCustom(a);
                                }
                            });

                    row(a, content,
                            t(a, "Public Downloads", "Общедоступные Загрузки"),
                            t(a, "Browse, open, share or delete the exports in Download/AC4Mod",
                                    "Просмотр, открытие, отправка и удаление экспортов в Download/AC4Mod"),
                            new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    showDownloads(a);
                                }
                            });

                    footer(a, root, d);
                    d.setContentView(root);
                    if (!showSafely(a, d)) return;
                    style(d, 0.92f, 0.88f);
                } catch (Throwable t) {
                    toast(a, String.valueOf(t.getMessage()));
                }
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* Screens                                                             */
    /* ------------------------------------------------------------------ */

    private static void showBackups(final Activity a) {
        post(a, new Runnable() {
            @Override
            public void run() {
                List<DataManager.Backup> list = DataManager.backups(a);
                final Dialog d = base(a);
                LinearLayout root = panel(a);
                ScrollView scroll = new ScrollView(a);
                scroll.setVerticalScrollBarEnabled(false);
                LinearLayout content = new LinearLayout(a);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 8));
                scroll.addView(content, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                root.addView(scroll, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

                header(a, content, t(a, "LOCAL VAULT", "ЛОКАЛЬНОЕ ХРАНИЛИЩЕ"),
                        t(a, "Backups & rollback", "Копии и откат"),
                        list.size() + " " + t(a, list.size() == 1 ? "backup" : "backups",
                                list.size() == 1 ? "копия" : "копий")
                                + " · " + t(a, "inside the app", "внутри приложения"));

                final DataManager.Backup last = DataManager.lastImportBackup(a);
                row(a, content,
                        t(a, "Rollback last import", "Отменить последний импорт"),
                        last == null
                                ? t(a, "No pre-import backup yet", "Копии перед импортом пока нет")
                                : last.id + " · " + DataManager.fmtDate(last.created),
                        new Runnable() {
                            @Override
                            public void run() {
                                if (last == null) {
                                    toast(a, t(a, "Import something first.", "Сначала выполните импорт."));
                                    return;
                                }
                                confirm(a,
                                        t(a, "Roll back the last import?", "Отменить последний импорт?"),
                                        t(a, "Restore ", "Восстановить ") + last.id
                                                + t(a, "?\n\nCurrent data is snapshotted first. Fully restart the game afterwards.",
                                                "?\n\nТекущие данные сначала сохраняются. После отката полностью перезапустите игру."),
                                        t(a, "Roll back", "Отменить"), DANGER,
                                        new Runnable() {
                                            @Override
                                            public void run() {
                                                d.dismiss();
                                                progress(a, t(a, "Rolling back…", "Откат…"));
                                                DataManager.rollbackLastImport(a, new DataManager.Callback() {
                                                    @Override
                                                    public void done(final boolean ok, final String message) {
                                                        post(a, new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                dismissProgress();
                                                                message(a, ok ? t(a, "Rollback complete", "Откат выполнен")
                                                                        : t(a, "Rollback failed", "Ошибка отката"), message);
                                                            }
                                                        });
                                                    }
                                                });
                                            }
                                        },
                                        t(a, "Cancel", "Отмена"));
                            }
                        });

                if (list.isEmpty()) {
                    card(a, content, t(a, "No backups yet", "Копий пока нет"),
                            t(a, "Create one from the Data Vault hub before importing or updating.",
                                    "Создайте копию в хранилище перед импортом или обновлением."));
                }

                for (final DataManager.Backup b : list) {
                    String sub = typeLabel(a, b.type) + " · " + DataManager.fmtDate(b.created)
                            + " · " + b.files + " " + t(a, "files", "файлов")
                            + (b.bytes > 0 ? " · " + DataManager.fmtBytes(b.bytes) : "")
                            + (b.hasSaves ? " · " + t(a, "saves", "сохранения") : "");
                    View row = row(a, content, b.id, sub, new Runnable() {
                        @Override
                        public void run() {
                            confirm(a,
                                    t(a, "Restore this backup?", "Восстановить эту копию?"),
                                    b.id + "\n" + DataManager.fmtDate(b.created)
                                            + "\n\n" + t(a, "Current data is snapshotted first. Fully restart the game afterwards.",
                                            "Текущие данные сначала сохраняются. После восстановления полностью перезапустите игру."),
                                    t(a, "Restore", "Восстановить"), GOLD,
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            d.dismiss();
                                            progress(a, t(a, "Restoring…", "Восстановление…"));
                                            DataManager.restoreBackup(a, b, new DataManager.Callback() {
                                                @Override
                                                public void done(final boolean ok, final String message) {
                                                    post(a, new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            dismissProgress();
                                                            message(a, ok ? t(a, "Restore complete", "Восстановлено")
                                                                    : t(a, "Restore failed", "Ошибка восстановления"), message);
                                                        }
                                                    });
                                                }
                                            });
                                        }
                                    },
                                    t(a, "Cancel", "Отмена"));
                        }
                    });
                    row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override
                        public boolean onLongClick(View v) {
                            confirm(a,
                                    t(a, "Delete this backup?", "Удалить эту копию?"),
                                    b.id + "\n" + t(a, "This cannot be undone.", "Это действие необратимо."),
                                    t(a, "Delete", "Удалить"), DANGER,
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            d.dismiss();
                                            progress(a, t(a, "Deleting…", "Удаление…"));
                                            DataManager.deleteBackup(a, b, new DataManager.Callback() {
                                                @Override
                                                public void done(final boolean ok, final String message) {
                                                    post(a, new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            dismissProgress();
                                                            message(a, ok ? t(a, "Deleted", "Удалено")
                                                                    : t(a, "Delete failed", "Ошибка удаления"), message);
                                                        }
                                                    });
                                                }
                                            });
                                        }
                                    },
                                    t(a, "Cancel", "Отмена"));
                            return true;
                        }
                    });
                }

                footer(a, root, d);
                d.setContentView(root);
                if (!showSafely(a, d)) return;
                style(d, 0.92f, 0.88f);
            }
        });
    }

    private static void showDownloads(final Activity a) {
        progress(a, t(a, "Reading public Downloads…", "Чтение Загрузок…"));
        DataManager.listDownloads(a, new DataManager.DownloadsCallback() {
            @Override
            public void done(final List<DataManager.DownloadItem> items, final String error) {
                post(a, new Runnable() {
                    @Override
                    public void run() {
                        dismissProgress();
                        if (error != null) {
                            message(a, t(a, "Downloads unavailable", "Загрузки недоступны"), error);
                            return;
                        }
                        final Dialog d = base(a);
                        LinearLayout root = panel(a);
                        ScrollView scroll = new ScrollView(a);
                        scroll.setVerticalScrollBarEnabled(false);
                        LinearLayout content = new LinearLayout(a);
                        content.setOrientation(LinearLayout.VERTICAL);
                        content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 8));
                        scroll.addView(content, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        root.addView(scroll, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

                        header(a, content, t(a, "PUBLIC STORAGE", "ОБЩЕДОСТУПНОЕ ХРАНИЛИЩЕ"),
                                t(a, "Downloads", "Загрузки"),
                                "Download/" + DataManager.DOWNLOAD_SUBDIR + "/ · "
                                        + (items.isEmpty() ? t(a, "no exports", "экспортов нет")
                                        : items.size() + " " + t(a, "exports", "экспортов")));

                        if (items.isEmpty()) {
                            card(a, content, t(a, "No exports yet", "Экспортов пока нет"),
                                    t(a, "Use “Export to Downloads” in the Data Vault. Android 16 needs no storage permission for this.",
                                            "Используйте «Экспорт в Загрузки». Android 16 не требует разрешения на хранение."));
                        }

                        for (final DataManager.DownloadItem i : items) {
                            row(a, content, i.name,
                                    DataManager.fmtDate(i.date) + (i.bytes > 0 ? " · " + DataManager.fmtBytes(i.bytes) : ""),
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            downloadActions(a, d, i);
                                        }
                                    });
                        }

                        footer(a, root, d);
                        d.setContentView(root);
                        if (!showSafely(a, d)) return;
                        style(d, 0.92f, 0.88f);
                    }
                });
            }
        });
    }

    private static void downloadActions(final Activity a, final Dialog parent,
                                        final DataManager.DownloadItem item) {
        final Dialog d = base(a);
        LinearLayout root = panel(a);
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 18));
        root.addView(content);
        header(a, content, t(a, "EXPORT", "ЭКСПОРТ"), item.name,
                (item.bytes > 0 ? DataManager.fmtBytes(item.bytes) + " · " : "")
                        + DataManager.fmtDate(item.date));
        row(a, content, t(a, "Open", "Открыть"),
                t(a, "Hand the ZIP to an archive or file app", "Открыть ZIP в архиваторе или файловом менеджере"),
                new Runnable() {
                    @Override
                    public void run() {
                        d.dismiss();
                        parent.dismiss();
                        DataManager.openDownload(a, item);
                    }
                });
        row(a, content, t(a, "Share", "Отправить"),
                t(a, "Send the export to another app or device", "Отправить экспорт в другое приложение"),
                new Runnable() {
                    @Override
                    public void run() {
                        d.dismiss();
                        parent.dismiss();
                        DataManager.shareDownload(a, item);
                    }
                });
        row(a, content, t(a, "Delete", "Удалить"),
                t(a, "Remove it from public Downloads", "Удалить из общедоступных Загрузок"),
                new Runnable() {
                    @Override
                    public void run() {
                        d.dismiss();
                        confirm(a, t(a, "Delete this export?", "Удалить этот экспорт?"),
                                item.name + "\n" + t(a, "This cannot be undone.", "Это действие необратимо."),
                                t(a, "Delete", "Удалить"), DANGER, new Runnable() {
                                    @Override
                                    public void run() {
                                        parent.dismiss();
                                        progress(a, t(a, "Deleting…", "Удаление…"));
                                        DataManager.deleteDownload(a, item, new DataManager.Callback() {
                                            @Override
                                            public void done(final boolean ok, final String s) {
                                                post(a, new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        dismissProgress();
                                                        message(a, ok ? t(a, "Deleted", "Удалено")
                                                                : t(a, "Delete failed", "Ошибка удаления"), s);
                                                    }
                                                });
                                            }
                                        });
                                    }
                                }, t(a, "Cancel", "Отмена"));
                    }
                });
        footer(a, root, d);
        d.setContentView(root);
        if (!showSafely(a, d)) return;
        style(d, 0.92f, 0.62f);
    }

    private static void showCustom(final Activity a) {
        final List<DataManager.CustomItem> list = DataManager.customItems(a);
        final Dialog d = base(a);
        LinearLayout root = panel(a);
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 8));
        scroll.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        header(a, content, t(a, "CUSTOM IMPORTS", "СВОИ ФАЙЛЫ"),
                t(a, "Imported files", "Импортированные файлы"),
                list.size() + " " + t(a, list.size() == 1 ? "file" : "files", "файлов")
                        + " · " + t(a, "stored, never executed", "сохранены, не запускаются"));

        if (list.isEmpty()) {
            card(a, content, t(a, "Nothing imported yet", "Пока ничего не импортировано"),
                    t(a, "Custom files are copied into the app's private import folder. JSON/XML settings and touch layouts can also be applied.",
                            "Файлы копируются в приватную папку импорта. JSON/XML настройки и раскладки также можно применить."));
        }
        for (final DataManager.CustomItem i : list) {
            View row = row(a, content, i.name,
                    DataManager.fmtDate(i.date) + " · " + DataManager.fmtBytes(i.bytes),
                    new Runnable() {
                        @Override
                        public void run() {
                            showCustomDetails(a, d, i);
                        }
                    });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirm(a, t(a, "Delete this imported file?", "Удалить этот файл?"),
                            i.name + "\n" + t(a, "This cannot be undone.", "Это действие необратимо."),
                            t(a, "Delete", "Удалить"), DANGER, new Runnable() {
                                @Override
                                public void run() {
                                    d.dismiss();
                                    progress(a, t(a, "Deleting…", "Удаление…"));
                                    DataManager.deleteCustom(a, i, new DataManager.Callback() {
                                        @Override
                                        public void done(final boolean ok, final String s) {
                                            post(a, new Runnable() {
                                                @Override
                                                public void run() {
                                                    dismissProgress();
                                                    message(a, ok ? t(a, "Deleted", "Удалено")
                                                            : t(a, "Delete failed", "Ошибка удаления"), s);
                                                }
                                            });
                                        }
                                    });
                                }
                            }, t(a, "Cancel", "Отмена"));
                    return true;
                }
            });
        }
        footer(a, root, d);
        d.setContentView(root);
        if (!showSafely(a, d)) return;
        style(d, 0.92f, 0.88f);
    }

    private static void showCustomDetails(final Activity a, final Dialog parent,
                                          final DataManager.CustomItem i) {
        final Dialog d = base(a);
        LinearLayout root = panel(a);
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 18));
        root.addView(content);
        header(a, content, t(a, "CUSTOM IMPORT", "СВОЙ ФАЙЛ"), i.name,
                DataManager.fmtBytes(i.bytes) + " · " + DataManager.fmtDate(i.date));
        card(a, content, t(a, "Stored at", "Путь"), i.dir.getAbsolutePath());
        row(a, content, t(a, "Close", "Закрыть"), t(a, "Back to the import list", "Назад к списку"),
                new Runnable() {
                    @Override
                    public void run() {
                        d.dismiss();
                    }
                });
        footer(a, root, d);
        d.setContentView(root);
        if (!showSafely(a, d)) return;
        style(d, 0.92f, 0.7f);
    }

    static void showPreview(final Activity a, final DataManager.Preview p) {
        post(a, new Runnable() {
            @Override
            public void run() {
                final Dialog d = base(a);
                final boolean[] applied = {false};
                d.setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        if (!applied[0]) p.cleanup();
                    }
                });
                LinearLayout root = panel(a);
                ScrollView scroll = new ScrollView(a);
                scroll.setVerticalScrollBarEnabled(false);
                final LinearLayout content = new LinearLayout(a);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 8));
                scroll.addView(content, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                root.addView(scroll, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

                header(a, content, t(a, "IMPORT PREVIEW", "ПРЕДПРОСМОТР ИМПОРТА"),
                        p.kindLabel(a), p.name + " · " + DataManager.fmtBytes(p.bytes));

                String created = "—";
                if (p.manifest != null) {
                    created = DataManager.fmtDate(p.manifest.optLong("created", 0L));
                    String app = p.manifest.optString("appVersion", DataManager.APP_VERSION);
                    card(a, content, t(a, "Bundle", "Набор"),
                            p.entries.size() + " " + t(a, "files", "файлов")
                                    + " · " + created + " · v" + app
                                    + (p.hasSaves ? " · " + t(a, "contains saves", "содержит сохранения") : ""));
                } else {
                    card(a, content, t(a, "File", "Файл"), created + " · " + (p.note == null ? "" : p.note));
                }

                if (p.plan != null) {
                    card(a, content, t(a, "Settings", "Настройки"),
                            p.plan.values + " " + t(a, "values will be applied", "значений будет применено")
                                    + "\n" + t(a, "A rollback point is created automatically.",
                                    "Точка отката создаётся автоматически."));
                } else if (!TextUtils.isEmpty(p.note)) {
                    card(a, content, t(a, "Note", "Примечание"), p.note);
                }

                if (p.hasSaves) {
                    card(a, content, t(a, "Save data", "Сохранения"),
                            t(a, "Save folders are staged safely and installed at the next game start. Do not continue the current session.",
                                    "Папки сохранений безопасно подготовлены и будут установлены при следующем запуске игры. Не продолжайте текущую сессию."));
                }

                LinearLayout buttons = new LinearLayout(a);
                buttons.setOrientation(LinearLayout.HORIZONTAL);
                buttons.setPadding(0, dp(a, 10), 0, 0);
                TextView cancel = button(a, t(a, "Cancel", "Отмена"), false);
                cancel.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        p.cleanup();
                        d.dismiss();
                    }
                });
                TextView go = button(a, t(a, "Back up & import", "Копия и импорт"), true);
                go.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        applied[0] = true;
                        d.dismiss();
                        progress(a, t(a, "Backing up current data…", "Сохранение текущих данных…"));
                        DataManager.applyImport(a, p, new DataManager.Callback() {
                            @Override
                            public void done(final boolean ok, final String s) {
                                post(a, new Runnable() {
                                    @Override
                                    public void run() {
                                        dismissProgress();
                                        message(a, ok ? t(a, "Import complete", "Импорт завершён")
                                                : t(a, "Import failed", "Ошибка импорта"), s);
                                    }
                                });
                            }
                        });
                    }
                });
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp2.leftMargin = dp(a, 10);
                buttons.addView(cancel, lp1);
                buttons.addView(go, lp2);
                content.addView(buttons);
                footer(a, root, d);
                d.setContentView(root);
                if (!showSafely(a, d)) {
                    p.cleanup();
                    return;
                }
                style(d, 0.92f, 0.88f);
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* Dialogs                                                             */
    /* ------------------------------------------------------------------ */

    static void showMessage(Activity a, String title, String body) {
        post(a, new Runnable() {
            @Override
            public void run() {
                Dialog d = base(a);
                LinearLayout root = panel(a);
                LinearLayout content = new LinearLayout(a);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 18));
                root.addView(content);
                header(a, content, t(a, "AC4 DATA VAULT", "ХРАНИЛИЩЕ AC4"), title, "");
                card(a, content, "", body == null ? "" : body);
                TextView close = button(a, t(a, "Close", "Закрыть"), true);
                close.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        d.dismiss();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(a, 12);
                content.addView(close, lp);
                d.setContentView(root);
                if (!showSafely(a, d)) return;
                style(d, 0.9f, 0.62f);
            }
        });
    }

    static void confirm(final Activity a, final String title, final String body,
                        final String positive, final int positiveColor,
                        final Runnable onPositive, final String negative) {
        post(a, new Runnable() {
            @Override
            public void run() {
                final Dialog d = base(a);
                LinearLayout root = panel(a);
                LinearLayout content = new LinearLayout(a);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setPadding(dp(a, 20), dp(a, 18), dp(a, 20), dp(a, 18));
                root.addView(content);
                header(a, content, t(a, "CONFIRM", "ПОДТВЕРДИТЕ"), title, "");
                card(a, content, "", body == null ? "" : body);
                LinearLayout buttons = new LinearLayout(a);
                buttons.setOrientation(LinearLayout.HORIZONTAL);
                buttons.setPadding(0, dp(a, 12), 0, 0);
                TextView no = button(a, negative, false);
                no.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        d.dismiss();
                    }
                });
                TextView yes = button(a, positive, true);
                yes.setTextColor(positiveColor == DANGER ? DANGER : DARK);
                yes.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        d.dismiss();
                        if (onPositive != null) onPositive.run();
                    }
                });
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp2.leftMargin = dp(a, 10);
                buttons.addView(no, lp1);
                buttons.addView(yes, lp2);
                content.addView(buttons);
                d.setContentView(root);
                if (!showSafely(a, d)) return;
                style(d, 0.9f, 0.62f);
            }
        });
    }

    static void showProgress(Activity a, String text) {
        progress(a, text);
    }

    static void progress(Activity a, final String text) {
        post(a, new Runnable() {
            @Override
            public void run() {
                dismissProgress();
                Dialog d = new Dialog(a);
                d.requestWindowFeature(Window.FEATURE_NO_TITLE);
                d.setCancelable(false);
                LinearLayout root = panel(a);
                LinearLayout content = new LinearLayout(a);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setGravity(Gravity.CENTER);
                content.setPadding(dp(a, 20), dp(a, 22), dp(a, 20), dp(a, 22));
                root.addView(content);
                ProgressBar bar = new ProgressBar(a);
                bar.setIndeterminate(true);
                content.addView(bar, new LinearLayout.LayoutParams(dp(a, 42), dp(a, 42)));
                TextView tv = text(a, text, 14f, INK, true);
                tv.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(a, 12);
                content.addView(tv, lp);
                d.setContentView(root);
                if (!showSafely(a, d)) return;
                style(d, 0.86f, 0.36f);
                sProgress = d;
            }
        });
    }

    static void dismissProgress() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    dismissProgress();
                }
            });
            return;
        }
        if (sProgress != null) {
            try {
                sProgress.dismiss();
            } catch (Throwable ignored) {
            }
            sProgress = null;
        }
    }

    /* ------------------------------------------------------------------ */
    /* Actions                                                             */
    /* ------------------------------------------------------------------ */

    private static void doExport(final Activity a) {
        progress(a, t(a, "Building the data bundle…", "Сборка набора данных…"));
        DataManager.exportToDownloads(a, new DataManager.Callback() {
            @Override
            public void done(final boolean ok, final String message) {
                post(a, new Runnable() {
                    @Override
                    public void run() {
                        dismissProgress();
                        if (ok) {
                            message(a, t(a, "Export saved", "Экспорт сохранён"), message);
                        } else if (DataManager.hasPendingExport()) {
                            confirm(a, t(a, "Public Downloads unavailable", "Загрузки недоступны"),
                                    message + "\n\n" + t(a, "You can save the same bundle through the system file picker instead.",
                                            "Тот же набор можно сохранить через системный выбор файла."),
                                    t(a, "Choose location", "Выбрать место"), GOLD,
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            DataManager.startCreateDocument(a, new DataManager.Callback() {
                                                @Override
                                                public void done(final boolean ok2, final String s2) {
                                                    if (!ok2) {
                                                        post(a, new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                message(a, t(a, "Cannot save", "Не удалось сохранить"), s2);
                                                            }
                                                        });
                                                    }
                                                }
                                            });
                                        }
                                    },
                                    t(a, "Cancel", "Отмена"));
                        } else {
                            message(a, t(a, "Export failed", "Ошибка экспорта"), message);
                        }
                    }
                });
            }
        });
    }

    private static void doBackup(final Activity a) {
        progress(a, t(a, "Creating a backup…", "Создание копии…"));
        DataManager.createBackup(a, "manual", new DataManager.Callback() {
            @Override
            public void done(final boolean ok, final String message) {
                post(a, new Runnable() {
                    @Override
                    public void run() {
                        dismissProgress();
                        message(a, ok ? t(a, "Backup created", "Копия создана")
                                : t(a, "Backup failed", "Ошибка копии"), message);
                    }
                });
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* View construction                                                   */
    /* ------------------------------------------------------------------ */

    static void toast(Context c, String s) {
        try {
            Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }

    static Activity activity(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            Context base = ((ContextWrapper) c).getBaseContext();
            if (base == c || base == null) break;
            c = base;
        }
        return c instanceof Activity ? (Activity) c : null;
    }

    private static void header(Activity a, LinearLayout content, String caps,
                               String title, String subtitle) {
        TextView cap = text(a, caps, 9.5f, GOLD, true);
        cap.setLetterSpacing(0.18f);
        content.addView(cap);
        TextView t = text(a, title, 23f, INK, true);
        t.setPadding(0, dp(a, 5), 0, 0);
        content.addView(t);
        if (!TextUtils.isEmpty(subtitle)) {
            TextView s = text(a, subtitle, 11.5f, MUTED, false);
            s.setPadding(0, dp(a, 4), 0, 0);
            content.addView(s);
        }
        View rule = new View(a);
        rule.setBackgroundColor(0x66E2BE68);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 1));
        lp.topMargin = dp(a, 12);
        lp.bottomMargin = dp(a, 8);
        content.addView(rule, lp);
    }

    private static void statusCard(Activity a, LinearLayout content) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(a, CARD, 14f, CARD_LINE));
        card.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 2);
        lp.bottomMargin = dp(a, 6);
        content.addView(card, lp);
        TextView caps = text(a, t(a, "LOCAL BACKUPS", "ЛОКАЛЬНЫЕ КОПИИ"), 9f, GOLD_DIM, true);
        caps.setLetterSpacing(0.14f);
        card.addView(caps);
        card.addView(text(a, DataManager.summary(a), 14f, INK, true));
        String free = "";
        try {
            StatFs st = new StatFs(a.getFilesDir().getAbsolutePath());
            free = t(a, "Free ", "Свободно ") + DataManager.fmtBytes(st.getAvailableBytes());
        } catch (Throwable ignored) {
        }
        String trust = t(a, "Public Downloads via MediaStore · no storage permission",
                "Загрузки через MediaStore · без разрешения на хранение");
        card.addView(text(a, free + " · " + trust, 10f, MUTED, false));
    }

    private static View row(Activity a, LinearLayout parent, String title, String subtitle,
                            Runnable onClick) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed},
                round(a, 0x33E2BE68, 14f, GOLD_DIM));
        bg.addState(new int[]{android.R.attr.state_focused},
                round(a, 0x26E2BE68, 14f, GOLD_DIM));
        bg.addState(new int[]{}, round(a, ROW, 14f, ROW_LINE));
        row.setBackground(bg);
        row.setPadding(dp(a, 14), dp(a, 11), dp(a, 12), dp(a, 11));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(TextUtils.isEmpty(subtitle) ? title : title + ". " + subtitle);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 8);
        parent.addView(row, lp);
        LinearLayout textCol = new LinearLayout(a);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(text(a, title, 15f, INK, true));
        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = text(a, subtitle, 11f, MUTED, false);
            sub.setPadding(0, dp(a, 3), dp(a, 6), 0);
            textCol.addView(sub);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chev = text(a, "›", 24f, GOLD, true);
        chev.setPadding(dp(a, 6), 0, 0, 0);
        row.addView(chev);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onClick != null) onClick.run();
            }
        });
        return row;
    }

    private static void card(Activity a, LinearLayout parent, String title, String body) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(a, CARD, 14f, CARD_LINE));
        card.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 8);
        parent.addView(card, lp);
        if (!TextUtils.isEmpty(title)) {
            TextView caps = text(a, title.toUpperCase(Locale.ROOT), 9f, GOLD_DIM, true);
            caps.setLetterSpacing(0.12f);
            card.addView(caps);
        }
        TextView tv = text(a, body == null ? "" : body, 12f, INK, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(0, dp(a, 4), 0, 0);
        card.addView(tv);
    }

    private static void footer(Activity a, LinearLayout root, final Dialog d) {
        LinearLayout footer = new LinearLayout(a);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(a, 20), dp(a, 10), dp(a, 20), dp(a, 16));
        TextView note = text(a,
                t(a, "Exports use Android's public Downloads. Backups stay inside the app. No storage permission is requested.",
                        "Экспорт использует общедоступные Загрузки. Копии остаются внутри приложения. Разрешение на хранение не запрашивается."),
                9.5f, MUTED, false);
        note.setLineSpacing(0f, 1.15f);
        footer.addView(note);
        TextView close = button(a, t(a, "Close", "Закрыть"), true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 10);
        footer.addView(close, lp);
        root.addView(footer);
    }

    private static Dialog base(Activity a) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCanceledOnTouchOutside(true);
        return d;
    }

    private static LinearLayout panel(Activity a) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{PANEL_TOP, PANEL_BOT});
        gd.setCornerRadius(dp(a, 20));
        gd.setStroke(dp(a, 1), GOLD_DIM);
        root.setBackground(gd);
        root.setClipToOutline(true);
        return root;
    }

    private static void style(Dialog d, float widthFactor, float heightFactor) {
        try {
            Window w = d.getWindow();
            if (w == null) return;
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.78f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(0xFF070B10);
            w.setNavigationBarColor(0xFF070B10);
            w.setGravity(Gravity.CENTER);

            Context c = d.getContext();
            int screenW = c.getResources().getDisplayMetrics().widthPixels;
            int screenH = c.getResources().getDisplayMetrics().heightPixels;
            int safeL = 0, safeT = 0, safeR = 0, safeB = 0;
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
                    if (wm != null) {
                        WindowMetrics metrics = wm.getCurrentWindowMetrics();
                        Rect b = metrics.getBounds();
                        screenW = b.width();
                        screenH = b.height();
                    }
                }
                WindowInsets wi = w.getDecorView().getRootWindowInsets();
                if (wi != null) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        Insets i = wi.getInsets(WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout());
                        safeL = i.left;
                        safeT = i.top;
                        safeR = i.right;
                        safeB = i.bottom;
                    } else {
                        safeL = wi.getSystemWindowInsetLeft();
                        safeT = wi.getSystemWindowInsetTop();
                        safeR = wi.getSystemWindowInsetRight();
                        safeB = wi.getSystemWindowInsetBottom();
                    }
                }
            } catch (Throwable ignored) {
                // Older OEMs may throw; the display metrics fallback stays safe.
            }

            int margin = dp(c, 10);
            int availW = Math.max(1, screenW - safeL - safeR - 2 * margin);
            int availH = Math.max(1, screenH - safeT - safeB - 2 * margin);
            int width = Math.min(availW,
                    Math.max((int) (availW * widthFactor), dp(c, 300)));
            int height = Math.min(availH,
                    Math.max((int) (availH * heightFactor), dp(c, 240)));
            w.setLayout(Math.max(1, width), Math.max(1, height));

            View decor = w.getDecorView();
            decor.setAlpha(0f);
            decor.animate().alpha(1f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).start();
        } catch (Throwable ignored) {
        }
    }

    private static TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(s == null ? "" : s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        v.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        v.setLineSpacing(0f, 1.15f);
        return v;
    }

    private static TextView button(Context c, String s, boolean primary) {
        TextView v = text(c, s, 14f, primary ? DARK : GOLD, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        v.setMinimumHeight(dp(c, 46));
        v.setBackground(primary ? round(c, GOLD, 14f, 0) : round(c, 0x14FFFFFF, 14f, GOLD_DIM));
        v.setClickable(true);
        v.setFocusable(true);
        return v;
    }

    private static GradientDrawable round(Context c, int fill, float radius, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(c, radius));
        if (stroke != 0) gd.setStroke(dp(c, 1), stroke);
        return gd;
    }

    private static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    private static String typeLabel(Context c, String type) {
        if ("pre-import".equals(type)) return t(c, "Before import", "Перед импортом");
        if ("pre-rollback".equals(type)) return t(c, "Before restore", "Перед восстановлением");
        return t(c, "Manual", "Вручную");
    }

    private static String t(Context c, String en, String ru) {
        return DataManager.t(c, en, ru);
    }

    private static boolean showSafely(Activity a, Dialog d) {
        try {
            if (a == null || a.isFinishing() || a.isChangingConfigurations()
                    || (Build.VERSION.SDK_INT >= 17 && a.isDestroyed())) {
                try {
                    d.dismiss();
                } catch (Throwable ignored) {
                }
                return false;
            }
            d.show();
            return true;
        } catch (Throwable t) {
            try {
                d.dismiss();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private static void post(final Activity a, final Runnable r) {
        if (a == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                if (a.isFinishing()) return;
                if (Build.VERSION.SDK_INT >= 17 && a.isDestroyed()) return;
            } catch (Throwable ignored) {
            }
            r.run();
        } else {
            a.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    post(a, r);
                }
            });
        }
    }

    private static void message(Activity a, String title, String body) {
        showMessage(a, title, body);
    }
}
