package dev.horizonlab.horizon;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Armario 3D (Fase 4): capas del armario offline, cosméticos 3D y auras, con vista previa
 * renderizada en Rust (SkinNative -> horizon-cosmetics::studio) y controles táctiles:
 * arrastre para rotar, pinch o botones para zoom, Default/Slim, caminar y Guardar skin 64x64.
 * Reutiliza el sistema visual de Horizon (Ui.Backdrop, Ui.button, Ui.rounded...).
 */
public class WardrobeActivity extends Activity {
    private static final String TAG = "HorizonWardrobe";
    private static final String[] TABS = {"Base", "Headwear", "Top", "Trousers", "Shoes", "Accessories", "Cosmetics"};

    private static final class Layer {
        String id, name, slot, texturePath, modelType;
        boolean isDefault;
        boolean slim() { return "Slim".equals(modelType); }
    }

    private static final class Gear {
        String id, name, slot, anchor, animation;
    }

    private final List<Layer> layers = new ArrayList<>();
    private final List<Gear> cosmetics = new ArrayList<>();
    private final Map<String, String> chosen = new HashMap<>();
    private final Map<String, String> chosenCos = new HashMap<>();
    private boolean slim;
    private String tab = "Base";

    private File home;
    private SkinStore store;
    private LinearLayout itemsBox, tabsRow;
    private final Map<String, Button> tabButtons = new LinkedHashMap<>();
    private ImageView previewView;
    private Bitmap current;
    private Button resetBtn, zoomOutBtn, zoomInBtn, walkBtn, modelClassic, modelSlim, saveBtn;
    private TextView info;
    private LinearLayout rightPanel;

    private float yaw = 30f, pitch = 10f, zoom = 1f;
    private boolean walking;
    private float walkPhase, animTime;
    private float lastX, lastY, prevPinch;
    private boolean multiWasDown;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService renderExec = Executors.newSingleThreadExecutor();
    private final Object renderLock = new Object();
    private boolean renderBusy, renderQueued;
    private volatile int renderSeq;
    private boolean resumed;

    private final Runnable animTick = new Runnable() {
        @Override
        public void run() {
            if (!walking || !resumed) return;
            animTime += 0.065f;
            walkPhase = (walkPhase + 0.065f * 1.75f) % 1f;
            queuePreview();
            main.postDelayed(this, 66);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        home = new File(SetupActivity.home(this));
        store = new SkinStore(getFilesDir(), getCacheDir());
        String raw = null;
        try {
            raw = SkinNative.catalog();
        } catch (Throwable e) {
            Log.w(TAG, "catalog", e);
        }
        if (raw == null || raw.isEmpty() || "{}".equals(raw)) {
            Toast.makeText(this, Ui.t("El armario nativo no está disponible.", "El armario nativo no está disponible."), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        try {
            parseCatalog(raw);
        } catch (Exception e) {
            Log.w(TAG, "parse catalog", e);
            Toast.makeText(this, Ui.t("No se pudo leer el catálogo del armario.", "No se pudo leer el catálogo del armario."), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        applySelectionJson(SkinNative.defaultSelection());
        byte[] saved = SkinStore.readBytes(new File(home, "wardrobe-equipped.json"));
        if (saved != null) {
            try {
                applySelectionJson(new String(saved, StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }
        buildUi();
        selectTab("Base");
        previewView.post(this::queuePreview);
    }

    private void parseCatalog(String raw) {
        Object root = Json.parse(raw);
        List<Object> ls = Json.list(root, "layers");
        if (ls != null) for (Object o : ls) {
            Layer l = new Layer();
            l.id = Json.str(o, "id", "");
            l.slot = Json.str(o, "slot", "");
            l.name = Json.str(o, "name", l.id);
            l.texturePath = Json.str(o, "texture_path", "");
            l.modelType = Json.str(o, "model_type", "Default");
            l.isDefault = Json.bool(o, "default", false);
            if (!l.id.isEmpty()) layers.add(l);
        }
        List<Object> cs = Json.list(root, "cosmetics");
        if (cs != null) for (Object o : cs) {
            Gear g = new Gear();
            g.id = Json.str(o, "id", "");
            g.slot = Json.str(o, "slot", "");
            g.name = Json.str(o, "name", g.id);
            g.anchor = Json.str(o, "anchor_bone", "");
            g.animation = Json.str(o, "animation", "none");
            if (!g.id.isEmpty()) cosmetics.add(g);
        }
    }

    private static String s(Object o, String key, String def) {
        String v = Json.str(o, key, def);
        return v == null || v.isEmpty() ? def : v;
    }

    private void applySelectionJson(String json) {
        if (json == null || json.isEmpty()) return;
        Map<String, Object> m = Json.obj(Json.parse(json));
        if (m == null) return;
        for (String slot : new String[] {"Base", "Trousers", "Shoes", "Top", "Accessories", "Headwear"}) {
            String v = Json.str(m, slot.toLowerCase(Locale.ROOT), null);
            if (v != null) chosen.put(slot, v);
        }
        slim = Json.bool(m, "slim", slim);
        chosenCos.put("Headwear3D", s(m, "cosmetic_head", "none"));
        chosenCos.put("Wings", s(m, "cosmetic_wings", "none"));
        chosenCos.put("Cape", s(m, "cosmetic_cape", "none"));
        chosenCos.put("Aura", s(m, "aura", "none"));
    }

    private String layer(String slot) {
        String id = chosen.get(slot);
        if (id == null || id.isEmpty()) return "none";
        return id;
    }

    private String gear(String slot) {
        String id = chosenCos.get(slot);
        return id == null || id.isEmpty() ? "none" : id;
    }

    private String selectionJson() {
        return "{\"base\":" + Json.quote(layer("Base"))
                + ",\"trousers\":" + Json.quote(layer("Trousers"))
                + ",\"shoes\":" + Json.quote(layer("Shoes"))
                + ",\"top\":" + Json.quote(layer("Top"))
                + ",\"accessories\":" + Json.quote(layer("Accessories"))
                + ",\"headwear\":" + Json.quote(layer("Headwear"))
                + ",\"slim\":" + slim
                + ",\"cosmetic_head\":" + Json.quote(gear("Headwear3D"))
                + ",\"cosmetic_wings\":" + Json.quote(gear("Wings"))
                + ",\"cosmetic_cape\":" + Json.quote(gear("Cape"))
                + ",\"aura\":" + Json.quote(gear("Aura")) + "}";
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private Button tiny(Button b) {
        b.setTextSize(11);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(36));
        b.setMinimumHeight(dp(36));
        b.setPadding(dp(10), dp(5), dp(10), dp(5));
        return b;
    }

    private void styleToggle(Button b, boolean on) {
        b.setBackground(Ui.ripple(Ui.rounded(this, on ? 0x336B4BFF : 0x1AFFFFFF, on ? 0x996B4BFF : Ui.STROKE, 14), 14, this));
        b.setBackgroundTintList(null);
        b.setTextColor(on ? Ui.TEXT : Ui.TEXT_BODY);
        b.setTypeface(on ? Ui.semi(this) : Ui.medium(this));
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.addView(new Ui.Backdrop(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        int pad = dp(12);
        body.setPadding(pad, pad, pad, pad);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        // ---- visor 3D y controles
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        int lp = dp(10);
        left.setPadding(lp, lp, lp, lp);
        left.setBackground(Ui.rounded(this, Ui.PLATE_FILL, Ui.STROKE, 20));
        previewView = new ImageView(this);
        previewView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewView.setBackground(Ui.rounded(this, 0x33100E20, Ui.STROKE_SOFT, 16));
        previewView.setClipToOutline(true);
        previewView.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        previewView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                return onPreviewTouch(e);
            }
        });
        left.addView(previewView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        HorizontalScrollView ctlScroll = new HorizontalScrollView(this);
        ctlScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        resetBtn = tiny(Ui.button(this, Ui.t("Restablecer vista", "Restablecer vista"), false));
        resetBtn.setOnClickListener(v -> resetView());
        controls.addView(resetBtn);
        zoomOutBtn = tiny(Ui.button(this, "−", false));
        zoomOutBtn.setOnClickListener(v -> changeZoom(1f / 1.15f));
        addCtrl(controls, zoomOutBtn);
        zoomInBtn = tiny(Ui.button(this, "+", false));
        zoomInBtn.setOnClickListener(v -> changeZoom(1.15f));
        addCtrl(controls, zoomInBtn);
        walkBtn = tiny(Ui.button(this, Ui.t("Caminar", "Caminar"), false));
        walkBtn.setOnClickListener(v -> toggleWalk());
        addCtrl(controls, walkBtn);
        ctlScroll.addView(controls);
        left.addView(ctlScroll, Ui.gap(this, 6));
        info = Ui.text(this, "", 11, Ui.FAINT, false);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        left.addView(info);
        body.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.06f));

        // ---- panel derecho
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        rightPanel = new LinearLayout(this);
        rightPanel.setOrientation(LinearLayout.VERTICAL);
        int rp = dp(14);
        rightPanel.setPadding(rp, rp, rp, rp);
        rightPanel.setBackground(Ui.rounded(this, Ui.PLATE, Ui.STROKE, 20));
        scroll.addView(rightPanel);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        slp.leftMargin = dp(10);
        body.addView(scroll, slp);

        TextView title = Ui.display(this, Ui.t("Armario 3D", "Armario 3D"), 24, Ui.TEXT);
        rightPanel.addView(title);
        TextView sub = Ui.text(this, Ui.t("Capas, cosméticos y vista previa en vivo. Guarda tu skin 64×64 y los cosméticos equipados para el juego.",
                "Capas, cosméticos y vista previa en vivo. Guarda tu skin 64×64 y los cosméticos equipados para el juego."), 12, Ui.TEXT_BODY, false);
        sub.setMaxLines(3);
        rightPanel.addView(sub, Ui.gap(this, 3));

        // Modelo Default / Slim
        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        modelClassic = tiny(Ui.button(this, Ui.t("Default (4 px)", "Default (4 px)"), false));
        modelSlim = tiny(Ui.button(this, Ui.t("Slim (3 px)", "Slim (3 px)"), false));
        modelClassic.setOnClickListener(v -> setSlim(false));
        modelSlim.setOnClickListener(v -> setSlim(true));
        modelRow.addView(modelClassic, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = dp(6);
        modelRow.addView(modelSlim, mlp);
        rightPanel.addView(modelRow, Ui.gap(this, 12));
        refreshModelButtons();

        // Pestanas
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (final String t : TABS) {
            Button b = tiny(Ui.button(this, tabLabel(t), false));
            b.setOnClickListener(v -> selectTab(t));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (!tabButtons.isEmpty()) tlp.leftMargin = dp(6);
            tabsRow.addView(b, tlp);
            tabButtons.put(t, b);
        }
        tabScroll.addView(tabsRow);
        rightPanel.addView(tabScroll, Ui.gap(this, 12));

        itemsBox = new LinearLayout(this);
        itemsBox.setOrientation(LinearLayout.VERTICAL);
        rightPanel.addView(itemsBox);

        saveBtn = Ui.button(this, Ui.t("Guardar skin (64×64)", "Guardar skin (64×64)"), true);
        saveBtn.setOnClickListener(v -> saveSkin());
        rightPanel.addView(saveBtn, Ui.gap(this, 14));
        Button back = tiny(Ui.button(this, Ui.t("Volver", "Volver"), false));
        back.setOnClickListener(v -> finish());
        rightPanel.addView(back, Ui.gap(this, 8));

        setContentView(root);
        hideBars();
        updateInfo();
    }

    private void addCtrl(LinearLayout row, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        row.addView(v, lp);
    }

    private String tabLabel(String t) {
        if ("Accessories".equals(t)) return Ui.t("Accesorios", "Accesorios");
        if ("Cosmetics".equals(t)) return Ui.t("Cosméticos", "Cosméticos");
        return t;
    }

    private void hideBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (previewView != null) previewView.post(this::queuePreview);
        if (walking) {
            main.removeCallbacks(animTick);
            main.post(animTick);
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        main.removeCallbacks(animTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        renderSeq++;
        main.removeCallbacks(animTick);
        renderExec.shutdownNow();
        if (current != null) {
            previewView.setImageBitmap(null);
            current.recycle();
            current = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ seleccion y tarjetas

    private void selectTab(String t) {
        tab = t;
        for (Map.Entry<String, Button> e : tabButtons.entrySet()) styleToggle(e.getValue(), e.getKey().equals(tab));
        rebuildItems();
    }

    private void refreshModelButtons() {
        styleToggle(modelClassic, !slim);
        styleToggle(modelSlim, slim);
    }

    private void setSlim(boolean value) {
        if (slim == value) return;
        slim = value;
        for (Layer l : layers) {
            if ("Base".equals(l.slot) && l.slim() == value) {
                chosen.put("Base", l.id);
                break;
            }
        }
        refreshModelButtons();
        rebuildItems();
        updateInfo();
        queuePreview();
    }

    private int slotColor(String slot) {
        if ("Base".equals(slot)) return 0xFF6B4BFF;
        if ("Headwear".equals(slot)) return 0xFFF2C46B;
        if ("Top".equals(slot)) return 0xFF4ADE80;
        if ("Trousers".equals(slot)) return 0xFF60A5FA;
        if ("Shoes".equals(slot)) return 0xFFFF8A8A;
        if ("Accessories".equals(slot)) return 0xFFFF9A3C;
        return 0xFF9A86FF;
    }

    private void rebuildItems() {
        itemsBox.removeAllViews();
        if ("Cosmetics".equals(tab)) {
            addGearSection("Headwear3D", Ui.t("Cabeza · cosméticos 3D", "Cabeza · cosméticos 3D"));
            addGearSection("Wings", Ui.t("Espalda · alas 3D", "Espalda · alas 3D"));
            addGearSection("Cape", Ui.t("Espalda · capa", "Espalda · capa"));
            addGearSection("Aura", Ui.t("Aura de partículas", "Aura de partículas"));
            return;
        }
        String slot = tab;
        boolean any = false;
        if (!"Base".equals(slot)) {
            itemsBox.addView(card(Ui.t("Ninguno", "Ninguno"), Ui.t("Sin capa en esta ranura", "Sin capa en esta ranura"), slotColor(slot), layer(slot).equals("none"), () -> {
                chosen.put(slot, "none");
                rebuildItems();
                updateInfo();
                queuePreview();
            }), Ui.gap(this, 8));
            any = true;
        }
        for (final Layer l : layers) {
            if (!l.slot.equals(slot)) continue;
            String meta = l.slim() ? "Slim · 64×64" : "Default · 64×64";
            if (l.isDefault) meta += Ui.t(" · por defecto", " · por defecto");
            itemsBox.addView(card(l.name, meta, slotColor(l.slot), l.id.equals(layer(slot)), () -> {
                chosen.put(l.slot, l.id);
                if ("Base".equals(l.slot)) {
                    slim = l.slim();
                    refreshModelButtons();
                    updateInfo();
                }
                rebuildItems();
                queuePreview();
            }), Ui.gap(this, 8));
            any = true;
        }
        if (!any) {
            TextView empty = Ui.text(this, Ui.t("No hay elementos en esta ranura.", "No hay elementos en esta ranura."), 12, Ui.MUTED, false);
            itemsBox.addView(empty, Ui.gap(this, 12));
        }
    }

    private void addGearSection(final String slot, String heading) {
        TextView h = Ui.label(this, heading);
        itemsBox.addView(h, Ui.gap(this, 12));
        itemsBox.addView(card(Ui.t("Ninguno", "Ninguno"), Ui.t("Sin cosmético en esta ranura", "Sin cosmético en esta ranura"), slotColor("Cosmetics"), gear(slot).equals("none"), () -> {
            chosenCos.put(slot, "none");
            rebuildItems();
            queuePreview();
        }), Ui.gap(this, 8));
        for (final Gear g : cosmetics) {
            if (!g.slot.equals(slot)) continue;
            String meta = g.anchor + " · " + g.animation;
            itemsBox.addView(card(g.name, meta, slotColor("Cosmetics"), g.id.equals(gear(slot)), () -> {
                chosenCos.put(slot, g.id);
                rebuildItems();
                queuePreview();
            }), Ui.gap(this, 8));
        }
    }

    private View card(String title, String meta, int accent, boolean selected, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = dp(10);
        row.setPadding(p, dp(8), p, dp(8));
        row.setBackground(Ui.ripple(Ui.rounded(this, selected ? 0x266B4BFF : 0x14FFFFFF,
                selected ? 0xFF6B4BFF : Ui.STROKE_SOFT, 14), 14, this));
        View sw = new View(this);
        sw.setBackground(Ui.rounded(this, accent, 0x33FFFFFF, 8));
        row.addView(sw, new LinearLayout.LayoutParams(dp(10), dp(38)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, title, 13, Ui.TEXT, true);
        t.setSingleLine(true);
        TextView m = Ui.text(this, meta, 10, Ui.MUTED, false);
        m.setSingleLine(true);
        col.addView(t);
        col.addView(m, Ui.gap(this, 1));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(10);
        row.addView(col, clp);
        if (selected) {
            TextView check = Ui.text(this, "✓", 16, Ui.ACCENT_SOFT, true);
            row.addView(check);
        }
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    // ------------------------------------------------------------------ vista previa y controles

    private void resetView() {
        yaw = 30f;
        pitch = 10f;
        zoom = 1f;
        updateInfo();
        queuePreview();
    }

    private void changeZoom(float factor) {
        zoom = Math.max(1f, Math.min(3f, zoom * factor));
        updateInfo();
        queuePreview();
    }

    private void toggleWalk() {
        walking = !walking;
        styleToggle(walkBtn, walking);
        walkBtn.setText(walking ? Ui.t("Caminar ✓", "Caminar ✓") : Ui.t("Caminar", "Caminar"));
        main.removeCallbacks(animTick);
        if (walking) main.post(animTick);
        updateInfo();
        queuePreview();
    }

    private void updateInfo() {
        if (info == null) return;
        String s = (slim ? "Slim" : Ui.t("Clásico", "Clásico")) + " · zoom " + String.format(Locale.ROOT, "%.2f", zoom)
                + (walking ? Ui.t(" · caminando", " · caminando") : "");
        info.setText(s);
        if (walkBtn != null) styleToggle(walkBtn, walking);
    }

    private boolean onPreviewTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = e.getX();
                lastY = e.getY();
                prevPinch = 0f;
                multiWasDown = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() >= 2) {
                    prevPinch = pinchDistance(e);
                    multiWasDown = true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() >= 2) {
                    float d = pinchDistance(e);
                    if (prevPinch > 0f && d > 0f) {
                        zoom = Math.max(1f, Math.min(3f, zoom * (d / prevPinch)));
                        updateInfo();
                        queuePreview();
                    }
                    prevPinch = d;
                } else {
                    float x = e.getX(), y = e.getY();
                    if (multiWasDown || prevPinch > 0f) {
                        lastX = x;
                        lastY = y;
                        multiWasDown = false;
                        prevPinch = 0f;
                    }
                    float dx = x - lastX, dy = y - lastY;
                    lastX = x;
                    lastY = y;
                    yaw -= dx * 0.5f;
                    pitch = Math.max(-30f, Math.min(60f, pitch + dy * 0.35f));
                    queuePreview();
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                prevPinch = 0f;
                multiWasDown = true;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                prevPinch = 0f;
                multiWasDown = false;
                queuePreview();
                break;
        }
        return true;
    }

    private static float pinchDistance(MotionEvent e) {
        if (e.getPointerCount() < 2) return 0f;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void queuePreview() {
        if (!resumed || previewView == null) return;
        synchronized (renderLock) {
            if (renderBusy) {
                renderQueued = true;
                return;
            }
            renderBusy = true;
        }
        final int seq = ++renderSeq;
        final String sel = selectionJson();
        final float fy = yaw, fp = pitch, fz = zoom;
        final float fw = walking ? walkPhase : 0f;
        final float ft = animTime;
        int vw = previewView.getWidth(), vh = previewView.getHeight();
        if (vw < 16 || vh < 16) {
            vw = 500;
            vh = 620;
        }
        float scale = Math.min(1f, 460f / Math.max(vw, vh));
        final int pw = Math.max(96, Math.round(vw * scale));
        final int ph = Math.max(96, Math.round(vh * scale));
        renderExec.execute(() -> {
            int[] pixels = null;
            try {
                pixels = SkinNative.preview(sel, fy, fp, fz, fw, ft, pw, ph);
            } catch (Throwable e) {
                Log.w(TAG, "preview", e);
            }
            final int[] out = pixels;
            main.post(() -> {
                if (seq == renderSeq && out != null && out.length == pw * ph) {
                    try {
                        Bitmap bmp = Bitmap.createBitmap(out, pw, ph, Bitmap.Config.ARGB_8888);
                        Bitmap old = current;
                        current = bmp;
                        previewView.setImageBitmap(bmp);
                        if (old != null && old != bmp) old.recycle();
                    } catch (Throwable e) {
                        Log.w(TAG, "bitmap", e);
                    }
                }
                boolean again;
                synchronized (renderLock) {
                    renderBusy = false;
                    again = renderQueued;
                    renderQueued = false;
                }
                if (again) queuePreview();
            });
        });
    }

    // ------------------------------------------------------------------ guardar

    private void saveSkin() {
        final String sel = selectionJson();
        final boolean isSlim = slim;
        saveBtn.setEnabled(false);
        new Thread(() -> {
            byte[] png = null;
            String error = null;
            try {
                png = SkinNative.composeSkin(sel);
                if (png == null || png.length == 0) {
                    error = Ui.t("No se pudo componer la skin", "No se pudo componer la skin");
                } else {
                    ContentStore.writeAtomic(new File(home, "horizon-skin.png"), png);
                    ContentStore.writeAtomic(new File(home, "horizon-skin.txt"),
                            ("model:" + (isSlim ? "slim" : "classic") + "\n").getBytes(StandardCharsets.UTF_8));
                    ContentStore.writeAtomic(new File(home, "wardrobe-equipped.json"), sel.getBytes(StandardCharsets.UTF_8));
                    SkinModel m = SkinStore.modelFromPng(png, isSlim);
                    if (m != null) store.recent.put(m.px, isSlim, "Armario", "Armario");
                }
            } catch (Exception e) {
                error = ContentOps.friendly(e);
                Log.w(TAG, "save", e);
            }
            final String err = error;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                saveBtn.setEnabled(true);
                Toast.makeText(WardrobeActivity.this, err != null ? err
                        : Ui.t("Skin guardada ✓ · cosméticos equipados", "Skin guardada ✓ · cosméticos equipados"),
                        Toast.LENGTH_SHORT).show();
            });
        }, "wardrobe-save").start();
    }
}
