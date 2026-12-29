package dev.horizonlab.horizon;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The 3D skin studio: a rotatable player preview (reset, back view, outer layer and cape toggles)
 * and the editor: piece cards with isolated 3D thumbnails grouped by category, a picker with
 * search and thumbnails from the library and recent skins, a 64x64 pixel painter, and the
 * "Probando" tray of everything being tried before saving or using the skin.
 */
public class SkinStudioActivity extends Activity {
    private static final String[] CATS = {"head", "torso", "legs", "shoes", "paint"};
    private static final int PICKER_PAGE = 18;
    private static final int MAX_UNDO = 24;
    private static final int[] PALETTE = {
            0xFF1B1B1B, 0xFF4A4A4A, 0xFF8A8A8A, 0xFFCFCFCF, 0xFFFFFFFF,
            0xFFF6D5C0, 0xFFE8B896, 0xFFC98E6B, 0xFF8D5B3F, 0xFF5A3A29,
            0xFF3B2A1E, 0xFF6B4428, 0xFFB5651D, 0xFFFF9A3C,
            0xFFE53935, 0xFFFF6F91, 0xFFC2185B,
            0xFFFFD43B, 0xFFFFE8A3,
            0xFF2E7D4F, 0xFF4ADE80, 0xFF1F6F78,
            0xFF2563EB, 0xFF60A5FA, 0xFF0EA5E9,
            0xFF6B4BFF, 0xFF9A86FF, 0xFF4C1D95
    };

    private SkinStore store;
    private File home;
    private SkinModel base, result;
    private boolean mixMode;
    private String source = "";
    private Bitmap capeBmp, previewTex;
    private Skin3DView view3d;
    private TextView info, sub, title;
    private EditText nameField;
    private LinearLayout viewBox, mixBox, probandoBox, tabContent, catRow;
    private ScrollView rightScroll;
    private Button modelClassic, modelSlim, resetViewBtn, backViewBtn, outerBtn, capeBtn;
    private final Map<String, SkinModel> partSrc = new HashMap<>();
    private boolean backView;
    private String category = "head";
    private final Map<String, Button> catBtns = new HashMap<>();

    // Paint tab state: a pixel overlay on top of the composed skin.
    private final int[] paintPx = new int[64 * 64];
    private final boolean[] painted = new boolean[64 * 64];
    private int paintedCount;
    private final Deque<PaintSnapshot> undo = new ArrayDeque<>();
    private SkinPaintView paintView;
    private LinearLayout paletteRow;
    private Button eraserBtn, undoBtn;
    private final Map<Integer, Button> brushBtns = new HashMap<>();
    private int brush = 1;
    private int activeColor = 0xFF6B4BFF;
    private boolean eraser;

    private static final class PaintSnapshot {
        final boolean[] painted;
        final int[] px;
        final int count;

        PaintSnapshot(boolean[] painted, int[] px, int count) {
            this.painted = painted;
            this.px = px;
            this.count = count;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        home = new File(SetupActivity.home(this));
        store = new SkinStore(getFilesDir(), getCacheDir());
        byte[] png = getIntent().getByteArrayExtra("png");
        boolean slim = getIntent().getBooleanExtra("slim", false);
        String name = getIntent().getStringExtra("name");
        source = getIntent().getStringExtra("source");
        if (source == null) source = "";
        mixMode = getIntent().getBooleanExtra("mix", false);
        base = SkinStore.modelFromPng(png, slim);
        if (base == null) {
            finish();
            return;
        }
        base.name = name == null ? "" : name;
        capeBmp = SkinStore.capeBitmap(SkinStore.readBytes(new File(home, "horizon-cape.png")));
        buildUi();
        updatePreview();
    }

    private static String partName(String part) {
        if ("head".equals(part)) return Ui.t("Голова", "Cabeza");
        if ("hat".equals(part)) return Ui.t("Шляпа / волосы", "Gorro / pelo");
        if ("body".equals(part)) return Ui.t("Рубашка (тело)", "Camisa (cuerpo)");
        if ("jacket".equals(part)) return Ui.t("Куртка (внешний слой)", "Chaqueta (capa externa)");
        if ("arm_r".equals(part)) return Ui.t("Правая рука", "Brazo derecho");
        if ("arm_l".equals(part)) return Ui.t("Левая рука", "Brazo izquierdo");
        if ("leg_r".equals(part)) return Ui.t("Правая нога", "Pierna derecha");
        if ("leg_l".equals(part)) return Ui.t("Левая нога", "Pierna izquierda");
        return Ui.t("Обувь", "Zapatos");
    }

    private static String catName(String cat) {
        if ("head".equals(cat)) return Ui.t("Голова", "Cabeza");
        if ("torso".equals(cat)) return Ui.t("Торс", "Torso");
        if ("legs".equals(cat)) return Ui.t("Ноги", "Piernas");
        if ("shoes".equals(cat)) return Ui.t("Обувь", "Zapatos");
        return Ui.t("Рисовать", "Pintar");
    }

    private static String[] partsOf(String cat) {
        if ("head".equals(cat)) return new String[] {"head", "hat"};
        if ("torso".equals(cat)) return new String[] {"body", "jacket", "arm_r", "arm_l"};
        if ("legs".equals(cat)) return new String[] {"leg_r", "leg_l"};
        if ("shoes".equals(cat)) return new String[] {"shoes"};
        return new String[0];
    }

    private static int catIndex(String cat) {
        for (int i = 0; i < CATS.length; i++) if (CATS[i].equals(cat)) return i;
        return -1;
    }

    private Button small(Button b) {
        b.setTextSize(12);
        b.setMinHeight(Ui.dp(this, 38));
        b.setMinimumHeight(Ui.dp(this, 38));
        b.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        return b;
    }

    private Button tiny(Button b) {
        b.setTextSize(11);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(Ui.dp(this, 34));
        b.setMinimumHeight(Ui.dp(this, 34));
        b.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        return b;
    }

    private Button wide(Button b) {
        b.setTextSize(14);
        b.setMinHeight(Ui.dp(this, 46));
        b.setMinimumHeight(Ui.dp(this, 46));
        b.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9));
        return b;
    }

    private void buildUi() {
        boolean wideLayout = getResources().getConfiguration().screenWidthDp >= 620;
        FrameLayout root = new FrameLayout(this);
        root.addView(new Ui.Backdrop(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(wideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 12);
        body.setPadding(pad, pad, pad, pad);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        // ---- left: 3D viewer and its controls
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 10);
        left.setPadding(p, p, p, p);
        left.setBackground(Ui.rounded(this, Ui.PLATE_FILL, Ui.STROKE, 20));
        view3d = new Skin3DView(this);
        view3d.setOnResetListener(() -> {
            backView = false;
            refreshViewControls();
        });
        left.addView(view3d, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        HorizontalScrollView controlsScroll = new HorizontalScrollView(this);
        controlsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        resetViewBtn = tiny(Ui.button(this, Ui.t("Сбросить вид", "Restablecer vista"), false));
        resetViewBtn.setOnClickListener(v -> view3d.resetView());
        controls.addView(resetViewBtn);
        backViewBtn = tiny(Ui.button(this, Ui.t("Сзади", "Espalda"), false));
        backViewBtn.setOnClickListener(v -> toggleBackView());
        addCtrl(controls, backViewBtn);
        outerBtn = tiny(Ui.button(this, Ui.t("Внешний слой ✓", "Exterior ✓"), false));
        outerBtn.setOnClickListener(v -> {
            view3d.setOuterVisible(!view3d.isOuterVisible());
            refreshViewControls();
        });
        addCtrl(controls, outerBtn);
        if (capeBmp != null) {
            capeBtn = tiny(Ui.button(this, Ui.t("Плащ ✓", "Capa ✓"), false));
            capeBtn.setOnClickListener(v -> {
                view3d.setCapeVisible(!view3d.isCapeVisible());
                refreshViewControls();
            });
            addCtrl(controls, capeBtn);
        }
        controlsScroll.addView(controls);
        left.addView(controlsScroll, Ui.gap(this, 6));

        TextView hint = Ui.text(this, Ui.t("Тяни, чтобы повернуть · коснись, чтобы сбросить вид", "Arrastra para girar · toca para reiniciar la vista"), 11, Ui.FAINT, false);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        left.addView(hint, Ui.gap(this, 4));
        info = Ui.text(this, "", 12, Ui.TEXT_BODY, false);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        left.addView(info, Ui.gap(this, 2));

        // ---- right: editor / actions
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        rightScroll = scroll;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int cp = Ui.dp(this, 14);
        content.setPadding(cp, cp, cp, cp);
        content.setBackground(Ui.rounded(this, Ui.PLATE, Ui.STROKE, 20));
        scroll.addView(content);

        if (wideLayout) {
            body.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            rlp.leftMargin = Ui.dp(this, 10);
            body.addView(scroll, rlp);
        } else {
            body.addView(left, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 290)));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            rlp.topMargin = Ui.dp(this, 10);
            body.addView(scroll, rlp);
        }

        title = Ui.display(this, "", 22, Ui.TEXT);
        content.addView(title);
        sub = Ui.text(this, "", 12, Ui.TEXT_BODY, false);
        sub.setMaxLines(3);
        content.addView(sub, Ui.gap(this, 3));

        buildViewBox(content);
        buildMixBox(content);

        setContentView(root);
        hideBars();
        refreshViewControls();
        switchMode(mixMode);
    }

    private void addCtrl(LinearLayout row, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 6);
        row.addView(v, lp);
    }

    private void buildViewBox(LinearLayout content) {
        viewBox = new LinearLayout(this);
        viewBox.setOrientation(LinearLayout.VERTICAL);
        Button use = wide(Ui.button(this, Ui.t("Использовать скин", "Usar skin"), true));
        use.setOnClickListener(v -> applySkin());
        viewBox.addView(use, Ui.gap(this, 12));
        Button save = wide(Ui.button(this, Ui.t("Сохранить в библиотеку", "Guardar en biblioteca"), false));
        save.setOnClickListener(v -> saveSkin());
        viewBox.addView(save, Ui.gap(this, 7));
        Button mix = wide(Ui.button(this, Ui.t("Редактор: части и рисование", "Editar: piezas y pintura"), false));
        mix.setOnClickListener(v -> switchMode(true));
        viewBox.addView(mix, Ui.gap(this, 7));
        Button back = wide(Ui.button(this, Ui.t("Назад", "Volver"), false));
        back.setOnClickListener(v -> finish());
        viewBox.addView(back, Ui.gap(this, 7));
        content.addView(viewBox, Ui.gap(this, 8));
    }

    private void buildMixBox(LinearLayout content) {
        mixBox = new LinearLayout(this);
        mixBox.setOrientation(LinearLayout.VERTICAL);

        TextView lModel = Ui.label(this, Ui.t("Модель рук", "Modelo de brazos"));
        mixBox.addView(lModel, Ui.gap(this, 12));
        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        modelClassic = tiny(Ui.button(this, Ui.t("Классические", "Clásico"), false));
        modelSlim = tiny(Ui.button(this, Ui.t("Тонкие (Slim)", "Slim"), false));
        modelClassic.setOnClickListener(v -> setModel(false));
        modelSlim.setOnClickListener(v -> setModel(true));
        modelRow.addView(modelClassic, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = Ui.dp(this, 6);
        modelRow.addView(modelSlim, mlp);
        mixBox.addView(modelRow, Ui.gap(this, 6));

        TextView lName = Ui.label(this, Ui.t("Название", "Nombre"));
        mixBox.addView(lName, Ui.gap(this, 12));
        nameField = Ui.field(this, Ui.t("Название скина", "Nombre de la skin"));
        nameField.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
        nameField.setText(base.name);
        mixBox.addView(nameField, Ui.gap(this, 6));

        probandoBox = new LinearLayout(this);
        probandoBox.setOrientation(LinearLayout.VERTICAL);
        probandoBox.setVisibility(View.GONE);
        mixBox.addView(probandoBox, Ui.gap(this, 10));

        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catRow.setGravity(Gravity.CENTER_VERTICAL);
        for (final String cat : CATS) {
            Button b = tiny(Ui.button(this, catName(cat), false));
            b.setOnClickListener(v -> {
                if (cat.equals(category)) return;
                category = cat;
                rebuildCategory();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (!catBtns.isEmpty()) lp.leftMargin = Ui.dp(this, 6);
            catRow.addView(b, lp);
            catBtns.put(cat, b);
        }
        catScroll.addView(catRow);
        mixBox.addView(catScroll, Ui.gap(this, 12));

        tabContent = new LinearLayout(this);
        tabContent.setOrientation(LinearLayout.VERTICAL);
        mixBox.addView(tabContent);

        Button useMix = wide(Ui.button(this, Ui.t("Использовать скин", "Usar skin"), true));
        useMix.setOnClickListener(v -> applySkin());
        mixBox.addView(useMix, Ui.gap(this, 14));
        Button saveMix = wide(Ui.button(this, Ui.t("Сохранить в библиотеку", "Guardar en biblioteca"), false));
        saveMix.setOnClickListener(v -> saveSkin());
        mixBox.addView(saveMix, Ui.gap(this, 7));
        Button backMix = wide(Ui.button(this, Ui.t("Назад", "Volver"), false));
        backMix.setOnClickListener(v -> finish());
        mixBox.addView(backMix, Ui.gap(this, 7));

        content.addView(mixBox, Ui.gap(this, 6));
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

    private void toggleBackView() {
        backView = !backView;
        if (backView) view3d.showBack();
        else view3d.resetView();
        refreshViewControls();
    }

    private void refreshViewControls() {
        if (backViewBtn != null) {
            backViewBtn.setText(backView ? Ui.t("Спереди", "Frente") : Ui.t("Сзади", "Espalda"));
            styleToggle(backViewBtn, backView);
        }
        if (outerBtn != null) {
            outerBtn.setText(view3d != null && view3d.isOuterVisible()
                    ? Ui.t("Внешний слой ✓", "Exterior ✓") : Ui.t("Внешний слой ✗", "Exterior ✗"));
            styleToggle(outerBtn, view3d != null && view3d.isOuterVisible());
        }
        if (capeBtn != null) {
            capeBtn.setText(view3d != null && view3d.isCapeVisible()
                    ? Ui.t("Плащ ✓", "Capa ✓") : Ui.t("Плащ ✗", "Capa ✗"));
            styleToggle(capeBtn, view3d != null && view3d.isCapeVisible());
        }
        if (resetViewBtn != null) styleToggle(resetViewBtn, false);
    }

    private void switchMode(boolean mix) {
        mixMode = mix;
        viewBox.setVisibility(mix ? View.GONE : View.VISIBLE);
        mixBox.setVisibility(mix ? View.VISIBLE : View.GONE);
        title.setText(mix ? Ui.t("Редактор скина", "Editor de skin") : Ui.t("Студия скина", "Estudio de skin"));
        if (mix) {
            sub.setText(Ui.t("Классика или Slim, затем выбери категорию: части, цвета или пиксели. Всё, что пробуешь, видно слева и в «Пробуем».",
                    "Clásico o Slim y elige categoría: piezas, colores o píxeles. Todo lo que pruebas se ve a la izquierda y en «Probando»."));
            refreshModelButtons();
            updatePreview();
            rebuildProbando();
            rebuildCategory();
        } else {
            sub.setText(displayName() + (source.isEmpty() ? "" : " · " + source));
            updatePreview();
        }
        if (rightScroll != null) rightScroll.scrollTo(0, 0);
    }

    private String displayName() {
        String n = null;
        if (nameField != null) n = nameField.getText().toString().trim();
        if (n == null || n.isEmpty()) n = base.name;
        if (n == null || n.isEmpty()) n = "Skin";
        return n;
    }

    private String sourceLabel() {
        return mixMode ? "Editor" : (source.isEmpty() ? "Zarcont" : source);
    }

    private SkinModel compose() {
        SkinModel out = base.copy();
        for (String part : SkinModel.PARTS) {
            SkinModel s = partSrc.get(part);
            if (s != null) out.copyPart(s, part);
        }
        if (paintedCount > 0) {
            for (int i = 0; i < painted.length; i++) if (painted[i]) out.px[i] = paintPx[i];
        }
        return out;
    }

    private void updatePreview() {
        result = compose();
        if (previewTex == null) previewTex = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        previewTex.setPixels(result.px, 0, 64, 0, 0, 64, 64);
        view3d.setSkin(previewTex, result.slim, capeBmp);
        StringBuilder infoText = new StringBuilder(result.slim ? "Slim" : Ui.t("Классика", "Clásico"));
        infoText.append(" · 64×64");
        if (capeBmp != null) infoText.append(Ui.t(" · с плащом", " · con capa"));
        if (paintedCount > 0) infoText.append(Ui.t(" · покрашено: ", " · pintado: ")).append(paintedCount);
        info.setText(infoText.toString());
        if (paintView != null) paintView.setPixels(result.px);
    }

    private void setModel(boolean slim) {
        if (base.slim == slim) return;
        base = base.withModel(slim);
        refreshModelButtons();
        updatePreview();
        if (!"paint".equals(category)) rebuildCategory();
    }

    private void refreshModelButtons() {
        styleToggle(modelClassic, !base.slim);
        styleToggle(modelSlim, base.slim);
    }

    private void styleToggle(Button b, boolean on) {
        b.setBackground(Ui.ripple(Ui.rounded(this, on ? 0x336B4BFF : 0x1AFFFFFF, on ? 0x996B4BFF : Ui.STROKE, 14), 14, this));
        b.setBackgroundTintList(null);
        b.setTextColor(on ? Ui.TEXT : Ui.TEXT_BODY);
        b.setTypeface(on ? Ui.semi(this) : Ui.medium(this));
    }

    // ------------------------------------------------------------------ Probando tray

    private static String nameOf(SkinModel s) {
        return s == null || s.name == null || s.name.isEmpty() ? "Skin" : s.name;
    }

    private void rebuildProbando() {
        if (probandoBox == null) return;
        probandoBox.removeAllViews();
        int parts = 0;
        for (String p : SkinModel.PARTS) if (partSrc.containsKey(p)) parts++;
        int count = parts + (paintedCount > 0 ? 1 : 0);
        if (!mixMode || count == 0) {
            probandoBox.setVisibility(View.GONE);
            return;
        }
        probandoBox.setVisibility(View.VISIBLE);
        probandoBox.setBackground(Ui.rounded(this, 0x1F6B4BFF, 0x556B4BFF, 14));
        int p = Ui.dp(this, 10);
        probandoBox.setPadding(p, p, p, p);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Ui.text(this, Ui.t("Пробуем (", "Probando (") + count + ")", 13, Ui.TEXT, true);
        head.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button clear = tiny(Ui.button(this, Ui.t("Убрать всё", "Quitar todo"), false));
        clear.setOnClickListener(v -> clearAllChanges());
        head.addView(clear);
        probandoBox.addView(head);

        for (String part : SkinModel.PARTS) {
            final String key = part;
            final SkinModel s = partSrc.get(part);
            if (s == null) continue;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.text(this, partName(part) + " ← " + nameOf(s) + (s.slim ? " · Slim" : ""), 11, Ui.TEXT_BODY, false);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button x = tiny(Ui.button(this, Ui.t("Убрать", "Quitar"), false));
            x.setTextSize(10);
            x.setMinHeight(Ui.dp(this, 30));
            x.setMinimumHeight(Ui.dp(this, 30));
            x.setOnClickListener(v -> {
                partSrc.remove(key);
                updatePreview();
                rebuildProbando();
                rebuildCategory();
            });
            row.addView(x);
            probandoBox.addView(row, Ui.gap(this, 6));
        }
        if (paintedCount > 0) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.text(this, Ui.t("Пиксели (", "Píxeles (") + paintedCount + ")", 11, Ui.TEXT_BODY, false);
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button x = tiny(Ui.button(this, Ui.t("Убрать", "Quitar"), false));
            x.setTextSize(10);
            x.setMinHeight(Ui.dp(this, 30));
            x.setMinimumHeight(Ui.dp(this, 30));
            x.setOnClickListener(v -> {
                clearPainted();
                updatePreview();
                rebuildProbando();
                refreshPaintControls();
            });
            row.addView(x);
            probandoBox.addView(row, Ui.gap(this, 6));
        }
    }

    private void clearPainted() {
        Arrays.fill(painted, false);
        paintedCount = 0;
        undo.clear();
    }

    private void clearAllChanges() {
        partSrc.clear();
        clearPainted();
        updatePreview();
        rebuildProbando();
        rebuildCategory();
    }

    // ------------------------------------------------------------------ categories and piece cards

    private void refreshCatPills() {
        for (Map.Entry<String, Button> e : catBtns.entrySet()) styleToggle(e.getValue(), e.getKey().equals(category));
    }

    private Bitmap partThumb(SkinModel model, String part) {
        int w = Math.max(1, Ui.dp(this, 92)), h = Math.max(1, Ui.dp(this, 68));
        Bitmap tex = SkinStore.bitmap(model.px, 64, 64);
        Bitmap out;
        if ("shoes".equals(part)) out = SkinPainter.shoesIcon(tex, w, h);
        else out = SkinPainter.partPreview(tex, model.slim, part, w, h, -24f, 10f);
        tex.recycle();
        return out;
    }

    private View buildPartCard(final String part) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Ui.dp(this, 8);
        card.setPadding(p, p, p, p);
        card.setBackground(Ui.rounded(this, 0x17FFFFFF, Ui.STROKE_SOFT, 14));

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumb.setBackground(Ui.rounded(this, 0x33100E20, Ui.STROKE_SOFT, 10));
        thumb.setImageBitmap(partThumb(result, part));
        card.addView(thumb, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 68)));

        TextView name = Ui.text(this, partName(part), 12, Ui.TEXT, true);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name, Ui.gap(this, 5));

        SkinModel chosen = partSrc.get(part);
        TextView src = Ui.text(this, chosen == null
                ? Ui.t("Базовая скина", "Skin base") : Ui.t("Из: ", "De: ") + nameOf(chosen), 10, Ui.MUTED, false);
        src.setGravity(Gravity.CENTER);
        src.setSingleLine(true);
        src.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(src, Ui.gap(this, 1));

        Button change = tiny(Ui.button(this, Ui.t("Сменить", "Cambiar"), false));
        change.setOnClickListener(v -> pickPart(part));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 6);
        card.addView(change, blp);
        return card;
    }

    private void rebuildCategory() {
        if (tabContent == null) return;
        tabContent.removeAllViews();
        paintView = null;
        paletteRow = null;
        eraserBtn = null;
        undoBtn = null;
        brushBtns.clear();
        refreshCatPills();
        if ("paint".equals(category)) {
            buildPaintTab();
            return;
        }
        final String[] parts = partsOf(category);
        int cols = 2;
        LinearLayout row = null;
        for (int i = 0; i < parts.length; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                tabContent.addView(row, Ui.gap(this, 8));
            }
            View card = buildPartCard(parts[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % cols != 0) lp.leftMargin = Ui.dp(this, 8);
            row.addView(card, lp);
        }
        if (row != null && parts.length % cols != 0) {
            View filler = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
            lp.leftMargin = Ui.dp(this, 8);
            row.addView(filler, lp);
        }
        int idx = catIndex(category);
        if (idx >= 0 && idx < CATS.length - 1) {
            final String next = CATS[idx + 1];
            Button nextBtn = small(Ui.button(this, Ui.t("Далее: ", "Siguiente: ") + catName(next) + " →", false));
            nextBtn.setOnClickListener(v -> {
                category = next;
                rebuildCategory();
                if (rightScroll != null) rightScroll.scrollTo(0, 0);
            });
            tabContent.addView(nextBtn, Ui.gap(this, 10));
        }
    }

    // ------------------------------------------------------------------ picker with search and thumbnails

    private static final class Candidate {
        final boolean original, slim, library;
        final String id, name, source;
        SkinModel model;

        Candidate(boolean original, boolean slim, boolean library, String id, String name, String source, SkinModel model) {
            this.original = original;
            this.slim = slim;
            this.library = library;
            this.id = id;
            this.name = name;
            this.source = source;
            this.model = model;
        }
    }

    private static final class PickerState {
        final List<Candidate> all = new ArrayList<>();
        final List<Candidate> filtered = new ArrayList<>();
        int shown;
        LinearLayout grid;
        Button more;
        TextView count;
        AlertDialog dialog;
    }

    private void pickPart(final String part) {
        List<Candidate> all = new ArrayList<>();
        all.add(new Candidate(true, base.slim, false, "", Ui.t("Оригинал (базовая скина)", "Original (skin base)"), "", base.copy()));
        Set<String> seen = new HashSet<>();
        for (SkinStore.Saved s : store.library.list()) {
            if (seen.add(s.id)) all.add(new Candidate(false, s.slim, true, s.id, s.name, s.source, null));
        }
        for (SkinStore.Saved s : store.recent.list()) {
            if (seen.add(s.id)) all.add(new Candidate(false, s.slim, false, s.id, s.name, s.source, null));
        }
        showPicker(part, all);
    }

    private boolean isCurrentChoice(String part, Candidate c) {
        SkinModel m = partSrc.get(part);
        if (c.original) return m == null;
        if (m == null) return false;
        return nameOf(m).equals(c.name) && m.slim == c.slim;
    }

    private SkinModel loadCandidate(Candidate c) {
        if (c.model != null) return c.model;
        SkinModel m = null;
        if (c.library) m = store.library.load(c.id, c.slim);
        if (m == null) m = store.library.load(c.id, c.slim);
        if (m == null) m = store.recent.load(c.id, c.slim);
        if (m != null) {
            m.name = c.name;
            c.model = m;
        }
        return m;
    }

    private void showPicker(final String part, List<Candidate> all) {
        final PickerState st = new PickerState();
        st.all.addAll(all);
        st.filtered.addAll(all);
        st.shown = PICKER_PAGE;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        box.setPadding(p, Ui.dp(this, 6), p, 0);
        final EditText search = Ui.field(this, Ui.t("Поиск по названию или источнику", "Buscar por nombre o fuente"));
        search.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
        box.addView(search);
        st.count = Ui.text(this, "", 11, Ui.MUTED, false);
        box.addView(st.count, Ui.gap(this, 6));
        st.grid = new LinearLayout(this);
        st.grid.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(st.grid);
        int gh = (int) Math.min(Ui.dp(this, 420), getResources().getDisplayMetrics().heightPixels * 0.46f);
        box.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, gh));
        st.more = small(Ui.button(this, Ui.t("Показать ещё", "Mostrar más"), false));
        box.addView(st.more, Ui.gap(this, 8));

        st.dialog = new AlertDialog.Builder(this)
                .setTitle(partName(part) + " · " + Ui.t("выбрать скину", "elegir skin"))
                .setView(box)
                .setNegativeButton(Ui.t("Закрыть", "Cerrar"), null)
                .create();
        final TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                filterPicker(st, s.toString());
                st.shown = PICKER_PAGE;
                renderPicker(part, st);
            }
        };
        search.addTextChangedListener(watcher);
        st.more.setOnClickListener(v -> {
            st.shown += PICKER_PAGE;
            renderPicker(part, st);
        });
        renderPicker(part, st);
        st.dialog.show();
    }

    private void filterPicker(PickerState st, String query) {
        st.filtered.clear();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            st.filtered.addAll(st.all);
            return;
        }
        for (Candidate c : st.all) {
            String hay = (c.name + " " + c.source + (c.original ? " original оригинал" : "")).toLowerCase(Locale.ROOT);
            if (hay.contains(q)) st.filtered.add(c);
        }
    }

    private void renderPicker(final String part, final PickerState st) {
        st.grid.removeAllViews();
        int total = st.filtered.size();
        int end = Math.min(total, st.shown);
        st.count.setText(Ui.t("Найдено: ", "Encontradas: ") + total + Ui.t(" · показано ", " · mostradas ") + end);
        st.more.setVisibility(end < total ? View.VISIBLE : View.GONE);
        int cols = 3;
        LinearLayout row = null;
        for (int i = 0; i < end; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                st.grid.addView(row, Ui.gap(this, i == 0 ? 4 : 8));
            }
            final Candidate c = st.filtered.get(i);
            View card = buildPickerCard(part, c, st);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % cols != 0) lp.leftMargin = Ui.dp(this, 8);
            row.addView(card, lp);
        }
        if (row != null && end % cols != 0) {
            for (int k = end % cols; k < cols; k++) {
                View filler = new View(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.leftMargin = Ui.dp(this, 8);
                row.addView(filler, lp);
            }
        }
        if (total == 0) {
            TextView empty = Ui.text(this, Ui.t("Ничего не найдено. Попробуй другое слово или загрузи скины во вкладке Skins.", "Nada encontrado. Prueba otra palabra o descarga skins en la pestaña Skins."), 12, Ui.MUTED, false);
            st.grid.addView(empty, Ui.gap(this, 14));
        }
    }

    private View buildPickerCard(final String part, final Candidate c, final PickerState st) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Ui.dp(this, 6);
        card.setPadding(p, p, p, p);
        boolean current = isCurrentChoice(part, c);
        card.setBackground(Ui.ripple(Ui.rounded(this, current ? 0x266B4BFF : 0x17FFFFFF,
                current ? 0xFF6B4BFF : Ui.STROKE_SOFT, 12), 12, this));

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumb.setBackground(Ui.rounded(this, 0x33100E20, Ui.STROKE_SOFT, 10));
        SkinModel m = loadCandidate(c);
        if (m != null) {
            int tw = Math.max(1, Ui.dp(this, 74)), th = Math.max(1, Ui.dp(this, 86));
            Bitmap tex = SkinStore.bitmap(m.px, 64, 64);
            Bitmap prev = SkinPainter.preview(tex, null, c.slim, tw, th, -24f, 8f);
            tex.recycle();
            thumb.setImageBitmap(prev);
        }
        card.addView(thumb, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 80)));

        TextView name = Ui.text(this, c.name, 11, Ui.TEXT, true);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name, Ui.gap(this, 4));

        String meta = c.original ? Ui.t("базовая", "skin base")
                : (c.slim ? "Slim" : Ui.t("Классика", "Clásico")) + (c.source == null || c.source.isEmpty() ? "" : " · " + c.source);
        TextView info = Ui.text(this, meta, 10, Ui.MUTED, false);
        info.setGravity(Gravity.CENTER);
        info.setSingleLine(true);
        info.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(info, Ui.gap(this, 1));

        card.setOnClickListener(v -> choosePart(part, c, st));
        return card;
    }

    private void choosePart(String part, Candidate c, PickerState st) {
        if (c.original) {
            partSrc.remove(part);
        } else {
            SkinModel m = loadCandidate(c);
            if (m == null) return;
            SkinModel copy = m.copy();
            copy.name = c.name;
            partSrc.put(part, copy);
        }
        if (st.dialog != null) st.dialog.dismiss();
        updatePreview();
        rebuildProbando();
        rebuildCategory();
    }

    // ------------------------------------------------------------------ paint tab

    private void buildPaintTab() {
        TextView hint = Ui.text(this, Ui.t("Коснись текстуры, чтобы покрасить пиксели. Выбери цвет, размер кисти или «Ластик» (прозрачный пиксель).",
                "Toca la textura para pintar píxeles. Elige color, tamaño de pincel o «Borrador» (píxel transparente)."), 11, Ui.MUTED, false);
        tabContent.addView(hint, Ui.gap(this, 8));

        paintView = new SkinPaintView(this);
        paintView.setColor(activeColor);
        paintView.setEraser(eraser);
        paintView.setBrush(brush);
        paintView.setListener(new SkinPaintView.Listener() {
            @Override
            public void onStrokeStart() {
                undo.push(new PaintSnapshot(painted.clone(), paintPx.clone(), paintedCount));
                while (undo.size() > MAX_UNDO) undo.removeLast();
                refreshPaintControls();
            }

            @Override
            public void onPaint(int index, int color) {
                if (!painted[index]) {
                    painted[index] = true;
                    paintedCount++;
                }
                paintPx[index] = color;
                if (previewTex != null) previewTex.setPixel(index & 63, index >> 6, color);
                if (view3d != null) view3d.invalidate();
            }

            @Override
            public void onStrokeEnd(boolean changed) {
                if (changed) {
                    refreshPaintControls();
                    rebuildProbando();
                }
            }
        });
        HorizontalScrollView toolsScroll = new HorizontalScrollView(this);
        toolsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        eraserBtn = tiny(Ui.button(this, Ui.t("Ластик", "Borrador"), false));
        eraserBtn.setOnClickListener(v -> {
            eraser = !eraser;
            if (paintView != null) paintView.setEraser(eraser);
            refreshPaintControls();
            refreshPalette();
        });
        tools.addView(eraserBtn);
        for (final int size : new int[] {1, 2, 4}) {
            Button b = tiny(Ui.button(this, String.valueOf(size), false));
            b.setMinWidth(Ui.dp(this, 42));
            b.setMinimumWidth(Ui.dp(this, 42));
            b.setOnClickListener(v -> {
                brush = size;
                if (paintView != null) paintView.setBrush(size);
                refreshPaintControls();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = Ui.dp(this, 6);
            tools.addView(b, lp);
            brushBtns.put(size, b);
        }
        undoBtn = tiny(Ui.button(this, Ui.t("Отменить", "Deshacer"), false));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ulp.leftMargin = Ui.dp(this, 6);
        undoBtn.setOnClickListener(v -> undoPaint());
        tools.addView(undoBtn, ulp);
        toolsScroll.addView(tools);
        tabContent.addView(toolsScroll, Ui.gap(this, 8));

        ScrollView ps = new ScrollView(this);
        ps.setHorizontalScrollBarEnabled(false);
        paletteRow = new LinearLayout(this);
        paletteRow.setOrientation(LinearLayout.HORIZONTAL);
        ps.addView(paletteRow);
        tabContent.addView(ps, Ui.gap(this, 8));
        refreshPalette();
        refreshPaintControls();

        LinearLayout.LayoutParams pv = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 260));
        pv.topMargin = Ui.dp(this, 8);
        tabContent.addView(paintView, pv);
        paintView.setPixels(result.px);
    }

    private void refreshPalette() {
        if (paletteRow == null) return;
        paletteRow.removeAllViews();
        for (final int color : PALETTE) {
            View sw = new View(this);
            boolean sel = !eraser && color == activeColor;
            sw.setBackground(Ui.ripple(Ui.rounded(this, color, sel ? 0xFFFFFFFF : 0x40FFFFFF, 11), 11, this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
            if (paletteRow.getChildCount() > 0) lp.leftMargin = Ui.dp(this, 6);
            sw.setOnClickListener(v -> {
                activeColor = color;
                eraser = false;
                if (paintView != null) {
                    paintView.setColor(color);
                    paintView.setEraser(false);
                }
                refreshPalette();
                refreshPaintControls();
            });
            paletteRow.addView(sw, lp);
        }
    }

    private void refreshPaintControls() {
        if (eraserBtn != null) {
            eraserBtn.setText(eraser ? Ui.t("Ластик ✓", "Borrador ✓") : Ui.t("Ластик", "Borrador"));
            styleToggle(eraserBtn, eraser);
        }
        for (Map.Entry<Integer, Button> e : brushBtns.entrySet()) styleToggle(e.getValue(), e.getKey() == brush);
        if (undoBtn != null) {
            boolean canUndo = !undo.isEmpty();
            undoBtn.setEnabled(canUndo);
            undoBtn.setAlpha(canUndo ? 1f : 0.45f);
        }
    }

    private void undoPaint() {
        if (undo.isEmpty()) return;
        PaintSnapshot s = undo.pop();
        System.arraycopy(s.painted, 0, painted, 0, painted.length);
        System.arraycopy(s.px, 0, paintPx, 0, paintPx.length);
        paintedCount = s.count;
        updatePreview();
        refreshPaintControls();
        rebuildProbando();
    }

    // ------------------------------------------------------------------ save/apply

    private void saveSkin() {
        SkinModel out = compose();
        SkinStore.Saved s = store.library.put(out.px, out.slim, displayName(), sourceLabel());
        android.widget.Toast.makeText(this, s == null
                ? Ui.t("Не удалось сохранить", "No se pudo guardar")
                : Ui.t("Сохранено в библиотеку: ", "Guardado en biblioteca: ") + s.name,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private void applySkin() {
        SkinModel out = compose();
        String n = displayName();
        SkinStore.applySkin(home, out.px, out.slim);
        store.recent.put(out.px, out.slim, n, sourceLabel());
        android.widget.Toast.makeText(this, Ui.t("Скин применён ✓", "Skin aplicado ✓"), android.widget.Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }
}
