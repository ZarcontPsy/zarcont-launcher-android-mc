package dev.horizonlab.horizon;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Contenido: our own skin hub (3D gallery from MineSkin, player lookup on Mojang, saved library,
 * official capes, skin mixer) and Horizon mods, resource packs and shaders from Horizon's signed
 * registry and Modrinth, with automatic updates. Built for low-end phones: nothing is fetched
 * until the page is opened, rows recycle, previews render one at a time into a small LRU,
 * searches are paged and every download is streamed to a .part file with its checksum checked.
 */
final class ContentPage {
    private static final int K_SKINS = 0, K_MODS = 1, K_PACKS = 2, K_SHADERS = 3, K_INSTALLED = 4;
    private static final int ST_GALLERY = 0, ST_PLAYER = 1, ST_LIBRARY = 2, ST_CAPES = 3, ST_EDITOR = 4;
    private static final String[] MR_ORDERS = {"relevance", "downloads", "newest", "updated"};
    private static final String[] REG_ORDERS = {"downloads", "stars", "updated", "name"};

    private final ProfileActivity host;
    private final Activity a;
    private final File home, internal, cacheDir;
    private final ContentStore store;
    private final SkinStore skins;
    private final ImageCache images;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService net, dl, prev;
    private SharedPreferences prefs;

    private int kind = K_SKINS;
    private int skinTab = ST_GALLERY;
    private int source = 0;
    private String mrOrder = "relevance", regOrder = "downloads", query = "";
    private int generation = 0, offset = 0;
    private boolean hasMore = false, loading = false, started = false, updating = false;
    private String updatesInfo = "";
    private String skinAfter;
    private List<SkinSources.Cape> capes;
    private final List<Object> items = new ArrayList<>();
    private final Map<String, Object> cache = new LinkedHashMap<String, Object>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
            return size() > 24;
        }
    };
    private final Map<String, String> busy = new HashMap<>();
    private final Map<String, String> pending = new HashMap<>();
    private final Map<String, String> revoked = new HashMap<>();

    // Preview caches for the skin hub (3D renders drawn by SkinPainter, cape pictures).
    private final LruCache<String, Bitmap> skinPrev = new LruCache<String, Bitmap>(6 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    private final Set<String> prevBusy = Collections.synchronizedSet(new HashSet<String>());
    private final Map<String, List<WeakReference<ImageView>>> prevWait = new HashMap<>();

    private LinearLayout root, filtersRow, searchRow, installedBar;
    private HorizontalScrollView filtersScroll, kindsScroll;
    private EditText searchField;
    private TextView status, updatesText;
    private ListView list;
    private Button autoBtn, checkBtn, clearBtn;
    private ContentAdapter adapter;
    private final List<Button> kindPills = new ArrayList<>();
    private final List<Button> filterPills = new ArrayList<>();

    static final class More {}

    static final class RegRow {
        HorizonRegistry.Project p;
        HorizonRegistry.Version v;
        String kindGroup, key;
    }

    static final class MsRow {
        SkinSources.MsSkin s;
    }

    static final class PlayerRow {
        SkinSources.Player p;
    }

    static final class LibRow {
        SkinStore.Saved s;
    }

    static final class CapeRow {
        SkinSources.Cape c;
        boolean active;
    }

    static final class CapeOffRow {
        String name;
    }

    static final class EditorRow {}
    static final class WardrobeRow {}

    private interface SkinBytes {
        byte[] load() throws Exception;
    }

    ContentPage(ProfileActivity host, File home) {
        this.host = host;
        this.a = host;
        this.home = home;
        this.internal = host.getFilesDir();
        this.cacheDir = new File(host.getCacheDir(), "content");
        this.store = new ContentStore(internal);
        this.skins = new SkinStore(internal, host.getCacheDir());
        this.images = ImageCache.get(host);
        this.net = Executors.newSingleThreadExecutor(r -> daemon(r, "horizon-content-net"));
        this.dl = Executors.newSingleThreadExecutor(r -> daemon(r, "horizon-content-dl"));
        this.prev = Executors.newSingleThreadExecutor(r -> daemon(r, "horizon-skin-prev"));
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    // ------------------------------------------------------------------ build

    View build() {
        prefs = a.getSharedPreferences("content", Context.MODE_PRIVATE);
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(a, 2), Ui.dp(a, 2), Ui.dp(a, 2), Ui.dp(a, 6));

        TextView title = Ui.display(a, Ui.t("Контент", "Contenido"), 26, Ui.TEXT);
        root.addView(title);
        TextView sub = Ui.text(a, Ui.t("Скины (3D, редактор, плащи) · моды, ресурспаки и шейдеры Zarcont y Modrinth",
                "Skins (3D, editor, capas) · mods, resource packs y shaders de Zarcont y Modrinth"), 11, Ui.TEXT_BODY, false);
        sub.setMaxLines(2);
        root.addView(sub, Ui.gap(a, 2));

        kindsScroll = new HorizontalScrollView(a);
        kindsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout kindsRow = new LinearLayout(a);
        kindsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] kinds = {
            Ui.t("Скины", "Skins"), Ui.t("Моды", "Mods"), Ui.t("Ресурспаки", "Recursos"),
            Ui.t("Шейдеры", "Shaders"), Ui.t("Установлено", "Instalados")
        };
        for (int i = 0; i < kinds.length; i++) {
            final int index = i;
            Button b = pill(kinds[i], i == kind, () -> setKind(index));
            kindPills.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = Ui.dp(a, 5);
            kindsRow.addView(b, lp);
        }
        kindsScroll.addView(kindsRow);
        root.addView(kindsScroll, Ui.gap(a, 9));

        filtersScroll = new HorizontalScrollView(a);
        filtersScroll.setHorizontalScrollBarEnabled(false);
        filtersRow = new LinearLayout(a);
        filtersRow.setOrientation(LinearLayout.HORIZONTAL);
        filtersScroll.addView(filtersRow);
        root.addView(filtersScroll, Ui.gap(a, 6));

        searchRow = new LinearLayout(a);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchField = Ui.field(a, "");
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                searchFromField();
                return true;
            }
            return false;
        });
        searchRow.addView(searchField, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button go = Ui.button(a, Ui.t("Найти", "Buscar"), false);
        go.setTextSize(12);
        go.setMinHeight(Ui.dp(a, 40));
        go.setMinimumHeight(Ui.dp(a, 40));
        go.setPadding(Ui.dp(a, 10), Ui.dp(a, 6), Ui.dp(a, 10), Ui.dp(a, 6));
        go.setOnClickListener(v -> searchFromField());
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(Ui.dp(a, 80), LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.leftMargin = Ui.dp(a, 6);
        searchRow.addView(go, glp);
        root.addView(searchRow, Ui.gap(a, 7));

        installedBar = new LinearLayout(a);
        installedBar.setOrientation(LinearLayout.VERTICAL);
        installedBar.setVisibility(View.GONE);
        LinearLayout barRow = new LinearLayout(a);
        barRow.setOrientation(LinearLayout.HORIZONTAL);
        barRow.setGravity(Gravity.CENTER_VERTICAL);
        checkBtn = Ui.button(a, "", true);
        checkBtn.setTextSize(12);
        checkBtn.setMinHeight(Ui.dp(a, 40));
        checkBtn.setMinimumHeight(Ui.dp(a, 40));
        checkBtn.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6));
        checkBtn.setOnClickListener(v -> checkUpdates(true));
        barRow.addView(checkBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f));
        autoBtn = Ui.button(a, "", false);
        autoBtn.setTextSize(12);
        autoBtn.setMinHeight(Ui.dp(a, 40));
        autoBtn.setMinimumHeight(Ui.dp(a, 40));
        autoBtn.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6));
        autoBtn.setOnClickListener(v -> {
            prefs.edit().putBoolean("auto_update", !autoOn()).apply();
            updateInstalledBar();
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        alp.leftMargin = Ui.dp(a, 7);
        barRow.addView(autoBtn, alp);
        clearBtn = Ui.button(a, Ui.t("Удалить всё", "Desinstalar todo"), false);
        clearBtn.setTextSize(12);
        clearBtn.setMinHeight(Ui.dp(a, 40));
        clearBtn.setMinimumHeight(Ui.dp(a, 40));
        clearBtn.setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6));
        clearBtn.setOnClickListener(v -> confirmRemoveAll());
        LinearLayout.LayoutParams clrp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f);
        clrp.leftMargin = Ui.dp(a, 7);
        barRow.addView(clearBtn, clrp);
        installedBar.addView(barRow);
        updatesText = Ui.text(a, "", 12, Ui.TEXT_BODY, false);
        updatesText.setMaxLines(3);
        installedBar.addView(updatesText, Ui.gap(a, 5));
        root.addView(installedBar, Ui.gap(a, 7));

        status = Ui.text(a, "", 12, Ui.MUTED, false);
        status.setMaxLines(3);
        root.addView(status, Ui.gap(a, 6));

        list = new ListView(a);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(new ColorDrawable(0));
        list.setCacheColorHint(0);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(a, 3), 0, Ui.dp(a, 4));
        adapter = new ContentAdapter();
        list.setAdapter(adapter);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        llp.topMargin = Ui.dp(a, 2);
        root.addView(list, llp);

        refreshKindPills();
        rebuildFilters();
        updateSearchVisibility();
        updateInstalledBar();
        return root;
    }

    // ------------------------------------------------------------------ pills

    private Button pill(String text, boolean on, Runnable click) {
        Button b = new Button(a);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(Ui.dp(a, 32));
        b.setMinimumHeight(Ui.dp(a, 32));
        b.setPadding(Ui.dp(a, 11), Ui.dp(a, 5), Ui.dp(a, 11), Ui.dp(a, 5));
        b.setSingleLine(true);
        stylePill(b, on);
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private void stylePill(Button b, boolean on) {
        b.setBackground(Ui.ripple(on ? Ui.rounded(a, 0x336B4BFF, 0x996B4BFF, 100) : Ui.rounded(a, 0x1AFFFFFF, Ui.STROKE_SOFT, 100), 100, a));
        b.setBackgroundTintList(null);
        b.setTextColor(on ? Ui.TEXT : Ui.TEXT_BODY);
        b.setTypeface(on ? Ui.semi(a) : Ui.medium(a));
    }

    private void refreshKindPills() {
        for (int i = 0; i < kindPills.size(); i++) stylePill(kindPills.get(i), i == kind);
    }

    private void rebuildFilters() {
        filtersRow.removeAllViews();
        filterPills.clear();
        if (kind == K_SKINS) {
            String[] tabs = {
                Ui.t("Галерея", "Galería"), Ui.t("Игрок", "Jugador"), Ui.t("Библиотека", "Biblioteca"),
                Ui.t("Плащи", "Capes"), Ui.t("Редактор", "Editor")
            };
            for (int i = 0; i < tabs.length; i++) {
                final int tab = i;
                addFilterPill(tabs[i], i == skinTab, () -> {
                    if (skinTab == tab) return;
                    skinTab = tab;
                    query = "";
                    if (searchField != null) searchField.setText("");
                    rebuildFilters();
                    updateSearchVisibility();
                    startSearch(true);
                });
            }
            if (skinTab == ST_CAPES) {
                addFilterPill(Ui.t("Импорт PNG…", "Importar PNG…"), false, () -> host.pickCapePng());
            }
        } else if (kind == K_MODS) {
            addOrderPills(false);
        } else if (kind == K_PACKS || kind == K_SHADERS) {
            addFilterPill("Zarcont", source == 0, () -> {
                if (source != 0) {
                    source = 0;
                    rebuildFilters();
                    startSearch(true);
                }
            });
            addFilterPill("Modrinth", source == 1, () -> {
                if (source != 1) {
                    source = 1;
                    rebuildFilters();
                    startSearch(true);
                }
            });
            addOrderPills(source == 1);
        }
        filtersScroll.setVisibility(filtersRow.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void addOrderPills(boolean modrinth) {
        String[] values = modrinth ? MR_ORDERS : REG_ORDERS;
        String[] labels = modrinth
                ? new String[] {Ui.t("Релевантность", "Relevancia"), Ui.t("Загрузки", "Descargas"), Ui.t("Новые", "Recientes"), Ui.t("Обновлённые", "Actualizados")}
                : new String[] {Ui.t("Загрузки", "Descargas"), Ui.t("Звёзды", "Estrellas"), Ui.t("Обновлённые", "Recientes"), "A–Z"};
        String current = modrinth ? mrOrder : regOrder;
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            addFilterPill(labels[i], value.equals(current), () -> {
                if (modrinth) mrOrder = value;
                else regOrder = value;
                rebuildFilters();
                startSearch(true);
            });
        }
    }

    private void addFilterPill(String label, boolean on, Runnable click) {
        final Button b = pill(label, on, click);
        filterPills.add(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (filtersRow.getChildCount() > 0) lp.leftMargin = Ui.dp(a, 5);
        filtersRow.addView(b, lp);
    }

    private void updateSearchVisibility() {
        boolean show;
        if (kind == K_INSTALLED || kind == K_SKINS) {
            show = kind == K_SKINS && skinTab == ST_PLAYER;
        } else {
            show = true;
        }
        searchRow.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        if (kind == K_SKINS) searchField.setHint(Ui.t("Ник игрока (например, Notch)…", "Nombre de jugador (ej. Notch)…"));
        else if (kind == K_MODS) searchField.setHint(Ui.t("Поиск модов…", "Buscar mods…"));
        else if (kind == K_PACKS) searchField.setHint(Ui.t("Поиск ресурспаков…", "Buscar resource packs…"));
        else searchField.setHint(Ui.t("Поиск шейдеров…", "Buscar shaders…"));
    }

    // ------------------------------------------------------------------ tabs and search

    void onShown() {
        if (!started) {
            started = true;
            startSearch(true);
        } else if (kind == K_INSTALLED) {
            refreshInstalled();
        } else if (kind == K_SKINS && skinTab == ST_LIBRARY) {
            startSearch(true);
        }
    }

    /** Called when the launcher resumes (a studio visit or a picked cape file may have changed things). */
    void onHostResume() {
        if (kind == K_SKINS && (skinTab == ST_LIBRARY || skinTab == ST_CAPES)) startSearch(true);
    }

    void onExternalUpdate() {
        main.post(() -> {
            if (kind == K_INSTALLED) refreshInstalled();
            else if (adapter != null) adapter.notifyDataSetChanged();
        });
    }

    void onCapeChanged() {
        main.post(() -> {
            if (kind == K_SKINS && skinTab == ST_CAPES) startSearch(true);
        });
    }

    private void setKind(int k) {
        if (kind == k) return;
        kind = k;
        generation++;
        loading = false;
        offset = 0;
        hasMore = false;
        query = "";
        items.clear();
        if (searchField != null) searchField.setText("");
        if (adapter != null) adapter.notifyDataSetChanged();
        installedBar.setVisibility(k == K_INSTALLED ? View.VISIBLE : View.GONE);
        refreshKindPills();
        if (k == K_INSTALLED) {
            filtersScroll.setVisibility(View.GONE);
            refreshInstalled();
            updateSearchVisibility();
        } else {
            updateSearchVisibility();
            rebuildFilters();
            startSearch(true);
        }
    }

    private void searchFromField() {
        query = searchField.getText().toString().trim();
        InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        if (skinTab == ST_PLAYER) {
            if (query.isEmpty()) {
                setStatus(Ui.t("Напиши ник игрока.", "Escribe el nombre de un jugador."));
                return;
            }
            if (!query.matches("[A-Za-z0-9_]{1,16}")) {
                setStatus(Ui.t("Ник: 1–16 букв, цифр или _.", "Nombre: 1–16 letras, números o _."));
                return;
            }
        }
        startSearch(true);
    }

    private void startSearch(boolean reset) {
        if (kind == K_INSTALLED) {
            refreshInstalled();
            return;
        }
        final int gen = ++generation;
        final int k = kind, s = source, st = skinTab;
        final String q = query;
        if (reset) {
            offset = 0;
            hasMore = false;
            items.clear();
            if (adapter != null) adapter.notifyDataSetChanged();
        }
        final int at = offset;
        loading = true;

        if (k == K_SKINS) {
            startSkinSearch(gen, st, reset, q);
            return;
        }

        if (k == K_MODS || s == 0) {
            final String order = regOrder;
            final String ck = "reg:" + k + ":" + order + ":" + q.toLowerCase(Locale.ROOT);
            if (reset) {
                Object hit;
                synchronized (cache) {
                    hit = cache.get(ck);
                }
                if (hit instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<RegRow> rows = (List<RegRow>) hit;
                    showRegistry(rows, gen);
                    return;
                }
            }
            setStatus(Ui.t("Загрузка каталога Zarcont…", "Cargando catálogo de Zarcont…"));
            net.execute(() -> {
                try {
                    HorizonRegistry.Index idx = ContentOps.ensureIndex(cacheDir, home, true, false, null);
                    List<RegRow> res = filterRegistry(idx, k, order, q);
                    synchronized (cache) {
                        cache.put(ck, res);
                    }
                    main.post(() -> {
                        if (gen == generation) showRegistry(res, gen);
                    });
                } catch (Exception e) {
                    fail(gen, e);
                }
            });
            return;
        }

        final String order = mrOrder;
        final String type = k == K_SHADERS ? "shader" : "resourcepack";
        setStatus(Ui.t("Загрузка Modrinth…", "Cargando Modrinth…"));
        net.execute(() -> {
            try {
                Modrinth.HitPage page = Modrinth.parseSearch(Net.getText(Modrinth.searchUrl(type, q, order, at, Modrinth.PAGE), 2 << 20));
                main.post(() -> {
                    if (gen != generation) return;
                    loading = false;
                    items.addAll(page.hits);
                    hasMore = !page.hits.isEmpty() && at + page.hits.size() < page.total;
                    if (hasMore) items.add(new More());
                    adapter.notifyDataSetChanged();
                    if (page.total == 0 && items.isEmpty()) setStatus(Ui.t("Ничего не найдено в Modrinth", "Sin resultados en Modrinth"));
                    else setStatus((at + page.hits.size()) + Ui.t(" из ", " de ") + page.total + " · Modrinth"
                            + (k == K_SHADERS ? Ui.t(" · шейдеры: экспериментально на Android", " · shaders: experimental en Android") : ""));
                });
            } catch (Exception e) {
                fail(gen, e);
            }
        });
    }

    // ------------------------------------------------------------------ skins hub

    private void startSkinSearch(int gen, int tab, boolean reset, String q) {
        loading = false;
        if (tab == ST_GALLERY) {
            final String after = reset ? null : skinAfter;
            setStatus(Ui.t("Загрузка галереи скинов…", "Cargando galería de skins (MineSkin)…"));
            loading = true;
            net.execute(() -> {
                try {
                    SkinSources.MsPage page = SkinSources.parseMsSkins(Net.getText(SkinSources.msSkinsUrl(after, 24), 1 << 20));
                    main.post(() -> {
                        if (gen != generation) return;
                        loading = false;
                        skinAfter = page.nextAfter;
                        for (SkinSources.MsSkin s : page.skins) {
                            MsRow r = new MsRow();
                            r.s = s;
                            items.add(r);
                        }
                        hasMore = page.nextAfter != null && !page.skins.isEmpty();
                        if (hasMore) items.add(new More());
                        adapter.notifyDataSetChanged();
                        setStatus(items.isEmpty()
                                ? Ui.t("Галерея пуста", "La galería no devolvió skins")
                                : Ui.t("Скины MineSkin · коснись, чтобы открыть 3D-просмотр", "Skins de MineSkin · toca para abrir el visor 3D"));
                    });
                } catch (Exception e) {
                    fail(gen, e);
                }
            });
            return;
        }
        if (tab == ST_PLAYER) {
            if (q.isEmpty()) {
                loading = false;
                items.clear();
                if (adapter != null) adapter.notifyDataSetChanged();
                setStatus(Ui.t("Напиши ник игрока и нажми «Найти»", "Escribe el nombre de un jugador y pulsa «Buscar»"));
                return;
            }
            if (!q.matches("[A-Za-z0-9_]{1,16}")) {
                loading = false;
                items.clear();
                if (adapter != null) adapter.notifyDataSetChanged();
                setStatus(Ui.t("Ник: 1–16 букв, цифр или _.", "Nombre: 1–16 letras, números o _."));
                return;
            }
            setStatus(Ui.t("Ищем игрока…", "Buscando jugador en Mojang…"));
            loading = true;
            net.execute(() -> {
                try {
                    String userJson;
                    try {
                        userJson = Net.getText(SkinSources.mojangUserUrl(q), 256 << 10);
                    } catch (Net.HttpError he) {
                        if (he.status == 404 || he.status == 204) {
                            main.post(() -> {
                                if (gen != generation) return;
                                loading = false;
                                items.clear();
                                adapter.notifyDataSetChanged();
                                setStatus(Ui.t("Игрок не найден: ", "Jugador no encontrado: ") + q);
                            });
                            return;
                        }
                        throw he;
                    }
                    String id = Json.str(Json.obj(Json.parse(userJson)), "id", "");
                    SkinSources.Player p = SkinSources.parsePlayer(userJson, Net.getText(SkinSources.mojangProfileUrl(id), 512 << 10));
                    if (p == null) throw new IOException("perfil sin skin");
                    main.post(() -> {
                        if (gen != generation) return;
                        loading = false;
                        items.clear();
                        PlayerRow r = new PlayerRow();
                        r.p = p;
                        items.add(r);
                        adapter.notifyDataSetChanged();
                        setStatus(Ui.t("Игрок найден · Mojang", "Jugador encontrado · Mojang"));
                    });
                } catch (Exception e) {
                    fail(gen, e);
                }
            });
            return;
        }
        if (tab == ST_LIBRARY) {
            items.clear();
            String needle = q.toLowerCase(Locale.ROOT);
            for (SkinStore.Saved s : skins.library.list()) {
                if (!needle.isEmpty() && !s.name.toLowerCase(Locale.ROOT).contains(needle)) continue;
                LibRow r = new LibRow();
                r.s = s;
                items.add(r);
            }
            adapter.notifyDataSetChanged();
            setStatus(items.isEmpty()
                    ? Ui.t("Библиотека пуста. Сохрани скин из галереи или редактора.", "Tu biblioteca está vacía. Guarda una skin desde la galería o el editor.")
                    : Ui.t("Твои скины · удерживай, чтобы удалить", "Tus skins · mantén pulsada una para quitarla"));
            return;
        }
        if (tab == ST_CAPES) {
            if (capes != null) {
                showCapes(gen);
                return;
            }
            setStatus(Ui.t("Загрузка плащей…", "Cargando capas oficiales…"));
            loading = true;
            net.execute(() -> {
                try {
                    List<SkinSources.Cape> list = SkinSources.parseCapes(Net.getText(SkinSources.capeListUrl(), 512 << 10));
                    main.post(() -> {
                        if (gen != generation) return;
                        loading = false;
                        capes = list;
                        showCapes(gen);
                    });
                } catch (Exception e) {
                    fail(gen, e);
                }
            });
            return;
        }
        // Editor tab
        items.clear();
        items.add(new EditorRow());
        items.add(new WardrobeRow());
        adapter.notifyDataSetChanged();
        setStatus(Ui.t("Создай свой скин из частей других скин", "Crea tu skin mezclando piezas de otras"));
    }

    private void showCapes(int gen) {
        if (gen != generation) return;
        loading = false;
        items.clear();
        boolean has = SkinStore.hasCape(home);
        String active = SkinStore.activeCapeName(home);
        if (has) {
            CapeOffRow off = new CapeOffRow();
            off.name = active.isEmpty() ? Ui.t("Персональный плащ", "Capa personalizada") : active;
            items.add(off);
        }
        if (capes != null) {
            for (SkinSources.Cape c : capes) {
                CapeRow r = new CapeRow();
                r.c = c;
                r.active = has && c.alias.equals(active);
                items.add(r);
            }
        }
        adapter.notifyDataSetChanged();
        setStatus(Ui.t("Официальные плащи Minecraft · коснись «Надеть», чтобы включить", "Capas oficiales de Minecraft · toca «Usar capa» para activarla"));
    }

    private void fail(int gen, Exception e) {
        main.post(() -> {
            if (gen != generation) return;
            loading = false;
            if (hasMore && kind != K_SKINS && (items.isEmpty() || !(items.get(items.size() - 1) instanceof More))) items.add(new More());
            adapter.notifyDataSetChanged();
            setStatus(ContentOps.friendly(e));
        });
    }

    private void loadMore() {
        if (loading || !hasMore) return;
        if (!items.isEmpty() && items.get(items.size() - 1) instanceof More) items.remove(items.size() - 1);
        if (kind == K_SKINS) {
            startSearch(false);
            return;
        }
        offset += Modrinth.PAGE;
        startSearch(false);
    }

    private void showRegistry(List<RegRow> res, int gen) {
        if (gen != generation) return;
        loading = false;
        items.clear();
        items.addAll(res);
        hasMore = false;
        adapter.notifyDataSetChanged();
        String err = ContentOps.indexError();
        if (res.isEmpty()) setStatus(Ui.t("Ничего не найдено в реестре Zarcont", "Sin resultados en el registro de Zarcont"));
        else setStatus(res.size() + Ui.t(" · реестр Zarcont · 26.4.1", " · registro de Zarcont · 26.4.1")
                + (err != null ? Ui.t(" · офлайн-кэш", " · catálogo guardado (sin conexión)") : ""));
    }

    private static boolean matches(HorizonRegistry.Project p, String[] toks) {
        if (toks.length == 1 && toks[0].isEmpty()) return true;
        String hay = (p.name + " " + p.summary + " " + p.id + " " + TextUtils.join(" ", p.authors) + " "
                + TextUtils.join(" ", p.tags) + " " + TextUtils.join(" ", p.categories)).toLowerCase(Locale.ROOT);
        for (String t : toks) if (!hay.contains(t)) return false;
        return true;
    }

    private List<RegRow> filterRegistry(HorizonRegistry.Index idx, int k, String order, String q) {
        List<RegRow> out = new ArrayList<>();
        String[] toks = q.toLowerCase(Locale.ROOT).split("\\s+");
        for (HorizonRegistry.Project p : idx.projects) {
            boolean want = (k == K_MODS && "mod".equals(p.kind))
                    || (k == K_PACKS && "resourcepack".equals(p.kind))
                    || (k == K_SHADERS && ("shader".equals(p.kind) || "shaderpack".equals(p.kind)));
            if (!want) continue;
            HorizonRegistry.Version v = idx.installable(p);
            if (v == null) continue;
            if (!matches(p, toks)) continue;
            RegRow r = new RegRow();
            r.p = p;
            r.v = v;
            r.kindGroup = ContentOps.kindGroup(p.kind);
            r.key = ContentStore.key("horizon", r.kindGroup, p.id);
            out.add(r);
        }
        final String ord = order;
        Collections.sort(out, (x, y) -> {
            if ("stars".equals(ord)) return Long.compare(y.p.stars, x.p.stars);
            if ("updated".equals(ord)) return nz(y.p.updated).compareTo(nz(x.p.updated));
            if ("name".equals(ord)) return x.p.name.compareToIgnoreCase(y.p.name);
            return Long.compare(y.p.downloads, x.p.downloads);
        });
        return out;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------------ installed and updates

    private boolean autoOn() {
        return prefs == null || prefs.getBoolean("auto_update", true);
    }

    private void updateInstalledBar() {
        if (installedBar == null) return;
        installedBar.setVisibility(kind == K_INSTALLED ? View.VISIBLE : View.GONE);
        if (autoBtn != null) autoBtn.setText(autoOn() ? Ui.t("Автообновление: да", "Auto-actualizar: Sí") : Ui.t("Автообновление: нет", "Auto-actualizar: No"));
        if (checkBtn != null) {
            checkBtn.setEnabled(!updating);
            checkBtn.setText(updating ? Ui.t("Проверяем…", "Actualizando…") : Ui.t("Проверить обновления", "Buscar actualizaciones"));
        }
        if (updatesText != null) updatesText.setText(updatesInfo);
        if (clearBtn != null) clearBtn.setEnabled(!store.isEmpty() && !updating);
    }

    private void refreshInstalled() {
        generation++;
        loading = false;
        offset = 0;
        hasMore = false;
        items.clear();
        List<ContentStore.Installed> all = store.list();
        Collections.sort(all, (x, y) -> Long.compare(y.installedAt, x.installedAt));
        items.addAll(all);
        for (String k : new ArrayList<>(pending.keySet())) if (store.find(k) == null) pending.remove(k);
        for (String k : new ArrayList<>(revoked.keySet())) if (store.find(k) == null) revoked.remove(k);
        if (adapter != null) adapter.notifyDataSetChanged();
        setStatus(all.isEmpty() ? Ui.t("Пока ничего не установлено. Загляни в Skins, Mods, Recursos или Shaders.",
                "Aún no has instalado nada. Explora Skins, Mods, Recursos o Shaders.")
                : Ui.t("Нажми «Удалить», чтобы стереть файл; у модов «Выключить» только отключает его. «Удалить всё» убирает всё.",
                "Toca «Desinstalar» para borrar un archivo; en mods «Desactivar» lo apaga sin borrarlo. «Desinstalar todo» lo quita todo."));
        updateInstalledBar();
    }

    private void checkUpdates(final boolean manual) {
        if (updating) return;
        updating = true;
        updateInstalledBar();
        if (kind == K_INSTALLED) setStatus(Ui.t("Проверка обновлений…", "Buscando actualizaciones…"));
        dl.execute(() -> {
            ContentOps.Summary sum = ContentOps.applyUpdates(cacheDir, home, store, true,
                    text -> main.post(() -> {
                        if (kind == K_INSTALLED) setStatus(text);
                    }));
            List<ContentOps.Pending> left = ContentOps.findUpdates(cacheDir, home, store, false, null);
            main.post(() -> {
                updating = false;
                pending.clear();
                revoked.clear();
                for (ContentOps.Pending p : left) {
                    if (p.revoked != null) revoked.put(p.entry.key, p.revoked);
                    else if (p.error == null) pending.put(p.entry.key, "1");
                }
                StringBuilder info = new StringBuilder();
                if (sum.updated > 0) info.append(Ui.t("Обновлено: ", "Actualizados: ")).append(sum.updated);
                if (sum.revoked > 0) {
                    if (info.length() > 0) info.append(" · ");
                    info.append(Ui.t("отозвано: ", "retirados: ")).append(sum.revoked);
                }
                if (sum.failed > 0) {
                    if (info.length() > 0) info.append(" · ");
                    info.append(Ui.t("ошибок: ", "fallos: ")).append(sum.failed);
                    if (sum.error != null) info.append(" (").append(sum.error).append(")");
                }
                if (info.length() == 0) info.append(manual ? Ui.t("Всё актуально ✓", "Todo al día ✓") : "");
                updatesInfo = info.toString();
                if (kind == K_INSTALLED) {
                    refreshInstalled();
                    updatesText.setText(updatesInfo);
                } else if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                updateInstalledBar();
                if (sum.updated > 0) host.noticeFromContent(Ui.t("Контент обновлён: ", "Contenido actualizado: ") + sum.updated, Ui.GREEN);
                if (sum.revoked > 0) host.noticeFromContent(Ui.t("Один из наборов отозван и отключён.", "Un complemento fue retirado del registro y desactivado."), Ui.WARN);
            });
        });
    }

    // ------------------------------------------------------------------ skins actions

    private void loadPreview(final String key, final boolean slim, final ImageView view, final int w, final int h, final SkinBytes loader) {
        view.setTag(key);
        Bitmap hit = skinPrev.get(key);
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        view.setImageDrawable(null);
        if (prevBusy.contains(key)) {
            synchronized (prevWait) {
                List<WeakReference<ImageView>> l = prevWait.get(key);
                if (l == null) {
                    l = new ArrayList<>();
                    prevWait.put(key, l);
                }
                l.add(new WeakReference<>(view));
            }
            return;
        }
        if (!prevBusy.add(key)) return;
        prev.execute(() -> {
            Bitmap rendered = null;
            try {
                byte[] png = loader.load();
                SkinModel m = SkinStore.modelFromPng(png, slim);
                if (m != null) {
                    Bitmap skinBmp = SkinStore.bitmap(m.px, 64, 64);
                    rendered = SkinPainter.preview(skinBmp, null, m.slim, w, h, -24f, 8f);
                    skinBmp.recycle();
                }
            } catch (Throwable ignored) {
            }
            prevBusy.remove(key);
            List<WeakReference<ImageView>> also;
            synchronized (prevWait) {
                also = prevWait.remove(key);
            }
            final Bitmap result = rendered;
            main.post(() -> {
                if (result == null) return;
                skinPrev.put(key, result);
                if (key.equals(view.getTag())) view.setImageBitmap(result);
                if (also != null) {
                    for (WeakReference<ImageView> ref : also) {
                        ImageView v = ref.get();
                        if (v != null && key.equals(v.getTag())) v.setImageBitmap(result);
                    }
                }
            });
        });
    }

    private void loadCapeIcon(final SkinSources.Cape c, final ImageView view) {
        final String key = "cape:" + c.hash;
        view.setTag(key);
        Bitmap hit = skinPrev.get(key);
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        view.setImageDrawable(null);
        if (prevBusy.contains(key)) return;
        if (!prevBusy.add(key)) return;
        prev.execute(() -> {
            Bitmap icon = null;
            try {
                byte[] png = Net.getBytes(c.url, 512 << 10);
                Bitmap cape = SkinStore.capeBitmap(png);
                if (cape != null) {
                    icon = SkinPainter.capeIcon(cape, 40, 64);
                    cape.recycle();
                }
            } catch (Throwable ignored) {
            }
            prevBusy.remove(key);
            final Bitmap result = icon;
            main.post(() -> {
                if (result == null) return;
                skinPrev.put(key, result);
                if (key.equals(view.getTag())) view.setImageBitmap(result);
            });
        });
    }

    private void openMs(MsRow row) {
        final String k = "ms:" + row.s.uuid;
        if (busy.containsKey(k)) return;
        busy.put(k, "…");
        adapter.notifyDataSetChanged();
        final String name = row.s.name != null && !row.s.name.isEmpty() ? row.s.name : "Skin #" + row.s.shortId;
        dl.execute(() -> {
            try {
                SkinSources.MsDetail d = SkinSources.parseMsDetail(Net.getText(SkinSources.msDetailUrl(row.s.uuid), 512 << 10));
                if (d == null || d.skinUrl == null) throw new IOException("La skin no tiene textura");
                byte[] png = Net.getBytes(d.skinUrl, 1 << 20);
                SkinModel m = SkinStore.modelFromPng(png, d.slim);
                if (m == null) throw new IOException("Textura de skin no válida");
                skins.recent.put(m.px, d.slim, name, "MineSkin");
                main.post(() -> {
                    busy.remove(k);
                    adapter.notifyDataSetChanged();
                    launchStudio(false, d.slim, name, "MineSkin", png);
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.remove(k);
                    adapter.notifyDataSetChanged();
                    setStatus(ContentOps.friendly(e));
                });
            }
        });
    }

    private void openPlayer(PlayerRow row) {
        final String k = "player:" + row.p.uuid;
        if (busy.containsKey(k)) return;
        busy.put(k, "…");
        adapter.notifyDataSetChanged();
        dl.execute(() -> {
            try {
                byte[] png = Net.getBytes(row.p.skinUrl, 1 << 20);
                SkinModel m = SkinStore.modelFromPng(png, row.p.slim);
                if (m == null) throw new IOException("Textura de skin no válida");
                skins.recent.put(m.px, row.p.slim, row.p.name, "Jugador");
                main.post(() -> {
                    busy.remove(k);
                    adapter.notifyDataSetChanged();
                    launchStudio(false, row.p.slim, row.p.name, "Jugador", png);
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.remove(k);
                    adapter.notifyDataSetChanged();
                    setStatus(ContentOps.friendly(e));
                });
            }
        });
    }

    private void launchStudio(boolean mix, boolean slim, String name, String source, byte[] png) {
        Intent i = new Intent(a, SkinStudioActivity.class);
        i.putExtra("png", png);
        i.putExtra("slim", slim);
        i.putExtra("name", name);
        i.putExtra("source", source);
        i.putExtra("mix", mix);
        a.startActivity(i);
    }

    private void applyLibrary(final LibRow row) {
        final String k = "lib:" + row.s.id;
        if (busy.containsKey(k)) return;
        busy.put(k, "…");
        adapter.notifyDataSetChanged();
        dl.execute(() -> {
            try {
                byte[] png = skins.library.png(row.s.id);
                SkinModel m = SkinStore.modelFromPng(png, row.s.slim);
                if (m == null) throw new IOException("No se pudo leer la skin");
                SkinStore.applySkin(home, m.px, m.slim);
                skins.recent.put(m.px, m.slim, row.s.name, "Biblioteca");
                main.post(() -> {
                    busy.remove(k);
                    host.applySkinFromContent(m.slim);
                    setStatus(Ui.t("Скин применён ✓", "Skin aplicado ✓"));
                    adapter.notifyDataSetChanged();
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.remove(k);
                    adapter.notifyDataSetChanged();
                    setStatus(ContentOps.friendly(e));
                });
            }
        });
    }

    private void editLibrary(final LibRow row) {
        byte[] png = skins.library.png(row.s.id);
        if (png == null) {
            setStatus(Ui.t("No se pudo leer la skin", "No se pudo leer la skin"));
            return;
        }
        launchStudio(true, row.s.slim, row.s.name, "Biblioteca", png);
    }

    private void confirmRemoveLibrary(final LibRow row) {
        new AlertDialog.Builder(a)
                .setTitle(Ui.t("Удалить из библиотеки? ", "¿Quitar de la biblioteca? ") + row.s.name)
                .setPositiveButton(Ui.t("Удалить", "Quitar"), (d, w) -> {
                    skins.library.remove(row.s.id);
                    startSearch(true);
                })
                .setNegativeButton(Ui.t("Отмена", "Cancelar"), null)
                .show();
    }

    private void openEditor() {
        dl.execute(() -> {
            try {
                byte[] png = SkinStore.readBytes(new File(home, "horizon-skin.png"));
                boolean slim = false;
                byte[] txt = SkinStore.readBytes(new File(home, "horizon-skin.txt"));
                if (txt != null) slim = new String(txt, StandardCharsets.UTF_8).contains("model:slim");
                byte[] norm = png == null ? null : SkinStore.normalizeSkin(png);
                String name = "Mi skin";
                if (norm == null) {
                    try (java.io.InputStream in = a.getAssets().open("skins/default.png")) {
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                        norm = bo.toByteArray();
                    }
                    slim = false;
                    name = "Skin";
                }
                final byte[] start = norm;
                final boolean sl = slim;
                final String nm = name;
                main.post(() -> launchStudio(true, sl, nm, "Editor", start));
            } catch (Exception e) {
                main.post(() -> setStatus(ContentOps.friendly(e)));
            }
        });
    }

    private void applyCape(final String url, final String name) {
        final String k = "cape:" + name;
        if (busy.containsKey(k)) return;
        busy.put(k, "…");
        adapter.notifyDataSetChanged();
        dl.execute(() -> {
            try {
                byte[] raw = Net.getBytes(url, 512 << 10);
                byte[] png = SkinStore.normalizeCape(raw);
                if (png == null) throw new IOException("Imagen de capa no válida");
                SkinStore.setCape(home, png, name);
                main.post(() -> {
                    busy.remove(k);
                    host.noticeFromContent(Ui.t("Плащ надет: ", "Capa activada: ") + name + Ui.t(". Будет виден в игре.", ". Se verá al iniciar el juego."), Ui.GREEN);
                    setStatus(Ui.t("Плащ надет ✓", "Capa activada ✓"));
                    if (kind == K_SKINS && skinTab == ST_CAPES) showCapes(++generation);
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.remove(k);
                    adapter.notifyDataSetChanged();
                    setStatus(ContentOps.friendly(e));
                });
            }
        });
    }

    private void removeCape() {
        SkinStore.setCape(home, null, null);
        host.noticeFromContent(Ui.t("Плащ снят.", "Capa quitada."), Ui.TEXT_BODY);
        if (kind == K_SKINS && skinTab == ST_CAPES) showCapes(++generation);
        adapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------------ registry / modrinth actions

    private void installRegistry(final RegRow row) {
        final String key = row.key;
        if (busy.containsKey(key)) return;
        busy.put(key, "…");
        adapter.notifyDataSetChanged();
        dl.execute(() -> {
            try {
                HorizonRegistry.Index idx = ContentOps.ensureIndex(cacheDir, home, false, false, null);
                HorizonRegistry.Version v = idx.installable(row.p);
                if (v == null) throw new IOException("Sin versión compatible con Minecraft 26.4.1");
                ContentStore.Installed it = ContentOps.installHorizon(home, store, idx, row.p, v, text -> main.post(() -> {
                    if (busy.containsKey(key)) {
                        busy.put(key, busyLabel(text));
                        if (kind != K_INSTALLED) adapter.notifyDataSetChanged();
                    }
                }));
                main.post(() -> {
                    busy.remove(key);
                    pending.remove(key);
                    String msg;
                    if ("mod".equals(it.kind)) {
                        msg = Ui.t("Мод установлен: ", "Mod instalado: ") + it.name
                                + Ui.t(". Перезапусти игру; он уже включён в Options > Mods.", ". Reinicia el juego; ya está activado en Options > Mods.");
                        if (it.code) msg += Ui.t(" Это мод с кодом: в Android его код не выполняется (загрузится только контент).",
                                " Es un mod con código: en Android su código no se ejecuta (solo carga su contenido).");
                    } else if ("resourcepack".equals(it.kind)) {
                        msg = Ui.t("Ресурспак установлен: ", "Resource pack instalado: ") + it.name
                                + Ui.t(". Выбери его в Options > Resource Packs.", ". Selecciónalo en Options > Resource Packs.");
                    } else {
                        msg = Ui.t("Шейдер установлен: ", "Shader instalado: ") + it.name
                                + Ui.t(". Выбери его в Options > Horizon Settings > Shader Packs.", ". Selecciónalo en Options > Horizon Settings > Shader Packs.");
                    }
                    host.noticeFromContent(msg, Ui.GREEN);
                    setStatus(msg);
                    if (kind == K_INSTALLED) refreshInstalled();
                    else adapter.notifyDataSetChanged();
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.remove(key);
                    adapter.notifyDataSetChanged();
                    setStatus(ContentOps.friendly(e));
                    host.noticeFromContent(ContentOps.friendly(e), Ui.WARN);
                });
            }
        });
    }

    private void installModrinth(final Modrinth.Hit hit) {
        final String kg = kind == K_SHADERS ? "shader" : "resourcepack";
        final String key = ContentStore.key("modrinth", kg, hit.projectId);
        if (busy.containsKey(key)) return;
        busy.put(key, "…");
        adapter.notifyDataSetChanged();
        final String pid = hit.projectId, title = hit.title, icon = hit.iconUrl;
        dl.execute(() -> {
            try {
                Modrinth.Version v = ContentOps.resolveModrinthVersion(pid, kg);
                ContentStore.Installed it = ContentOps.installModrinth(home, store, kg, pid, title, icon, v, text -> main.post(() -> {
                    if (busy.containsKey(key)) {
                        busy.put(key, busyLabel(text));
                        if (kind != K_INSTALLED) adapter.notifyDataSetChanged();
                    }
                }));
                main.post(() -> {
                    busy.remove(key);
                    pending.remove(key);
                    String msg = "shader".equals(kg)
                            ? Ui.t("Шейдер установлен: ", "Shader instalado: ") + it.name
                            + Ui.t(" (Modrinth, экспериментально на Android). Выбери его в Options > Horizon Settings > Shader Packs.",
                            " (Modrinth, experimental en Android). Selecciónalo en Options > Horizon Settings > Shader Packs.")
                            : Ui.t("Ресурспак установлен: ", "Resource pack instalado: ") + it.name
                            + Ui.t(". Выбери его в Options > Resource Packs.", ". Selecciónalo en Options > Resource Packs.");
                    host.noticeFromContent(msg, Ui.GREEN);
                    setStatus(msg);
                    if (kind == K_INSTALLED) refreshInstalled();
                    else adapter.notifyDataSetChanged();
                });
            } catch (Exception e) {
                main.post(() -> {
                    busy.remove(key);
                    adapter.notifyDataSetChanged();
                    setStatus(ContentOps.friendly(e));
                    host.noticeFromContent(ContentOps.friendly(e), Ui.WARN);
                });
            }
        });
    }

    private void confirmRemove(final ContentStore.Installed it) {
        new AlertDialog.Builder(a)
                .setTitle(Ui.t("Удалить ", "Quitar ") + it.name + "?")
                .setMessage(Ui.t("Файл ", "Se borrará ") + it.file + Ui.t(" будет удалён из папки игры.", " de la carpeta del juego."))
                .setPositiveButton(Ui.t("Удалить", "Desinstalar"), (d, w) -> dl.execute(() -> {
                    ContentOps.removeInstalled(home, store, it);
                    main.post(() -> {
                        pending.remove(it.key);
                        revoked.remove(it.key);
                        host.noticeFromContent(Ui.t("Удалено: ", "Desinstalado: ") + it.name, Ui.TEXT_BODY);
                        if (kind == K_INSTALLED) refreshInstalled();
                        else if (adapter != null) adapter.notifyDataSetChanged();
                    });
                }))
                .setNegativeButton(Ui.t("Отмена", "Cancelar"), null)
                .show();
    }

    private void confirmRemoveAll() {
        final int n = store.list().size();
        if (n == 0) return;
        new AlertDialog.Builder(a)
                .setTitle(Ui.t("Удалить всё установленное?", "¿Desinstalar todo lo instalado?"))
                .setMessage(Ui.t("Будут удалены из папки игры ", "Se borrarán de la carpeta del juego ") + n
                        + Ui.t(" файл(ов): моды, ресурспаки и шейдеры. Мир и настройки не тронутся.",
                        " archivo(s): mods, resource packs y shaders. Tus mundos y ajustes no se tocan."))
                .setPositiveButton(Ui.t("Удалить всё", "Desinstalar todo"), (d, w) -> dl.execute(() -> {
                    int done = 0;
                    for (ContentStore.Installed it : store.list()) {
                        if (ContentOps.removeInstalled(home, store, it)) done++;
                    }
                    final int count = done;
                    main.post(() -> {
                        pending.clear();
                        revoked.clear();
                        host.noticeFromContent(Ui.t("Удалено файлов: ", "Archivos desinstalados: ") + count, Ui.TEXT_BODY);
                        refreshInstalled();
                    });
                }))
                .setNegativeButton(Ui.t("Отмена", "Cancelar"), null)
                .show();
    }

    private void toggleMod(final ContentStore.Installed it) {
        dl.execute(() -> {
            ContentOps.setModEnabled(home, store, it, !it.enabled);
            main.post(() -> {
                if (kind == K_INSTALLED) refreshInstalled();
                else adapter.notifyDataSetChanged();
            });
        });
    }

    private void setStatus(String s) {
        if (status != null) status.setText(s == null ? "" : s);
    }

    private static String busyLabel(String text) {
        if (text == null) return "…";
        int pct = text.lastIndexOf('%');
        if (pct > 0) {
            int start = pct;
            while (start > 0 && (Character.isDigit(text.charAt(start - 1)) || text.charAt(start - 1) == ' ')) start--;
            String t = text.substring(start, pct + 1).trim();
            if (!t.isEmpty()) return t;
        }
        return "…";
    }

    private static String formatCount(long n) {
        if (n >= 1000000) return String.format(Locale.ROOT, "%.1fM", n / 1000000.0);
        if (n >= 1000) return String.format(Locale.ROOT, "%.1fk", n / 1000.0);
        return String.valueOf(n);
    }

    private static String formatSize(long n) {
        if (n >= 1048576) return String.format(Locale.ROOT, "%.1f MB", n / 1048576.0);
        return Math.max(1, n / 1024) + " KB";
    }

    private static String formatDate(long millis) {
        if (millis <= 0) return "";
        return new SimpleDateFormat("dd MMM yyyy", Locale.ROOT).format(new Date(millis));
    }

    private String kindLabel(String kind) {
        if ("mod".equals(kind)) return Ui.t("Мод", "Mod");
        if ("resourcepack".equals(kind)) return Ui.t("Ресурспак", "Resource pack");
        return Ui.t("Шейдер", "Shader");
    }

    // ------------------------------------------------------------------ list adapter

    private static final class Holder {
        ImageView icon;
        TextView title, sub, meta;
        Button btn1, btn2;
        Object item;
        Runnable action1, action2, longPress;
    }

    private Button smallButton() {
        Button b = Ui.button(a, "", false);
        b.setTextSize(11);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(Ui.dp(a, 34));
        b.setMinimumHeight(Ui.dp(a, 34));
        b.setPadding(Ui.dp(a, 5), Ui.dp(a, 5), Ui.dp(a, 5), Ui.dp(a, 5));
        return b;
    }

    private void actionStyle(Button b, boolean primary, boolean enabled) {
        GradientDrawable bg = primary ? Ui.gradient(a, 12) : Ui.rounded(a, 0x1AFFFFFF, Ui.STROKE, 12);
        b.setBackground(Ui.ripple(bg, 12, a));
        b.setBackgroundTintList(null);
        b.setEnabled(enabled);
        b.setTextColor(!enabled ? 0x80FFFFFF : (primary ? Color.WHITE : 0xF2FFFFFF));
        b.setTypeface(primary ? Ui.semi(a) : Ui.medium(a));
    }

    private final class ContentAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return items.get(position) instanceof More ? 1 : 0;
        }

        @Override
        public boolean isEnabled(int position) {
            return false;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Object item = items.get(position);
            if (item instanceof More) {
                FrameLayout wrap = new FrameLayout(a);
                wrap.setPadding(0, Ui.dp(a, 3), 0, Ui.dp(a, 3));
                Button more = Ui.button(a, Ui.t("Показать ещё", "Cargar más"), false);
                more.setTextSize(12);
                more.setMinHeight(Ui.dp(a, 40));
                more.setMinimumHeight(Ui.dp(a, 40));
                more.setOnClickListener(v -> loadMore());
                wrap.addView(more, new FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                return wrap;
            }
            Holder h;
            if (convertView != null && convertView.getTag() instanceof Holder) {
                h = (Holder) convertView.getTag();
            } else {
                h = new Holder();
                final FrameLayout wrap = new FrameLayout(a);
                wrap.setPadding(0, 0, 0, Ui.dp(a, 7));
                final LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(a, 9), Ui.dp(a, 8), Ui.dp(a, 7), Ui.dp(a, 8));
                row.setBackground(Ui.rounded(a, 0x14FFFFFF, Ui.STROKE_SOFT, 14));

                h.icon = new ImageView(a);
                h.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                h.icon.setBackground(Ui.rounded(a, 0x261A162E, Ui.STROKE_SOFT, 12));
                h.icon.setClipToOutline(true);
                h.icon.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                row.addView(h.icon, new LinearLayout.LayoutParams(Ui.dp(a, 58), Ui.dp(a, 62)));

                LinearLayout col = new LinearLayout(a);
                col.setOrientation(LinearLayout.VERTICAL);
                h.title = Ui.text(a, "", 14, Ui.TEXT, true);
                h.title.setSingleLine(true);
                h.title.setEllipsize(TextUtils.TruncateAt.END);
                h.sub = Ui.text(a, "", 11, Ui.MUTED, false);
                h.sub.setMaxLines(2);
                h.sub.setEllipsize(TextUtils.TruncateAt.END);
                h.meta = Ui.text(a, "", 11, Ui.ACCENT_SOFT, false);
                h.meta.setSingleLine(true);
                h.meta.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(h.title);
                col.addView(h.sub, Ui.gap(a, 1));
                col.addView(h.meta, Ui.gap(a, 2));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                clp.leftMargin = Ui.dp(a, 9);
                clp.rightMargin = Ui.dp(a, 6);
                row.addView(col, clp);

                LinearLayout act = new LinearLayout(a);
                act.setOrientation(LinearLayout.VERTICAL);
                act.setGravity(Gravity.CENTER);
                h.btn1 = smallButton();
                h.btn2 = smallButton();
                act.addView(h.btn1, new LinearLayout.LayoutParams(Ui.dp(a, 90), LinearLayout.LayoutParams.WRAP_CONTENT));
                LinearLayout.LayoutParams b2lp = new LinearLayout.LayoutParams(Ui.dp(a, 90), LinearLayout.LayoutParams.WRAP_CONTENT);
                b2lp.topMargin = Ui.dp(a, 4);
                act.addView(h.btn2, b2lp);
                row.addView(act);

                wrap.addView(row, new FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                wrap.setTag(h);
                final Holder fh = h;
                h.btn1.setOnClickListener(v -> {
                    Runnable r = fh.action1;
                    if (r != null) r.run();
                });
                h.btn2.setOnClickListener(v -> {
                    Runnable r = fh.action2;
                    if (r != null) r.run();
                });
                wrap.setOnClickListener(v -> {
                    Runnable r = fh.action1;
                    if (r != null && fh.action1 != null && fh.item instanceof MsRow) r.run();
                });
                wrap.setOnLongClickListener(v -> {
                    Runnable r = fh.longPress;
                    if (r != null) {
                        r.run();
                        return true;
                    }
                    return false;
                });
                convertView = wrap;
            }
            h.item = item;
            h.action1 = null;
            h.action2 = null;
            h.longPress = null;
            h.btn2.setVisibility(View.GONE);
            bind(h, item);
            return convertView;
        }
    }

    private void bind(Holder h, Object item) {
        h.title.setTextColor(Ui.TEXT);
        h.icon.setBackground(Ui.rounded(a, 0x261A162E, Ui.STROKE_SOFT, 12));
        if (item instanceof MsRow) {
            final MsRow r = (MsRow) item;
            String name = r.s.name != null && !r.s.name.isEmpty() ? r.s.name : "Skin #" + r.s.shortId;
            h.title.setText(name);
            h.sub.setText(formatDate(r.s.timestamp) + " · MineSkin");
            h.meta.setText(Ui.t("3D-просмотр собственный · нажми, чтобы открыть", "Vista 3D propia · toca para abrir"));
            loadPreview("ms:" + r.s.uuid, false, h.icon, 116, 124, () -> Net.getBytes(SkinSources.textureUrl(r.s.hash), 1 << 20));
            String k = "ms:" + r.s.uuid;
            h.btn1.setText(busy.containsKey(k) ? busy.get(k) : Ui.t("Смотреть 3D", "Ver en 3D"));
            actionStyle(h.btn1, true, !busy.containsKey(k));
            h.action1 = () -> openMs(r);
            h.btn1.setVisibility(View.VISIBLE);
            return;
        }
        if (item instanceof PlayerRow) {
            final PlayerRow r = (PlayerRow) item;
            h.title.setText(r.p.name);
            h.sub.setText("UUID " + r.p.uuid.substring(0, Math.min(8, r.p.uuid.length())) + "… · " + (r.p.slim ? "Slim" : "Clásico")
                    + (r.p.capeUrl != null ? Ui.t(" · есть плащ", " · tiene capa") : ""));
            h.meta.setText(Ui.t("Mojang · нажми, чтобы открыть 3D", "Mojang · toca para abrir en 3D"));
            loadPreview("pl:" + r.p.uuid, r.p.slim, h.icon, 116, 124, () -> Net.getBytes(r.p.skinUrl, 1 << 20));
            String k = "player:" + r.p.uuid;
            h.btn1.setText(busy.containsKey(k) ? busy.get(k) : Ui.t("Смотреть 3D", "Ver en 3D"));
            actionStyle(h.btn1, true, !busy.containsKey(k));
            h.action1 = () -> openPlayer(r);
            h.btn1.setVisibility(View.VISIBLE);
            if (r.p.capeUrl != null) {
                h.btn2.setText(Ui.t("Надеть плащ", "Usar capa"));
                actionStyle(h.btn2, false, true);
                h.action2 = () -> applyCape(r.p.capeUrl, r.p.name + " (capa)");
                h.btn2.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (item instanceof LibRow) {
            final LibRow r = (LibRow) item;
            h.title.setText(r.s.name);
            h.sub.setText((r.s.slim ? "Slim" : "Clásico") + (r.s.source.isEmpty() ? "" : " · " + r.s.source));
            h.meta.setText(Ui.t("Из твоей библиотеки", "De tu biblioteca"));
            byte[] png = skins.library.png(r.s.id);
            loadPreview("lib:" + r.s.id + ":" + r.s.slim, r.s.slim, h.icon, 116, 124, () -> png);
            String k = "lib:" + r.s.id;
            h.btn1.setText(busy.containsKey(k) ? busy.get(k) : Ui.t("Надеть", "Usar"));
            actionStyle(h.btn1, true, !busy.containsKey(k));
            h.action1 = () -> applyLibrary(r);
            h.btn1.setVisibility(View.VISIBLE);
            h.btn2.setText(Ui.t("Смешать", "Editar"));
            actionStyle(h.btn2, false, true);
            h.action2 = () -> editLibrary(r);
            h.btn2.setVisibility(View.VISIBLE);
            h.longPress = () -> confirmRemoveLibrary(r);
            return;
        }
        if (item instanceof CapeOffRow) {
            final CapeOffRow r = (CapeOffRow) item;
            h.title.setText(Ui.t("Активный плащ: ", "Capa activa: ") + r.name);
            h.sub.setText(Ui.t("Виден в игре при следующем запуске", "Se verá en el juego al iniciarlo"));
            h.meta.setText("horizon-cape.png");
            h.icon.setImageDrawable(null);
            h.btn1.setText(Ui.t("Снять плащ", "Quitar capa"));
            actionStyle(h.btn1, false, true);
            h.action1 = this::removeCape;
            h.btn1.setVisibility(View.VISIBLE);
            return;
        }
        if (item instanceof CapeRow) {
            final CapeRow r = (CapeRow) item;
            h.title.setText(r.c.alias);
            h.sub.setText(r.active ? Ui.t("✓ Надет", "✓ En uso") : Ui.t("Официальный плащ Minecraft", "Capa oficial de Minecraft"));
            h.meta.setText("MineSkin · textures.minecraft.net");
            loadCapeIcon(r.c, h.icon);
            if (r.active) {
                h.btn1.setText(Ui.t("Надет ✓", "En uso ✓"));
                actionStyle(h.btn1, false, false);
                h.btn1.setVisibility(View.VISIBLE);
                h.btn2.setText(Ui.t("Снять", "Quitar"));
                actionStyle(h.btn2, false, true);
                h.action2 = this::removeCape;
                h.btn2.setVisibility(View.VISIBLE);
            } else {
                String k = "cape:" + r.c.alias;
                h.btn1.setText(busy.containsKey(k) ? busy.get(k) : Ui.t("Надеть", "Usar capa"));
                actionStyle(h.btn1, true, !busy.containsKey(k));
                h.action1 = () -> applyCape(r.c.url, r.c.alias);
                h.btn1.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (item instanceof EditorRow) {
            h.title.setText(Ui.t("Редактор скина", "Editor de skin"));
            h.sub.setText(Ui.t("Категории (голова, торс, ноги, обувь), замена частей с миниатюрами, покраска пикселей и «Пробуем».",
                    "Categorías (cabeza, torso, piernas, zapatos), piezas con miniaturas, pintura de píxeles y «Probando»."));
            h.meta.setText(Ui.t("Свой 3D-просмотр, слои, вид сзади и сохранение в библиотеку", "Visor 3D propio, capas, vista trasera y guardado en biblioteca"));
            h.icon.setImageDrawable(null);
            h.btn1.setText(Ui.t("Открыть редактор", "Abrir editor"));
            actionStyle(h.btn1, true, true);
            h.action1 = this::openEditor;
            h.btn1.setVisibility(View.VISIBLE);
            return;
        }
        if (item instanceof WardrobeRow) {
            h.title.setText(Ui.t("Армор 3D: слои и косметика", "Armario 3D: capas y cosméticos"));
            h.sub.setText(Ui.t("Слои одежды (Base, Headwear, Top, Trousers, Shoes, Accessories), 3D-косметика (корона, крылья, плащ), аура и сохранение skin 64×64.",
                    "Capas de ropa (Base, Headwear, Top, Trousers, Shoes, Accessories), cosméticos 3D (corona, alas, capa), aura y guardado de skin 64×64."));
            h.meta.setText(Ui.t("Vista previa Rust: arrastrar para girar, pinch/zoom, Default/Slim, caminar", "Vista previa Rust: arrastrar para girar, pinch/zoom, Default/Slim, caminar"));
            h.icon.setImageDrawable(null);
            h.btn1.setText(Ui.t("Открыть армор 3D", "Abrir armario 3D"));
            actionStyle(h.btn1, true, true);
            h.action1 = () -> a.startActivity(new android.content.Intent(a, WardrobeActivity.class));
            h.btn1.setVisibility(View.VISIBLE);
            return;
        }
        if (item instanceof RegRow) {
            final RegRow r = (RegRow) item;
            HorizonRegistry.Project p = r.p;
            h.title.setText(p.name);
            h.sub.setText(p.summary);
            StringBuilder meta = new StringBuilder();
            if (!p.authors.isEmpty()) meta.append(p.authors.get(0)).append(" · ");
            meta.append(formatCount(p.downloads)).append(" ↓ · ").append(formatSize(r.v.file.size));
            if (p.key != null) meta.append(" · ✓");
            if (!HorizonRegistry.GAME.equals(r.v.game)) meta.append(" · ").append(r.v.game);
            h.meta.setText(meta.toString());
            images.load(HorizonRegistry.allowedIconUrl(p.icon) ? p.icon : null, h.icon, 128);
            ContentStore.Installed installed = store.find(r.key);
            if (busy.containsKey(r.key)) {
                h.btn1.setText(busy.get(r.key));
                actionStyle(h.btn1, false, false);
            } else if (installed == null) {
                h.btn1.setText(Ui.t("Установить", "Instalar"));
                actionStyle(h.btn1, true, true);
                h.action1 = () -> installRegistry(r);
            } else if (pending.containsKey(r.key)) {
                h.btn1.setText(Ui.t("Обновить", "Actualizar"));
                actionStyle(h.btn1, true, true);
                h.action1 = () -> checkUpdates(false);
            } else {
                h.btn1.setText(Ui.t("Установлено ✓", "Instalado ✓"));
                actionStyle(h.btn1, false, false);
            }
            h.btn1.setVisibility(View.VISIBLE);
            if (installed != null && !busy.containsKey(r.key) && !pending.containsKey(r.key)) {
                h.btn2.setText(Ui.t("Удалить", "Desinstalar"));
                actionStyle(h.btn2, false, true);
                h.action2 = () -> confirmRemove(installed);
                h.btn2.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (item instanceof Modrinth.Hit) {
            final Modrinth.Hit hit = (Modrinth.Hit) item;
            final String kg = kind == K_SHADERS ? "shader" : "resourcepack";
            final String key = ContentStore.key("modrinth", kg, hit.projectId);
            h.title.setText(hit.title);
            h.sub.setText(hit.description);
            h.meta.setText(hit.author + " · " + formatCount(hit.downloads) + " ↓ · Modrinth");
            images.load(Modrinth.allowedIconUrl(hit.iconUrl) ? hit.iconUrl : null, h.icon, 128);
            ContentStore.Installed installed = store.find(key);
            if (busy.containsKey(key)) {
                h.btn1.setText(busy.get(key));
                actionStyle(h.btn1, false, false);
            } else if (installed == null) {
                h.btn1.setText(Ui.t("Установить", "Instalar"));
                actionStyle(h.btn1, true, true);
                h.action1 = () -> installModrinth(hit);
            } else if (pending.containsKey(key)) {
                h.btn1.setText(Ui.t("Обновить", "Actualizar"));
                actionStyle(h.btn1, true, true);
                h.action1 = () -> checkUpdates(false);
            } else {
                h.btn1.setText(Ui.t("Установлено ✓", "Instalado ✓"));
                actionStyle(h.btn1, false, false);
            }
            h.btn1.setVisibility(View.VISIBLE);
            if (installed != null && !busy.containsKey(key) && !pending.containsKey(key)) {
                h.btn2.setText(Ui.t("Удалить", "Desinstalar"));
                actionStyle(h.btn2, false, true);
                h.action2 = () -> confirmRemove(installed);
                h.btn2.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (item instanceof ContentStore.Installed) {
            final ContentStore.Installed it = (ContentStore.Installed) item;
            String why = revoked.get(it.key);
            h.title.setText(it.name);
            h.title.setTextColor(why != null ? Ui.WARN : Ui.TEXT);
            StringBuilder sub = new StringBuilder();
            sub.append(kindLabel(it.kind)).append(" · v").append(it.version).append(" · ")
                    .append("horizon".equals(it.source) ? "Zarcont" : "Modrinth");
            if ("mod".equals(it.kind)) sub.append(it.enabled ? Ui.t(" · включён", " · activado") : Ui.t(" · выключен", " · desactivado"));
            boolean code = "mod".equals(it.kind) && (it.code || ContentOps.modHasCode(new File(home, it.file)));
            if (code) sub.append(Ui.t(" · код не работает в Android (контент грузится)", " · código no soportado en Android (el contenido sí carga)"));
            if (why != null) sub.append(Ui.t(" · ОТОЗВАН: ", " · RETIRADO: ")).append(why);
            h.sub.setText(sub.toString());
            h.meta.setText(it.file);
            images.load(it.icon != null && ImageCache.allowedHost(it.icon) ? it.icon : null, h.icon, 128);
            if (pending.containsKey(it.key)) {
                h.btn1.setText(Ui.t("Обновить", "Actualizar"));
                actionStyle(h.btn1, true, true);
                h.action1 = () -> checkUpdates(false);
                h.btn1.setVisibility(View.VISIBLE);
            } else if ("mod".equals(it.kind)) {
                h.btn1.setText(it.enabled ? Ui.t("Выключить", "Desactivar") : Ui.t("Включить", "Activar"));
                actionStyle(h.btn1, false, true);
                h.action1 = () -> toggleMod(it);
                h.btn1.setVisibility(View.VISIBLE);
            } else {
                h.btn1.setVisibility(View.GONE);
            }
            h.btn2.setText(Ui.t("Удалить", "Desinstalar"));
            actionStyle(h.btn2, false, true);
            h.action2 = () -> confirmRemove(it);
            h.btn2.setVisibility(View.VISIBLE);
        }
    }
}
