package dev.horizonlab.horizon;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;

/**
 * Horizon's launcher look for Android, after the desktop launcher's Glass style
 * (crates/horizon-theme/src/glass.rs): frosted violet plates over the Horizon backdrop, white
 * text at a few opacities, one violet accent, Geist for text and Bricolage Grotesque for
 * headings (both SIL OFL, bundled in assets/fonts). The brand artwork (backdrop, wordmark, mark
 * and gallery pictures) is the desktop launcher's own, bundled in assets/brand and assets/gallery.
 */
final class Ui {
    // Palette (horizon-theme glass.rs).
    static final int PAGE = 0xFF0A0919;
    static final int ACCENT = 0xFF6B4BFF;
    static final int ACCENT_HI = 0xFF9A86FF;
    static final int ACCENT_SOFT = 0xFFB4A5FF;
    static final int TEXT = 0xFFFFFFFF;
    static final int TEXT_STRONG = 0xCCFFFFFF;
    static final int TEXT_BODY = 0xB3FFFFFF;
    static final int MUTED = 0xA6FFFFFF;
    static final int FAINT = 0x80FFFFFF;
    static final int GREEN = 0xFF4ADE80;
    static final int WARN = 0xFFF2C46B;
    static final int DANGER = 0xFFFF8A8A;
    static final int PLATE = 0xB31A162E;
    static final int PLATE_STRONG = 0xD91A162E;
    static final int PLATE_FILL = 0xA61A162E;
    static final int STROKE = 0x24FFFFFF;
    static final int STROKE_SOFT = 0x1AFFFFFF;
    static final int FIELD_FILL = 0x14FFFFFF;
    static final int SELECTED = 0x26FFFFFF;

    // Legacy names the older screens use.
    static final int BG = PAGE;
    static final int CARD = PLATE_FILL;
    static final int EDGE = STROKE;
    static final int GREEN_DARK = 0xFF2E7D4F;
    static final int SHADOW = 0x66000000;

    private static final HashMap<String, Typeface> FONTS = new HashMap<>();
    private static final HashMap<String, Bitmap> IMAGES = new HashMap<>();

    private Ui() {}

    static boolean ru() {
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    /**
     * The launcher's texts come in pairs whose first half is Russian in some places and Spanish
     * in others (the second is then Spanish or English): pick the half the phone's language reads.
     */
    static String t(String first, String second) {
        if (first.equals(second)) return first;
        String lang = Locale.getDefault().getLanguage();
        boolean russian = false;
        for (int i = 0; i < first.length() && !russian; i++) {
            char ch = first.charAt(i);
            russian = ch >= 0x400 && ch <= 0x4FF;
        }
        if ("ru".equals(lang)) return russian ? first : second;
        if ("es".equals(lang)) return russian ? second : first;
        return second;
    }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** One old "game pixel"; kept for callers that still ask for it. */
    static int px(Context c) {
        return Math.max(2, dp(c, 2));
    }

    private static Typeface face(Context c, String name, Typeface fallback) {
        synchronized (FONTS) {
            Typeface f = FONTS.get(name);
            if (f != null) return f;
            try {
                f = Typeface.createFromAsset(c.getAssets(), "fonts/" + name);
            } catch (Throwable e) {
                f = fallback;
            }
            FONTS.put(name, f);
            return f;
        }
    }

    /** The UI font: Geist. */
    static Typeface font(Context c) {
        return face(c, "Geist-Regular.ttf", Typeface.SANS_SERIF);
    }

    static Typeface medium(Context c) {
        return face(c, "Geist-Medium.ttf", Typeface.DEFAULT_BOLD);
    }

    static Typeface semi(Context c) {
        return face(c, "Geist-SemiBold.ttf", Typeface.DEFAULT_BOLD);
    }

    /** Headings: Bricolage Grotesque Display (Bold). */
    static Typeface display(Context c) {
        return face(c, "BricolageGrotesqueDisplay-Bold.ttf", Typeface.DEFAULT_BOLD);
    }

    /** Section and card titles: Bricolage Grotesque Heading (SemiBold). */
    static Typeface heading(Context c) {
        return face(c, "BricolageGrotesqueHeading-SemiBold.ttf", Typeface.DEFAULT_BOLD);
    }

    static Typeface mono(Context c) {
        return face(c, "GeistMono-Regular.ttf", Typeface.MONOSPACE);
    }

    /** A rounded plate, field or pill (radius in dp; 0 picks the glass default of 14 dp). */
    static GradientDrawable rounded(Context c, int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius > 0 ? radius : 14));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    /** A glass plate: the launcher's card surface. */
    static GradientDrawable plate(Context c, float radiusDp) {
        return rounded(c, PLATE, STROKE, radiusDp);
    }

    /** A press ripple over a rounded content drawable. */
    static Drawable ripple(Drawable content, float radiusDp, Context c) {
        android.graphics.drawable.ShapeDrawable mask = new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.RoundRectShape(
                        new float[] {dp(c, radiusDp), dp(c, radiusDp), dp(c, radiusDp), dp(c, radiusDp),
                                dp(c, radiusDp), dp(c, radiusDp), dp(c, radiusDp), dp(c, radiusDp)},
                        null, null));
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), content, mask);
    }

    /** The Horizon backdrop: the animated sunset (frames from the video, 8 fps) or its still, cropped to fill under dark veils. */
    static class Backdrop extends View {
        private static final int BG_FRAMES = 80;
        private static final long BG_FRAME_MS = 125; // 8 fps (the video is 24 fps): smooth for a slow sunset with a third of the work
        private static final int BG_W = 448, BG_H = 252;
        private static final java.util.concurrent.ExecutorService BG_LOADER =
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "horizon-backdrop");
                    t.setDaemon(true);
                    return t;
                });
        private static final java.util.List<java.lang.ref.WeakReference<Backdrop>> LIVE = new java.util.ArrayList<>();

        private Bitmap image;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint framePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect(), dst = new Rect();
        private Shader veil;
        private int veilW = -1, veilH = -1;
        private boolean loaded;
        private Bitmap front, spare;
        private boolean spareReady, running, attached, visible = true, frameFailed;
        private int nextFrame, animGen;

        Backdrop(Context c) {
            super(c);
            setBackgroundColor(PAGE);
        }

        private void load() {
            loaded = true;
            image = bitmap(getContext(), "brand/backdrop.webp");
        }

        /** Whether the launcher's "Fondo animado" switch is on (Ajustes > Pantalla). */
        static boolean animEnabled(Context c) {
            return c.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("bg_anim", true);
        }

        /** Re-reads the switch for every backdrop on screen. Call on the UI thread. */
        static void refreshAll() {
            synchronized (LIVE) {
                for (int i = LIVE.size() - 1; i >= 0; i--) {
                    Backdrop b = LIVE.get(i).get();
                    if (b == null) LIVE.remove(i);
                    else b.updateAnimation();
                }
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            synchronized (LIVE) {
                LIVE.add(new java.lang.ref.WeakReference<>(this));
            }
            updateAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            updateAnimation();
            synchronized (LIVE) {
                for (int i = LIVE.size() - 1; i >= 0; i--) {
                    Backdrop b = LIVE.get(i).get();
                    if (b == null || b == this) LIVE.remove(i);
                }
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            visible = visibility == VISIBLE;
            updateAnimation();
        }

        private void updateAnimation() {
            boolean want = attached && visible && !frameFailed && animEnabled(getContext());
            if (want == running) return;
            running = want;
            animGen++;
            removeCallbacks(tick);
            if (want) {
                if (spare == null || spare.isRecycled()) spare = Bitmap.createBitmap(BG_W, BG_H, Bitmap.Config.ARGB_8888);
                spareReady = false;
                requestFrame();
                postDelayed(tick, BG_FRAME_MS);
            } else {
                invalidate();
            }
        }

        private void requestFrame() {
            if (!running || spare == null) return;
            final int gen = animGen, index = nextFrame;
            nextFrame = (index + 1) % BG_FRAMES;
            final Bitmap target = spare;
            final Context app = getContext().getApplicationContext();
            BG_LOADER.execute(() -> {
                Bitmap b = null;
                try (InputStream in = app.getAssets().open(String.format(Locale.ROOT, "bg/f%03d.webp", index))) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    o.inSampleSize = 1;
                    o.inBitmap = target;
                    try {
                        b = BitmapFactory.decodeStream(in, null, o);
                    } catch (Throwable reuseFailed) {
                        b = null;
                    }
                } catch (Throwable ignored) {
                }
                if (b == null) {
                    // Second try without bitmap reuse (some decoders refuse it for a given format).
                    try (InputStream in = app.getAssets().open(String.format(Locale.ROOT, "bg/f%03d.webp", index))) {
                        b = BitmapFactory.decodeStream(in);
                    } catch (Throwable ignored) {
                    }
                }
                final Bitmap decoded = b;
                post(() -> {
                    if (gen != animGen || !running) return;
                    if (decoded == null) {
                        frameFailed = true;
                        running = false;
                        removeCallbacks(tick);
                        invalidate();
                        return;
                    }
                    if (decoded != target) spare = decoded;
                    spareReady = true;
                });
            });
        }

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                if (spareReady && spare != null) {
                    Bitmap old = front;
                    front = spare;
                    spare = (old != null && !old.isRecycled()) ? old : null;
                    spareReady = false;
                    if (spare == null) spare = Bitmap.createBitmap(BG_W, BG_H, Bitmap.Config.ARGB_8888);
                    requestFrame();
                    invalidate();
                }
                postDelayed(this, BG_FRAME_MS);
            }
        };

        private void drawCover(Canvas c, Bitmap bm, int w, int h, Paint p) {
            float scale = Math.max(w / (float) bm.getWidth(), h / (float) bm.getHeight());
            int sw = (int) Math.ceil(w / scale), sh = (int) Math.ceil(h / scale);
            int left = (bm.getWidth() - sw) / 2, top = (bm.getHeight() - sh) / 2;
            src.set(left, top, left + sw, top + sh);
            dst.set(0, 0, w, h);
            c.drawBitmap(bm, src, dst, p);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!loaded) load();
            int w = getWidth(), h = getHeight();
            Bitmap frame = running ? front : null;
            if (frame != null && !frame.isRecycled()) {
                drawCover(c, frame, w, h, framePaint);
            } else if (image != null) {
                drawCover(c, image, w, h, paint);
            } else {
                paint.setShader(new LinearGradient(0, 0, 0, h,
                        new int[] {0xFF0A0919, 0xFF171034, 0xFF3A1F5C, 0xFF6B3B7A},
                        null, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }
            // Dark veils: top for the chrome, bottom for the cards, a touch in the middle.
            // The shader is kept while the size stays the same (no allocation per redraw).
            if (veil == null || veilW != w || veilH != h) {
                veil = new LinearGradient(0, 0, 0, h,
                        new int[] {0xB30A0919, 0x4D0A0919, 0x730A0919, 0xE60A0919},
                        new float[] {0f, 0.32f, 0.62f, 1f}, Shader.TileMode.CLAMP);
                veilW = w;
                veilH = h;
            }
            paint.setShader(veil);
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }
    }

    /** The title-screen background: the desktop launcher's backdrop. */
    static final class Panorama extends Backdrop {
        Panorama(Context c) {
            super(c);
        }
    }

    /** A full-screen backdrop with a centered glass card; returns the card to fill. */
    static LinearLayout card(Activity a) {
        FrameLayout root = new FrameLayout(a);
        root.addView(new Backdrop(a), new FrameLayout.LayoutParams(-1, -1));
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout center = new FrameLayout(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 26);
        card.setPadding(p, p, p, p);
        card.setBackground(plate(a, 24));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.min(dp(a, 600), a.getResources().getDisplayMetrics().widthPixels - dp(a, 32)),
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        lp.setMargins(0, dp(a, 16), 0, dp(a, 16));
        center.addView(card, lp);
        scroll.addView(center);
        root.addView(scroll);
        a.setContentView(root);
        return card;
    }

    /** Body text in Geist. */
    static TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(bold ? semi(c) : font(c));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(c, 2), 1.12f);
        t.setPadding(0, dp(c, 2), 0, dp(c, 2));
        return t;
    }

    /** A small section label (caption above a card or group). */
    static TextView label(Context c, String s) {
        TextView t = text(c, s, 12, TEXT_BODY, true);
        t.setLetterSpacing(0.02f);
        return t;
    }

    /** A big display title in Bricolage Grotesque Display. */
    static TextView display(Context c, String s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(display(c));
        t.setIncludeFontPadding(false);
        t.setLetterSpacing(-0.02f);
        t.setLineSpacing(0, 0.98f);
        return t;
    }

    /** A heading in Bricolage Grotesque Heading. */
    static TextView heading(Context c, String s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(heading(c));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0, 1.05f);
        return t;
    }

    /** A pill chip: status, version, counts. */
    static TextView chip(Context c, String s, int color) {
        TextView t = text(c, s, 12, color, false);
        t.setTypeface(medium(c));
        t.setPadding(dp(c, 12), dp(c, 5), dp(c, 12), dp(c, 5));
        t.setBackground(rounded(c, 0x1AFFFFFF, STROKE_SOFT, 100));
        return t;
    }

    static int shade(int color) {
        return Color.rgb(Color.red(color) / 4, Color.green(color) / 4, Color.blue(color) / 4);
    }

    /** The button of the glass look: violet gradient for the primary action, frosted plate otherwise. */
    static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(primary ? 16 : 14);
        b.setTypeface(primary ? semi(c) : medium(c));
        b.setTextColor(new ColorStateList(
                new int[][] {new int[] {-android.R.attr.state_enabled}, new int[] {}},
                new int[] {0x80FFFFFF, primary ? Color.WHITE : 0xF2FFFFFF}));
        b.setMinHeight(dp(c, primary ? 52 : 44));
        b.setMinimumHeight(dp(c, primary ? 52 : 44));
        b.setPadding(dp(c, 18), dp(c, primary ? 12 : 8), dp(c, 18), dp(c, primary ? 12 : 8));
        b.setStateListAnimator(null);
        b.setSoundEffectsEnabled(true);
        if (primary) {
            b.setBackground(ripple(gradient(c, 16), 16, c));
        } else {
            b.setBackground(ripple(rounded(c, 0x1AFFFFFF, STROKE, 14), 14, c));
        }
        b.setBackgroundTintList(null);
        return b;
    }

    /** The primary action's violet gradient (the desktop launcher's Play button). */
    static GradientDrawable gradient(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0xFF6B4BFF, 0xFF8E63FF});
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** A quiet text-only button for links and small actions. */
    static Button link(Context c, String s) {
        Button b = button(c, s, false);
        b.setBackground(ripple(rounded(c, 0x0FFFFFFF, 0, 12), 12, c));
        b.setBackgroundTintList(null);
        b.setMinHeight(dp(c, 38));
        b.setMinimumHeight(dp(c, 38));
        b.setTextSize(13);
        b.setTextColor(new ColorStateList(
                new int[][] {new int[] {-android.R.attr.state_enabled}, new int[] {}},
                new int[] {0x66FFFFFF, 0xE6FFFFFF}));
        return b;
    }

    static LinearLayout.LayoutParams gap(Context c, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, top);
        return lp;
    }

    static LinearLayout.LayoutParams gaps(Context c, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, left), dp(c, top), dp(c, right), dp(c, bottom));
        return lp;
    }

    /** A section header: a small label above the rows that follow (empty title: a thin rule). */
    static void section(LinearLayout card, String title) {
        Context c = card.getContext();
        if (title == null || title.isEmpty()) {
            View line = new View(c);
            line.setBackgroundColor(0x14FFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
            lp.topMargin = dp(c, 16);
            lp.bottomMargin = dp(c, 4);
            card.addView(line, lp);
            return;
        }
        TextView t = label(c, title);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 18);
        lp.bottomMargin = dp(c, 4);
        card.addView(t, lp);
    }

    /** A glass card: vertical panel with padding. */
    static LinearLayout panel(Context c, int padDp) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, padDp);
        l.setPadding(p, p, p, p);
        l.setBackground(rounded(c, PLATE_FILL, STROKE, 20));
        return l;
    }

    /** A glass text field. */
    static EditText field(Context c, String hint) {
        EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setTextSize(15);
        e.setTextColor(TEXT);
        e.setHintTextColor(0x73FFFFFF);
        e.setHint(hint);
        e.setTypeface(font(c));
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        e.setBackground(rounded(c, FIELD_FILL, STROKE, 12));
        e.setBackgroundTintList(null);
        e.setSelectAllOnFocus(false);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        return e;
    }

    /** Loads a bundled picture once. */
    static Bitmap bitmap(Context c, String asset) {
        synchronized (IMAGES) {
            Bitmap b = IMAGES.get(asset);
            if (b != null) return b;
            try (InputStream in = c.getAssets().open(asset)) {
                b = BitmapFactory.decodeStream(in);
            } catch (Throwable e) {
                b = null;
            }
            if (b != null) IMAGES.put(asset, b);
            return b;
        }
    }

    private static final java.util.concurrent.ExecutorService PICTURES =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "horizon-pictures");
                t.setDaemon(true);
                return t;
            });

    /** A bundled image in an ImageView, cropped to fill and clipped to rounded corners; decoded off the UI thread. */
    static ImageView picture(Context c, final String asset, float radiusDp, int heightDp, boolean fitWidth) {
        final ImageView v = new ImageView(c);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackground(rounded(c, 0x261A162E, STROKE_SOFT, radiusDp));
        v.setClipToOutline(true);
        v.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        if (heightDp > 0) {
            v.setLayoutParams(new LinearLayout.LayoutParams(fitWidth ? LinearLayout.LayoutParams.MATCH_PARENT : dp(c, heightDp), dp(c, heightDp)));
        }
        v.setTag(asset);
        final Context app = c.getApplicationContext();
        PICTURES.execute(() -> {
            final Bitmap b = bitmap(app, asset);
            if (b == null) return;
            v.post(() -> {
                if (asset.equals(v.getTag())) v.setImageBitmap(b);
            });
        });
        return v;
    }

    /** The Zarcont wordmark (the desktop launcher's title-dark.png), drawn at heightDp tall. */
    static ImageView wordmark(Context c, int heightDp) {
        ImageView v = new ImageView(c);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setAdjustViewBounds(true);
        Bitmap b = bitmap(c, "brand/title-dark.webp");
        if (b != null) {
            v.setImageBitmap(b);
            int w = Math.round(heightDp * (b.getWidth() / (float) b.getHeight()));
            v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, w), dp(c, heightDp)));
        } else {
            v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, heightDp)));
        }
        return v;
    }

    /** The Horizon mark (brand icon.png) at sizeDp square. */
    static ImageView mark(Context c, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap b = bitmap(c, "brand/icon.webp");
        if (b != null) v.setImageBitmap(b);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** A rounded progress bar, 0..1000, in the accent gradient. */
    static final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int value;

        Bar(Context c) {
            super(c);
            setMinimumHeight(dp(c, 10));
        }

        void set(int permille) {
            value = Math.max(0, Math.min(1000, permille));
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), dp(getContext(), 10));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight(), r = h / 2f;
            rect.set(0, 0, getWidth(), h);
            paint.setShader(null);
            paint.setColor(0x1FFFFFFF);
            canvas.drawRoundRect(rect, r, r, paint);
            if (value > 0) {
                rect.set(0, 0, Math.max(h, getWidth() * value / 1000f), h);
                paint.setShader(new LinearGradient(0, 0, getWidth(), 0, 0xFF6B4BFF, 0xFFB4A5FF, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(rect, r, r, paint);
                paint.setShader(null);
            }
        }
    }

    /** Kept for source compatibility with older callers. */
    static final class Panel extends Drawable {
        private final Paint paint = new Paint();
        private final int fill, stroke;

        Panel(int unit, int fill, int stroke) {
            this.fill = fill;
            this.stroke = stroke;
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            paint.setColor(fill);
            c.drawRect(b, paint);
            if (stroke != 0) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(stroke);
                c.drawRect(b.left + 1, b.top + 1, b.right - 1, b.bottom - 1, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }

        @Override public boolean getPadding(Rect padding) { return false; }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}