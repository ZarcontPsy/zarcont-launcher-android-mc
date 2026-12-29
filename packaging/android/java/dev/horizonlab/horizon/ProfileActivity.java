package dev.horizonlab.horizon;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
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
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Horizon's launcher on Android, in the desktop launcher's Glass look: a frosted sidebar with
 * the instance and the player, the top tab strip (Home, Friends, Settings, Beta) and glass
 * cards over the Horizon backdrop. The desktop launcher's artwork (backdrop, wordmark, mark,
 * gallery) and fonts (Geist, Bricolage Grotesque) are bundled in the APK's assets.
 */
public class ProfileActivity extends Activity implements View.OnClickListener {
    private static final int PICK = 7;
    private static final int PICK_DRIVER = 8;
    /** Opens the page with the account (SetupActivity, before the game files are downloaded). */
    static final String EXTRA_ACCOUNT = "account";
    private static final int SETTINGS_PAGE = 3;
    private boolean startingGame;
    private static final int PICK_CAPE = 12;
    private File dir;
    private EditText name;
    private TextView message;
    private SkinView preview;
    private Button pick, model, play, driver, systemDriver, microsoft, signOut;
    private TextView driverStatus, accountStatus, accountChip;
    private LinearLayout codeBox;
    private TextView code, codeHint;
    private Button copy, browser, mods;
    private Button folder, via;
    private TextView folderStatus;
    private boolean waitingAccess;
    private String verifyUri = "https://www.microsoft.com/link";
    private boolean slim;

    // Glass launcher additions.
    private Button[] perfButtons;
    private TextView perfInfo;
    private TextView friendsInfo;
    private EditText joinField;
    private TextView heroPerfChip, heroFriendsChip;
    private static final String SUPPORT_URL =
            "https://github.com/ZarcontPsy/zarcont-launcher-android-mc/blob/main/APOYAR.md";
    private final Button[] navTabs = new Button[5];
    private final View[] pages = new View[5];
    private final FrameLayout[] pageSlots = new FrameLayout[5];
    private final boolean[] pageBuilt = new boolean[5];
    private int currentPage = 0;
    private ContentPage contentPage;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dir = new File(SetupActivity.home(this));
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);

        int pad = Ui.dp(this, 14);
        FrameLayout root = new FrameLayout(this);
        root.addView(new Ui.Backdrop(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(pad, pad, pad, pad);
        root.addView(body, new FrameLayout.LayoutParams(-1, -1));

        int total = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 42);
        int side = Math.max(Ui.dp(this, 236), Math.min(Ui.dp(this, 330), (int) (total * 0.34f)));
        View sidebar = buildSidebar();
        LinearLayout.LayoutParams sideLp = new LinearLayout.LayoutParams(side, LinearLayout.LayoutParams.MATCH_PARENT);
        body.addView(sidebar, sideLp);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        rightLp.leftMargin = Ui.dp(this, 12);
        body.addView(right, rightLp);
        right.addView(buildTopBar());

        FrameLayout pageHost = new FrameLayout(this);
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        hostLp.topMargin = Ui.dp(this, 10);
        right.addView(pageHost, hostLp);
        // Pages are built the first time they are shown: the launcher opens faster and uses less
        // memory on low-end phones (only Home is built at start).
        for (int i = 0; i < pages.length; i++) {
            FrameLayout slot = new FrameLayout(this);
            pageSlots[i] = slot;
            pages[i] = slot;
            pageHost.addView(slot, new FrameLayout.LayoutParams(-1, -1));
        }

        setContentView(root);
        hideBars();
        refreshAccount();
        updateModel();
        showPreview();
        showPage(getIntent().getBooleanExtra(EXTRA_ACCOUNT, false) ? SETTINGS_PAGE : 0);
        maybeAutoUpdate();
        if (!Storage.asked(this) && !Storage.inShared(this)) {
            root.post(this::askSharedFolder);
        }
    }

    // ------------------------------------------------------------------ sidebar

    private View buildSidebar() {
        // Scrolls when the screen is short (small phones in landscape); the Play button stays reachable.
        ScrollView frame = new ScrollView(this);
        frame.setFillViewport(true);
        frame.setVerticalScrollBarEnabled(false);
        frame.setBackground(Ui.plate(this, 24));
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 12);
        side.setPadding(p, p, p, p);
        frame.addView(side, new FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Brand: the desktop launcher's wordmark.
        ImageView word = Ui.wordmark(this, 22);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        side.addView(word, wl);
        TextView sub = Ui.text(this, "Launcher · Android · v" + version(), 11, Ui.FAINT, false);
        sub.setLetterSpacing(0.04f);
        sub.setSingleLine(true);
        side.addView(sub, Ui.gap(this, 2));

        // Instance card.
        LinearLayout inst = new LinearLayout(this);
        inst.setOrientation(LinearLayout.HORIZONTAL);
        inst.setGravity(Gravity.CENTER_VERTICAL);
        inst.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        inst.setBackground(Ui.rounded(this, 0x1AFFFFFF, Ui.STROKE_SOFT, 16));
        inst.addView(Ui.mark(this, 26));
        LinearLayout instText = new LinearLayout(this);
        instText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams itLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        itLp.leftMargin = Ui.dp(this, 10);
        instText.addView(Ui.text(this, "Zarcont", 15, Ui.TEXT, true));
        TextView st = Ui.text(this, Ui.t("●  Minecraft Java 26.4.1 · listo", "●  Minecraft Java 26.4.1 · ready"), 11, Ui.GREEN, false);
        instText.addView(st);
        inst.addView(instText, itLp);
        side.addView(inst, Ui.gap(this, 8));

        // Player: skin, name, skin picker, arm model, account.
        TextView who = Ui.label(this, Ui.t("Jugador", "Player"));
        side.addView(who, Ui.gap(this, 8));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        preview = new SkinView(this);
        preview.setBackground(Ui.rounded(this, 0x141A162E, Ui.STROKE_SOFT, 14));
        int pv = Ui.dp(this, 6);
        preview.setPadding(pv, pv, pv, pv);
        row.addView(preview, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 74)));
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        flp.leftMargin = Ui.dp(this, 10);
        name = Ui.field(this, "Steve_123");
        name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(16)});
        name.setText(readName());
        fields.addView(name);
        LinearLayout mini = new LinearLayout(this);
        mini.setOrientation(LinearLayout.HORIZONTAL);
        pick = Ui.button(this, Ui.t("Skin…", "Skin…"), false);
        pick.setTextSize(12);
        pick.setMinHeight(Ui.dp(this, 36));
        pick.setMinimumHeight(Ui.dp(this, 36));
        pick.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        pick.setOnClickListener(this);
        mini.addView(pick, new LinearLayout.LayoutParams(0, -2, 1f));
        slim = readModel();
        model = Ui.button(this, "", false);
        model.setTextSize(12);
        model.setMinHeight(Ui.dp(this, 36));
        model.setMinimumHeight(Ui.dp(this, 36));
        model.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        model.setOnClickListener(this);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1f);
        mlp.leftMargin = Ui.dp(this, 6);
        mini.addView(model, mlp);
        fields.addView(mini, Ui.gap(this, 4));
        accountChip = Ui.text(this, "", 11, Ui.MUTED, false);
        fields.addView(accountChip, Ui.gap(this, 4));
        row.addView(fields, flp);
        side.addView(row, Ui.gap(this, 4));

        message = Ui.text(this, "", 12, Ui.WARN, false);
        message.setMaxLines(2);
        side.addView(message, Ui.gap(this, 2));

        View spacer = new View(this);
        side.addView(spacer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        play = Ui.button(this, "▶   " + Ui.t("Jugar", "Play"), true);
        play.setTextSize(19);
        play.setLetterSpacing(0.03f);
        play.setMinHeight(Ui.dp(this, 50));
        play.setMinimumHeight(Ui.dp(this, 50));
        play.setOnClickListener(this);
        side.addView(play, Ui.gap(this, 4));
        TextView note = Ui.text(this, Ui.t("Requiere cuenta con Minecraft: Java Edition", "Needs an account that owns Minecraft: Java Edition"), 11, Ui.FAINT, false);
        note.setGravity(Gravity.CENTER_HORIZONTAL);
        side.addView(note, Ui.gap(this, 2));
        return frame;
    }

    // ------------------------------------------------------------------ top bar

    private LinearLayout buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        strip.setBackground(Ui.rounded(this, 0x8C141026, Ui.STROKE_SOFT, 100));
        String[] titles = {Ui.t("Inicio", "Home"), Ui.t("Contenido", "Content"), Ui.t("Amigos", "Friends"), Ui.t("Ajustes", "Settings"), "Beta"};
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            Button b = new Button(this);
            b.setText(titles[i]);
            b.setAllCaps(false);
            b.setTextSize(12);
            b.setStateListAnimator(null);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setMinHeight(Ui.dp(this, 36));
            b.setMinimumHeight(Ui.dp(this, 36));
            b.setPadding(Ui.dp(this, 11), Ui.dp(this, 6), Ui.dp(this, 11), Ui.dp(this, 6));
            b.setOnClickListener(v -> showPage(index));
            navTabs[i] = b;
            strip.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        bar.addView(strip);

        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        return bar;
    }

    private void ensurePage(int index) {
        if (pageBuilt[index]) return;
        pageBuilt[index] = true;
        View page;
        if (index == 0) {
            page = buildHome();
        } else if (index == 1) {
            if (contentPage == null) contentPage = new ContentPage(this, dir);
            page = contentPage.build();
        } else if (index == 2) {
            page = buildFriends();
        } else if (index == 3) {
            page = buildSettings();
            refreshAccount();
        } else {
            page = buildBeta();
        }
        pageSlots[index].addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showPage(int index) {
        ensurePage(index);
        currentPage = index;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] != null) pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        refreshNav();
        if (index == 0) refreshHomeChips();
        if (index == 1 && contentPage != null) contentPage.onShown();
        if (index == 2) refreshFriendsInfo();
    }

    private void refreshNav() {
        for (int i = 0; i < navTabs.length; i++) {
            if (navTabs[i] == null) continue;
            boolean on = i == currentPage;
            navTabs[i].setBackground(Ui.rounded(this, on ? Ui.SELECTED : 0x00000000, 0, 100));
            navTabs[i].setBackgroundTintList(null);
            navTabs[i].setTextColor(on ? Ui.TEXT : Ui.TEXT_BODY);
            navTabs[i].setTypeface(on ? Ui.semi(this) : Ui.medium(this));
        }
    }

    private ScrollView pageScroll() {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        return s;
    }

    // ------------------------------------------------------------------ Home

    private View buildHome() {
        ScrollView scroll = pageScroll();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 2);
        page.setPadding(pad, pad, pad, Ui.dp(this, 8));
        scroll.addView(page);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(Ui.mark(this, 54));
        LinearLayout heroText = new LinearLayout(this);
        heroText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hlp.leftMargin = Ui.dp(this, 14);
        heroText.addView(Ui.display(this, "Zarcont", 40, Ui.TEXT));
        heroText.addView(Ui.text(this,
                Ui.t("Minecraft: Java Edition 26.4.1 reescrito en Rust. Requiere una cuenta que tenga el juego.",
                        "Minecraft: Java Edition 26.4.1 rewritten in Rust. Needs an account that owns the game."),
                13, Ui.TEXT_BODY, false), Ui.gap(this, 2));
        hero.addView(heroText, hlp);
        page.addView(hero, Ui.gap(this, 2));

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        heroPerfChip = Ui.chip(this, "", Ui.TEXT_STRONG);
        chips.addView(heroPerfChip);
        heroFriendsChip = Ui.chip(this, "", Ui.TEXT_STRONG);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(this, 6);
        chips.addView(heroFriendsChip, clp);
        page.addView(chips, Ui.gap(this, 10));

        // Quick actions card: Play (big) and friends.
        LinearLayout quick = Ui.panel(this, 16);
        LinearLayout qrow = new LinearLayout(this);
        qrow.setOrientation(LinearLayout.HORIZONTAL);
        qrow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout qtext = new LinearLayout(this);
        qtext.setOrientation(LinearLayout.VERTICAL);
        qtext.addView(Ui.heading(this, Ui.t("¿Listo para jugar?", "Ready to play?"), 18, Ui.TEXT));
        qtext.addView(Ui.text(this,
                Ui.t("Pulsa Jugar en la barra lateral. El mundo se abre con el nombre de tu cuenta.",
                        "Press Play in the sidebar. Your world opens with your account's name."),
                12, Ui.TEXT_BODY, false), Ui.gap(this, 2));
        qrow.addView(qtext, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button go = Ui.button(this, "▶  " + Ui.t("Jugar", "Play"), true);
        go.setOnClickListener(v -> onClick(play));
        qrow.addView(go, new LinearLayout.LayoutParams(Ui.dp(this, 150), LinearLayout.LayoutParams.WRAP_CONTENT));
        quick.addView(qrow);
        page.addView(quick, Ui.gap(this, 12));

        // Play with friends card.
        LinearLayout friends = Ui.panel(this, 16);
        friends.addView(Ui.heading(this, Ui.t("Jugar con amigos", "Play with friends"), 17, Ui.TEXT));
        friends.addView(Ui.text(this,
                Ui.t("Códigos de invitación cifrados, misma Wi-Fi o Tailscale (gratis). Nunca se abre ningún puerto del router.",
                        "Encrypted invite codes, same Wi-Fi or Tailscale (free). No router port is ever opened."),
                12, Ui.TEXT_BODY, false), Ui.gap(this, 3));
        Button open = Ui.button(this, Ui.t("Abrir Amigos", "Open Friends"), false);
        open.setOnClickListener(v -> showPage(2));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(Ui.dp(this, 150), LinearLayout.LayoutParams.WRAP_CONTENT);
        olp.topMargin = Ui.dp(this, 10);
        friends.addView(open, olp);
        page.addView(friends, Ui.gap(this, 12));

        // Content hub: skins, mods, resource packs and shaders.
        LinearLayout hub = Ui.panel(this, 16);
        hub.addView(Ui.heading(this, Ui.t("Contenido", "Content"), 17, Ui.TEXT));
        hub.addView(Ui.text(this,
                Ui.t("Skins en 3D con editor de piezas y capas (MineSkin y Mojang), mods, resource packs y shaders de Zarcont y Modrinth. Se actualizan solos.",
                        "3D skins with a parts and layers editor (MineSkin and Mojang), plus mods, resource packs and shaders from Zarcont and Modrinth. They update themselves."),
                12, Ui.TEXT_BODY, false), Ui.gap(this, 3));
        Button openHub = Ui.button(this, Ui.t("Abrir Contenido", "Open Content"), false);
        openHub.setOnClickListener(v -> showPage(1));
        LinearLayout.LayoutParams hubLp = new LinearLayout.LayoutParams(Ui.dp(this, 150), LinearLayout.LayoutParams.WRAP_CONTENT);
        hubLp.topMargin = Ui.dp(this, 10);
        hub.addView(openHub, hubLp);
        page.addView(hub, Ui.gap(this, 12));

        // Support card: opens the project's support page, the only place that lists donation links.
        LinearLayout support = Ui.panel(this, 16);
        support.addView(Ui.heading(this, Ui.t("Apoya el proyecto", "Support the project"), 17, Ui.TEXT));
        support.addView(Ui.text(this,
                Ui.t("Zarcont es gratis. Tu apoyo ayuda a seguir con mejoras, cosméticos y assets propios.",
                        "Zarcont is free. Your support helps fund improvements, cosmetics and original assets."),
                12, Ui.TEXT_BODY, false), Ui.gap(this, 3));
        Button openSupport = Ui.button(this, Ui.t("Cómo apoyar", "How to help"), false);
        openSupport.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL)));
            } catch (Exception e) {
                message.setText(Ui.t("Sin navegador. Abre ", "No browser. Open ") + SUPPORT_URL);
            }
        });
        LinearLayout.LayoutParams supportLp = new LinearLayout.LayoutParams(Ui.dp(this, 150), LinearLayout.LayoutParams.WRAP_CONTENT);
        supportLp.topMargin = Ui.dp(this, 10);
        support.addView(openSupport, supportLp);
        page.addView(support, Ui.gap(this, 12));

        // Gallery: the desktop launcher's / game's pictures.
        LinearLayout gal = Ui.panel(this, 16);
        gal.addView(Ui.heading(this, Ui.t("Galería", "Gallery"), 17, Ui.TEXT));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        String[] pics = {"hero-lookout", "survival", "sunset", "nether", "multiplayer"};
        for (int i = 0; i < pics.length; i++) {
            ImageView im = Ui.picture(this, "gallery/" + pics[i] + ".webp", 14, 132, false);
            im.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 234), Ui.dp(this, 132)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 234), Ui.dp(this, 132));
            if (i > 0) lp.leftMargin = Ui.dp(this, 8);
            strip.addView(im, lp);
        }
        hs.addView(strip);
        gal.addView(hs, Ui.gap(this, 10));
        page.addView(gal, Ui.gap(this, 12));

        refreshHomeChips();
        return scroll;
    }

    private void refreshHomeChips() {
        String mode = readPerfMode();
        String resolved = mode.equals("auto") ? recommendedPerf() : mode;
        String name = resolved.equals("low") ? "Low-end" : resolved.equals("high") ? "Quality" : "Balanced";
        if (heroPerfChip != null) heroPerfChip.setText(Ui.t("Rendimiento: ", "Performance: ") + (mode.equals("auto") ? "Auto → " : "") + name);
        if (heroFriendsChip != null) {
            String addrs = localAddresses();
            boolean tail = addrs.contains("Tailscale/VPN: -") == false;
            heroFriendsChip.setText(tail ? "Amigos: Tailscale + LAN" : "Amigos: LAN / Tailscale");
        }
    }

    // ------------------------------------------------------------------ Friends

    private View buildFriends() {
        ScrollView scroll = pageScroll();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 8));
        scroll.addView(page);

        page.addView(Ui.display(this, Ui.t("Amigos", "Friends"), 30, Ui.TEXT));
        page.addView(Ui.text(this,
                Ui.t("Jugar con amigos sin abrir puertos del router y sin exponer tu red.",
                        "Play with friends without opening router ports and without exposing your network."),
                13, Ui.TEXT_BODY, false), Ui.gap(this, 2));

        LinearLayout card = Ui.panel(this, 16);
        card.addView(Ui.label(this, Ui.t("Tus direcciones", "Your addresses")));
        friendsInfo = Ui.text(this, localAddresses(), 13, Ui.GREEN, true);
        card.addView(friendsInfo, Ui.gap(this, 4));
        card.addView(Ui.text(this,
                Ui.t("1) En el juego: abre tu mundo, pausa (Esc), icono Amigos, Start Sharing. Sale un código de invitación.\n"
                        + "2) Tus amigos: Multijugador → Unirse a un amigo (o Conexión directa) y pegan el código.\n"
                        + "3) Misma Wi-Fi: funciona directo. Amigos fuera de tu Wi-Fi: instala Tailscale (gratis) en ambos y únete a la misma red; el código ya incluye tu IP 100.x.\n"
                        + "4) Relay privado opcional en la pantalla Join a friend del juego.",
                        "1) In game: open your world, pause (Esc), Friends icon, Start Sharing. You get an invite code.\n"
                        + "2) Friends: Multiplayer → Join a Friend (or Direct Connection) and paste the code.\n"
                        + "3) Same Wi-Fi: works directly. Friends elsewhere: install Tailscale (free) on both devices and join the same tailnet; the code already includes your 100.x address.\n"
                        + "4) Optional private relay on the game's Join a Friend screen."),
                12, Ui.TEXT_BODY, false), Ui.gap(this, 8));
        card.addView(Ui.text(this,
                Ui.t("Seguro: sin UPnP/PCP/NAT-PMP, sin STUN, sin IP pública en el código. Cifrado extremo a extremo (SPAKE2 + ChaCha20-Poly1305). Comparte el código solo con amigos y pulsa Stop Sharing al terminar.",
                        "Safe: no UPnP/PCP/NAT-PMP, no STUN, no public IP in the code. End-to-end encrypted (SPAKE2 + ChaCha20-Poly1305). Share the code only with friends and press Stop Sharing when done."),
                12, Ui.MUTED, false), Ui.gap(this, 6));
        page.addView(card, Ui.gap(this, 12));

        LinearLayout join = Ui.panel(this, 16);
        join.addView(Ui.label(this, Ui.t("Unirse a un amigo", "Join a friend")));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        joinField = Ui.field(this, "100.x.y.z:25565  ·  código de invitación");
        row.addView(joinField, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button b = Ui.button(this, Ui.t("Unirse", "Join"), true);
        b.setMinHeight(Ui.dp(this, 46));
        b.setMinimumHeight(Ui.dp(this, 46));
        b.setOnClickListener(v -> joinWithAddress());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(this, 110), LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = Ui.dp(this, 8);
        row.addView(b, blp);
        join.addView(row, Ui.gap(this, 6));
        join.addView(Ui.text(this,
                Ui.t("Pega una dirección IP:puerto (LAN o Tailscale) o un código de invitación y pulsa Unirse: el juego arranca conectándose.",
                        "Paste an IP:port address (LAN or Tailscale) or an invite code and press Join: the game starts connecting."),
                12, Ui.MUTED, false), Ui.gap(this, 6));
        page.addView(join, Ui.gap(this, 12));
        refreshFriendsInfo();
        return scroll;
    }

    // ------------------------------------------------------------------ Settings

    private View buildSettings() {
        ScrollView scroll = pageScroll();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 8));
        scroll.addView(page);

        page.addView(Ui.display(this, Ui.t("Ajustes", "Settings"), 30, Ui.TEXT));
        page.addView(Ui.text(this, Ui.t("Cuenta, rendimiento, pantalla, driver, mods y carpeta del juego.",
                "Account, performance, screen, driver, mods and game folder."), 13, Ui.TEXT_BODY, false), Ui.gap(this, 2));

        LinearLayout card = Ui.panel(this, 16);
        buildAccount(card);
        buildPerformance(card);
        buildDisplay(card);
        buildVulkan(card);
        buildMods(card);
        buildFolder(card);
        buildLogs(card);
        page.addView(card, Ui.gap(this, 12));
        return scroll;
    }

    private void buildAccount(LinearLayout card) {
        Ui.section(card, Ui.t("Cuenta Microsoft (obligatoria)", "Microsoft account (required)"));
        accountStatus = Ui.text(this, accountLine(), 14, Ui.TEXT, true);
        card.addView(accountStatus, Ui.gap(this, 2));
        card.addView(Ui.text(this,
                Ui.t("Para jugar hace falta una cuenta que tenga Minecraft: Java Edition. La sesión se renueva sola cuando hay internet.",
                        "Playing needs an account that owns Minecraft: Java Edition. The sign-in renews by itself while online."),
                12, Ui.MUTED, false), Ui.gap(this, 2));
        microsoft = Ui.button(this, Ui.t("Iniciar sesión con Microsoft", "Sign in with Microsoft"), false);
        microsoft.setOnClickListener(this);
        card.addView(microsoft, Ui.gap(this, 8));
        int p = Ui.dp(this, 10);
        codeBox = new LinearLayout(this);
        codeBox.setOrientation(LinearLayout.VERTICAL);
        codeBox.setPadding(p, p, p, p);
        codeBox.setBackground(Ui.rounded(this, 0x1A4ADE80, 0x334ADE80, 14));
        codeBox.setVisibility(View.GONE);
        codeHint = Ui.text(this, "", 12, Ui.TEXT_BODY, false);
        codeBox.addView(codeHint);
        code = Ui.text(this, "", 26, Ui.TEXT, true);
        code.setGravity(Gravity.CENTER);
        code.setTypeface(Ui.mono(this));
        code.setLetterSpacing(0.12f);
        code.setTextIsSelectable(true);
        codeBox.addView(code, Ui.gap(this, 4));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        copy = Ui.button(this, Ui.t("Copiar código", "Copy code"), false);
        copy.setOnClickListener(this);
        browser = Ui.button(this, Ui.t("Abrir navegador", "Open browser"), true);
        browser.setOnClickListener(this);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, -2, 1f);
        half2.leftMargin = Ui.dp(this, 8);
        row.addView(browser, half2);
        codeBox.addView(row, Ui.gap(this, 8));
        card.addView(codeBox, Ui.gap(this, 8));
        signOut = Ui.button(this, Ui.t("Cerrar sesión", "Sign out"), false);
        signOut.setOnClickListener(this);
        card.addView(signOut, Ui.gap(this, 8));
    }

    private void buildPerformance(LinearLayout card) {
        Ui.section(card, Ui.t("Rendimiento", "Performance"));
        perfInfo = Ui.text(this, "", 12, Ui.TEXT_BODY, false);
        card.addView(perfInfo, Ui.gap(this, 2));
        card.addView(Ui.text(this,
                Ui.t("Low-end y Balanced limitan distancia, resolución y FPS, apagan efectos pesados y cuidan CPU, RAM y calor (para equipos de 4–8 GB como Galaxy Tab S6 Lite o Redmi Note 14). Quality deja tus ajustes del juego tal cual. Se aplica en cada inicio.",
                        "Low-end and Balanced cap render distance, resolution and FPS, turn off heavy effects and keep CPU, RAM and heat in check (for 4–8 GB devices such as Galaxy Tab S6 Lite or Redmi Note 14). Quality leaves your in-game settings alone. Applied on every start."),
                12, Ui.MUTED, false), Ui.gap(this, 4));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        perfButtons = new Button[4];
        String[] modes = {"auto", "low", "balanced", "high"};
        String[] names = {"Auto", "Low-end", "Balanced", "Quality"};
        for (int i = 0; i < 4; i++) {
            final String mode = modes[i];
            Button b = Ui.button(this, names[i], false);
            b.setTextSize(12);
            b.setMinHeight(Ui.dp(this, 40));
            b.setMinimumHeight(Ui.dp(this, 40));
            b.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
            b.setOnClickListener(v -> setPerfMode(mode));
            perfButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(this, 5);
            row.addView(b, lp);
        }
        card.addView(row, Ui.gap(this, 8));
        refreshPerfButtons();
    }

    private void buildDisplay(LinearLayout card) {
        Ui.section(card, Ui.t("Pantalla", "Screen"));
        Button cutout = Ui.button(this, cutoutLabel(), false);
        cutout.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String next = "short";
                String cur = cutoutMode();
                if (cur.equals("short")) next = "never";
                else if (cur.equals("never")) next = "always";
                try {
                    Files.write(new File(getFilesDir(), "cutout.txt").toPath(), (next + "\n").getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) {
                }
                HorizonActivity.applyCutout(ProfileActivity.this);
                ((Button) v).setText(cutoutLabel());
            }
        });
        card.addView(cutout, Ui.gap(this, 6));
        Button glow = Ui.button(this, glowLabel(), false);
        glow.setOnClickListener(v -> {
            File f = new File(getFilesDir(), "no-glow.txt");
            try {
                if (f.isFile()) f.delete();
                else write(f, "1\n".getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
            glow.setText(glowLabel());
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("Se aplica la próxima vez que inicies el juego.", "Takes effect the next time you start the game."));
        });
        card.addView(glow, Ui.gap(this, 6));
        Button bg = Ui.button(this, animBgLabel(), false);
        bg.setOnClickListener(v -> {
            boolean on = !Ui.Backdrop.animEnabled(this);
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("bg_anim", on).apply();
            Ui.Backdrop.refreshAll();
            bg.setText(animBgLabel());
        });
        card.addView(bg, Ui.gap(this, 6));
    }

    private String animBgLabel() {
        return Ui.Backdrop.animEnabled(this)
                ? Ui.t("Fondo animado (atardecer en vídeo): sí", "Fondo animado (atardecer en vídeo): sí")
                : Ui.t("Fondo animado (atardecer en vídeo): no", "Fondo animado (atardecer en vídeo): no");
    }

    private void buildVulkan(LinearLayout card) {
        Ui.section(card, Ui.t("Driver Vulkan (experimental)", "Vulkan driver (experimental)"));
        driverStatus = Ui.text(this, Turnip.status(this), 13, Ui.TEXT, false);
        card.addView(driverStatus, Ui.gap(this, 2));
        if (new File(getFilesDir(), "vulkan-driver.failed").isFile()) {
            card.addView(Ui.text(this,
                    Ui.t("El driver personalizado no arrancó la última vez, así que el juego volvió al del sistema. Prueba otro Turnip.",
                            "The custom driver did not start last time, so the game went back to the system one. Try another Turnip build."),
                    12, Ui.WARN, false), Ui.gap(this, 6));
        }
        card.addView(Ui.text(this,
                Ui.t("Un zip de Turnip (libvulkan_freedreno.so). Más rápido que el driver del sistema en algunos Snapdragon. Si el juego no arranca con él, el siguiente inicio usa el del sistema.",
                        "A Turnip zip (libvulkan_freedreno.so). Faster than the system driver on some Snapdragons. If the game fails to start with it, the next launch uses the system one."),
                12, Ui.MUTED, false), Ui.gap(this, 4));
        LinearLayout drivers = new LinearLayout(this);
        drivers.setOrientation(LinearLayout.HORIZONTAL);
        driver = Ui.button(this, Ui.t("Instalar Turnip", "Install Turnip"), false);
        driver.setOnClickListener(this);
        systemDriver = Ui.button(this, Ui.t("Sistema", "System"), false);
        systemDriver.setOnClickListener(this);
        drivers.addView(driver, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(0, -2, 1f);
        dl.leftMargin = Ui.dp(this, 8);
        drivers.addView(systemDriver, dl);
        card.addView(drivers, Ui.gap(this, 8));
        final File safeMode = new File(getFilesDir(), "safe-mode.txt");
        if (safeMode.isFile()) {
            card.addView(Ui.text(this,
                    Ui.t("Inicio seguro: Vulkan no arrancó, así que el juego corre en OpenGL ES y puede ir más lento.",
                            "Safe start: Vulkan did not start, so the game runs on OpenGL ES and can be slower."),
                    12, Ui.WARN, false), Ui.gap(this, 8));
            Button vulkan = Ui.button(this, Ui.t("Probar Vulkan otra vez", "Try Vulkan again"), false);
            vulkan.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    safeMode.delete();
                    new File(getFilesDir(), "launch.pending").delete();
                    v.setEnabled(false);
                    ((Button) v).setText(Ui.t("Reinicia el juego", "Restart the game"));
                }
            });
            card.addView(vulkan, Ui.gap(this, 8));
        }
    }

    private void buildMods(LinearLayout card) {
        Ui.section(card, Ui.t("Mods y shaders", "Mods & shaders"));
        card.addView(Ui.text(this,
                Ui.t("Un .hnmod, .hmod, .hshader o un .zip de shader/resource pack. O suéltalo en mods/, shaderpacks/ o resourcepacks/.",
                        "A .hnmod, .hmod, .hshader, or a shader / resource pack .zip. Or drop it into mods/, shaderpacks/, or resourcepacks/."),
                12, Ui.MUTED, false), Ui.gap(this, 2));
        mods = Ui.button(this, Ui.t("Instalar mod / shader", "Install mod / shader"), false);
        mods.setOnClickListener(this);
        card.addView(mods, Ui.gap(this, 8));
    }

    private void buildFolder(LinearLayout card) {
        Ui.section(card, Ui.t("Carpeta del juego", "Game folder"));
        folderStatus = Ui.text(this, folderLine(), 12, Ui.TEXT_BODY, false);
        card.addView(folderStatus, Ui.gap(this, 2));
        folder = Ui.button(this, folderButton(), false);
        folder.setOnClickListener(v -> askSharedFolder());
        card.addView(folder, Ui.gap(this, 6));
    }

    private void buildLogs(LinearLayout card) {
        Ui.section(card, "Logs");
        card.addView(Ui.text(this,
                Ui.t("Para un reporte: los logs, crash reports y el modelo del teléfono en un zip.",
                        "For a bug report: the logs, crash reports and the phone model in one zip."),
                12, Ui.MUTED, false), Ui.gap(this, 2));
        LinearLayout logRow = new LinearLayout(this);
        logRow.setOrientation(LinearLayout.HORIZONTAL);
        Button shareLogs = Ui.button(this, Ui.t("Compartir logs", "Share logs"), false);
        shareLogs.setOnClickListener(v -> {
            try {
                LogShare.share(this);
            } catch (Exception e) {
                message.setTextColor(Ui.WARN);
                message.setText(Ui.t("No se pudieron recopilar los logs: ", "Could not collect the logs: ") + e.getMessage());
            }
        });
        Button saveLogs = Ui.button(this, Ui.t("A Descargas", "To Downloads"), false);
        saveLogs.setOnClickListener(v -> {
            try {
                String where = LogShare.saveToDownloads(this);
                message.setTextColor(Ui.GREEN);
                message.setText(Ui.t("Guardado: ", "Saved: ") + where);
            } catch (Exception e) {
                message.setTextColor(Ui.WARN);
                message.setText(Ui.t("No se pudo guardar: ", "Could not save: ") + e.getMessage());
            }
        });
        logRow.addView(shareLogs, new LinearLayout.LayoutParams(0, -2, 1.2f));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(0, -2, 1f);
        logLp.leftMargin = Ui.dp(this, 8);
        logRow.addView(saveLogs, logLp);
        card.addView(logRow, Ui.gap(this, 8));
    }

    // ------------------------------------------------------------------ Beta

    private View buildBeta() {
        ScrollView scroll = pageScroll();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 8));
        scroll.addView(page);
        page.addView(Ui.display(this, "Beta", 30, Ui.TEXT));
        page.addView(Ui.text(this, Ui.t("Versión de Minecraft y soporte experimental de servidores antiguos.",
                "Minecraft version and experimental older-server support."), 13, Ui.TEXT_BODY, false), Ui.gap(this, 2));
        LinearLayout beta = Ui.panel(this, 16);
        page.addView(beta, Ui.gap(this, 12));

        Ui.section(beta, Ui.t("Versión de Minecraft", "Minecraft version"));
        beta.addView(Ui.text(this,
                Ui.t("Zarcont es Minecraft 26.4.1. Otras versiones están en camino.", "Zarcont is Minecraft 26.4.1. Other versions are in the works."),
                12, Ui.MUTED, false), Ui.gap(this, 2));
        String[] versions = {"26.4.1", "26.3", "1.21.x", "1.20.1", "1.16.5", "1.12.2", "1.7.10"};
        for (int i = 0; i < versions.length; i++) {
            boolean current = i == 0;
            Button b = Ui.button(this, current ? "> " + versions[i] + "  " + Ui.t("(seleccionada)", "(selected)") : versions[i] + "  " + Ui.t("(pronto)", "(soon)"), false);
            b.setEnabled(current);
            if (current) b.setTextColor(Ui.GREEN);
            beta.addView(b, Ui.gap(this, i == 0 ? 8 : 4));
        }

        Ui.section(beta, "ViaHorizon");
        beta.addView(Ui.text(this,
                Ui.t("Unirse a servidores de otras versiones: 1.20.2 a 26.2. La versión del servidor se detecta sola. Experimental: algunas cosas pueden no funcionar bien. Servidores anteriores a 1.20.2 (1.7–1.20.1) aún no.",
                        "Join servers of other versions: 1.20.2 to 26.2. The server's version is detected by itself. Experimental: some things may not work right. Servers older than 1.20.2 (1.7–1.20.1) aren't supported yet."),
                12, Ui.MUTED, false), Ui.gap(this, 2));
        via = Ui.button(this, viaLabel(), false);
        via.setOnClickListener(v -> {
            File f = new File(getFilesDir(), "viahorizon.txt");
            try {
                if (viaOn()) f.delete();
                else write(f, "on\n".getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
            via.setText(viaLabel());
        });
        beta.addView(via, Ui.gap(this, 6));
        return scroll;
    }

    // ------------------------------------------------------------------ helpers (performance, friends, account)

    private String readPerfMode() {
        try {
            String v = new String(Files.readAllBytes(new File(getFilesDir(), "perf-mode.txt").toPath()), StandardCharsets.UTF_8).trim().toLowerCase();
            if (v.equals("low") || v.equals("balanced") || v.equals("high")) return v;
        } catch (Exception ignored) {
        }
        return "auto";
    }

    private static long memTotalKb() {
        try {
            for (String l : Files.readAllLines(java.nio.file.Paths.get("/proc/meminfo"))) {
                if (l.startsWith("MemTotal:")) {
                    String[] p = l.substring(9).trim().split("\\s+");
                    return Long.parseLong(p[0]);
                }
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    private static String totalRamMb() {
        long kb = memTotalKb();
        return kb > 0 ? String.valueOf(kb / 1024) : "?";
    }

    private static String recommendedPerf() {
        long kb = memTotalKb();
        if (kb > 0 && kb <= 4600000) return "low";
        if (kb == 0 || kb <= 8500000) return "balanced";
        return "high";
    }

    private void setPerfMode(String mode) {
        try {
            write(new File(getFilesDir(), "perf-mode.txt"), (mode + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("No se pudo guardar el perfil de rendimiento.", "Could not save the performance profile."));
            return;
        }
        refreshPerfButtons();
        message.setTextColor(Ui.GREEN);
        message.setText(Ui.t("Perfil guardado. Se aplica la próxima vez que inicies el juego.", "Performance profile saved. Takes effect the next time you start the game."));
    }

    private void refreshPerfButtons() {
        if (perfButtons != null) {
            String cur = readPerfMode();
            String[] modes = {"auto", "low", "balanced", "high"};
            String[] names = {"Auto", "Low-end", "Balanced", "Quality"};
            for (int i = 0; i < perfButtons.length; i++) {
                boolean on = modes[i].equals(cur);
                perfButtons[i].setText(names[i]);
                perfButtons[i].setTextColor(on ? Ui.TEXT : Ui.TEXT_BODY);
                perfButtons[i].setTypeface(on ? Ui.semi(this) : Ui.medium(this));
                perfButtons[i].setBackground(Ui.ripple(on ? Ui.rounded(this, 0x336B4BFF, 0x996B4BFF, 14) : Ui.rounded(this, 0x1AFFFFFF, Ui.STROKE, 14), 14, this));
            }
            if (perfInfo != null) {
                String rec = recommendedPerf();
                String recName = rec.equals("low") ? "Low-end" : rec.equals("high") ? "Quality" : "Balanced";
                perfInfo.setText("Device: " + totalRamMb() + " MB RAM, " + Runtime.getRuntime().availableProcessors()
                        + " cores. Recommended: " + recName + ". Current: " + cur + ".");
            }
        }
        refreshHomeChips();
    }

    private static String localAddresses() {
        List<String> lan = new ArrayList<>();
        List<String> vpn = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    byte[] b = a.getAddress();
                    int o0 = b[0] & 0xff, o1 = b[1] & 0xff;
                    String s = a.getHostAddress();
                    if (o0 == 100 && o1 >= 64 && o1 <= 127) {
                        if (!vpn.contains(s)) vpn.add(s);
                    } else if (a.isSiteLocalAddress()) {
                        if (!lan.contains(s)) lan.add(s);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "Wi-Fi/LAN: " + (lan.isEmpty() ? "-" : String.join(", ", lan))
                + "  |  Tailscale/VPN: " + (vpn.isEmpty() ? "-" : String.join(", ", vpn));
    }

    private void refreshFriendsInfo() {
        if (friendsInfo != null) friendsInfo.setText(localAddresses());
        refreshHomeChips();
    }

    private void joinWithAddress() {
        String raw = joinField == null ? "" : joinField.getText().toString().trim();
        if (raw.isEmpty()) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("Escribe una dirección (IP:puerto) o un código de invitación.", "Type an address (IP:port) or an invite code first."));
            return;
        }
        if (raw.length() > 250 || raw.indexOf('\n') >= 0 || raw.indexOf('\r') >= 0) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("Esa dirección no es válida.", "That address is not valid."));
            return;
        }
        String target = (raw.indexOf(':') >= 0 || raw.indexOf('.') >= 0) ? raw : "friend:" + raw;
        try {
            write(new File(getFilesDir(), "auto-join.txt"), (target + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("No se pudo guardar la dirección.", "Could not save the address."));
            return;
        }
        startGame();
    }

    /** The only way from the launcher into the game: with a checked account that owns Minecraft. */
    private void startGame() {
        if (startingGame || !saveProfile()) return;
        if (Msa.ready(this)) {
            openGame();
            return;
        }
        if (Msa.signedIn(this).isEmpty()) {
            refuseStart(Ui.t("Inicia sesión con una cuenta que tenga Minecraft: Java Edition para jugar.",
                    "Sign in with an account that owns Minecraft: Java Edition to play."));
            return;
        }
        // The token ran out: renewing it also asks Mojang again whether the account owns the game.
        startingGame = true;
        play.setEnabled(false);
        message.setTextColor(Ui.WARN);
        message.setText(Ui.t("Comprobando tu cuenta de Minecraft…", "Checking your Minecraft account…"));
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            final String error = Msa.refresh(app);
            runOnUiThread(() -> {
                startingGame = false;
                if (isFinishing() || isDestroyed()) return;
                play.setEnabled(true);
                refreshAccount();
                if (Msa.ready(this)) {
                    openGame();
                } else {
                    refuseStart(error != null ? error
                            : Ui.t("No se pudo comprobar la cuenta. Inicia sesión otra vez.", "The account could not be checked. Sign in again."));
                }
            });
        }, "horizon-account-check").start();
    }

    private void refuseStart(String why) {
        new File(getFilesDir(), "auto-join.txt").delete();
        showPage(SETTINGS_PAGE);
        message.setTextColor(Ui.WARN);
        message.setText(why);
    }

    private void openGame() {
        Intent i = new Intent(this, HorizonActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
        finish();
    }

    void applySkinFromContent(boolean slimModel) {
        slim = slimModel;
        updateModel();
        showPreview();
        message.setTextColor(Ui.GREEN);
        message.setText(Ui.t("Skin aplicado ✓", "Skin aplicado ✓"));
    }

    void noticeFromContent(String text, int color) {
        message.setTextColor(color);
        message.setText(text);
    }

    /** Background check of installed content at launcher start (auto-update on, at most every 6 h). */
    private void maybeAutoUpdate() {
        final android.content.SharedPreferences p = getSharedPreferences("content", MODE_PRIVATE);
        if (!p.getBoolean("auto_update", true)) return;
        long now = System.currentTimeMillis();
        if (now - p.getLong("last_auto_check", 0L) < 6L * 3600 * 1000) return;
        final android.content.Context app = getApplicationContext();
        final File homeDir = dir;
        new Thread(() -> {
            ContentOps.Summary s = ContentOps.autoUpdate(app.getCacheDir(), homeDir, app.getFilesDir(), null);
            p.edit().putLong("last_auto_check", System.currentTimeMillis()).apply();
            if (s.updated > 0 || s.revoked > 0) {
                runOnUiThread(() -> {
                    message.setTextColor(s.updated > 0 ? Ui.GREEN : Ui.WARN);
                    message.setText(s.updated > 0
                            ? Ui.t("Contenido actualizado automáticamente: ", "Contenido actualizado automáticamente: ") + s.updated
                            : Ui.t("Un complemento fue retirado del registro y desactivado.", "Un complemento fue retirado del registro y desactivado."));
                    if (contentPage != null) contentPage.onExternalUpdate();
                });
            }
        }, "horizon-content-auto").start();
    }

    private String glowLabel() {
        return new File(getFilesDir(), "no-glow.txt").isFile()
                ? Ui.t("Contorno «Glow»: off (más rápido)", "Glowing outline: off (faster)")
                : Ui.t("Contorno «Glow»: on", "Glowing outline: on");
    }

    private boolean viaOn() {
        return new File(getFilesDir(), "viahorizon.txt").isFile();
    }

    private String viaLabel() {
        return viaOn() ? Ui.t("ViaHorizon: activado", "ViaHorizon: on") : Ui.t("ViaHorizon: desactivado", "ViaHorizon: off");
    }

    private String folderLine() {
        return Ui.t("Ahora: ", "Now: ") + Storage.home(this).getAbsolutePath();
    }

    private String folderButton() {
        return Storage.inShared(this)
                ? Ui.t("Volver a la carpeta de la app", "Move back to the app folder")
                : Ui.t("Mover a la carpeta Horizon", "Move to the Horizon folder");
    }

    private void askSharedFolder() {
        Storage.markAsked(this);
        if (Storage.inShared(this)) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(Ui.t("Carpeta de la app", "App folder"))
                    .setMessage(Ui.t(
                            "¿Mover los mundos, mods, logs y archivos del juego de vuelta a Android/data? La carpeta Horizon quedará vacía.",
                            "Move the worlds, mods, logs and game files back to Android/data? The Horizon folder will be empty."))
                    .setPositiveButton(Ui.t("Mover", "Move"), (d, w) -> migrate(Storage.home(this), Storage.appDir(this), null))
                    .setNegativeButton(Ui.t("Cancelar", "Cancel"), null)
                    .show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(Ui.t("La carpeta Horizon", "The Horizon folder"))
                .setMessage(Ui.t(
                        "El juego puede guardar sus archivos (saves, mods, resourcepacks, logs…) en una carpeta Horizon en la raíz del almacenamiento, junto a Download y Android. Cualquier gestor de archivos la ve y se conserva al desinstalar la app.\n\nAndroid pedirá «Acceso a todos los archivos». Sin eso, todo queda en Android/data/dev.horizonlab.horizon/files. Lo ya descargado se mueve; no se pierde nada.",
                        "The game can keep its files (saves, mods, resourcepacks, logs…) in a Horizon folder in the root of the storage, next to Download and Android. Any file manager sees it, and it stays when the app is uninstalled.\n\nAndroid will ask for \"All files access\" for that. Without it everything stays in Android/data/dev.horizonlab.horizon/files, as before. What's already downloaded moves over, nothing is lost."))
                .setPositiveButton(Ui.t("Dar acceso", "Grant access"), (d, w) -> {
                    if (Storage.granted(this)) {
                        moveToShared();
                        return;
                    }
                    waitingAccess = true;
                    Intent i = Storage.permissionIntent(this);
                    try {
                        if (i != null) startActivity(i);
                        else requestPermissions(new String[] {android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
                    } catch (Exception e) {
                        waitingAccess = false;
                    }
                })
                .setNegativeButton(Ui.t("Dejarlo así", "Keep it as is"), null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingAccess) {
            waitingAccess = false;
            if (Storage.granted(this)) moveToShared();
            else {
                message.setTextColor(Ui.WARN);
                message.setText(Ui.t("Sin acceso: los archivos se quedan en Android/data.", "No access: the files stay in Android/data."));
            }
        }
        slim = readModel();
        updateModel();
        showPreview();
        if (contentPage != null) contentPage.onHostResume();
        refreshHomeChips();
        refreshFriendsInfo();
    }

    /** Lets the skin hub import a cape PNG from the device (Contenido > Skins > Capes > Importar PNG). */
    void pickCapePng() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, PICK_CAPE);
        } catch (Exception e) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("No hay selector de archivos.", "No file picker found."));
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != 2) return;
        waitingAccess = false;
        if (Storage.granted(this)) moveToShared();
    }

    private void moveToShared() {
        File to = Storage.sharedDir();
        if (!Storage.usable(to)) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("No se pudo crear ", "Could not create ") + to);
            return;
        }
        migrate(Storage.appDir(this), to, to);
    }

    private void migrate(File from, File to, File chosen) {
        android.app.ProgressDialog wait = new android.app.ProgressDialog(this);
        wait.setCancelable(false);
        wait.setMessage(Ui.t("Moviendo los archivos…", "Moving the files…"));
        wait.show();
        new Thread(() -> {
            String error = null;
            try {
                Storage.choose(this, chosen);
                Storage.move(from, to, (n, name) -> runOnUiThread(() ->
                        wait.setMessage(Ui.t("Moviendo los archivos… ", "Moving the files… ") + n + "\n" + name)));
            } catch (Exception e) {
                error = e.getMessage();
            }
            String err = error;
            runOnUiThread(() -> {
                wait.dismiss();
                dir = Storage.home(this);
                if (folderStatus != null) folderStatus.setText(folderLine());
                if (folder != null) folder.setText(folderButton());
                message.setTextColor(err == null ? Ui.GREEN : Ui.WARN);
                message.setText(err == null
                        ? Ui.t("Listo. La carpeta del juego: ", "Done. The game folder: ") + Storage.home(this)
                        : Ui.t("La mudanza se detuvo (", "The move stopped (") + err
                                + Ui.t("). Pulsa otra vez; lo movido ya está a salvo.", "). Press it again; what moved already is safe."));
            });
        }, "horizon-move").start();
    }

    private String cutoutMode() {
        try {
            return new String(Files.readAllBytes(new File(getFilesDir(), "cutout.txt").toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "short";
        }
    }

    private String cutoutLabel() {
        String m = cutoutMode();
        if (m.equals("never")) return Ui.t("Cutout: evitar la cámara", "Cutout: stay clear of the camera");
        if (m.equals("always")) return Ui.t("Cutout: dibujar bajo la cámara", "Cutout: draw under the camera");
        return Ui.t("Cutout: bordes cortos", "Cutout: short edges");
    }

    private String accountLine() {
        String n = Msa.signedIn(this);
        if (n.isEmpty()) return Ui.t("No conectado", "Not connected");
        return Ui.t("Cuenta: ", "Account: ") + n;
    }

    // ------------------------------------------------------------------ original logic

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideBars();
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

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private String readName() {
        try {
            for (String l : new String(Files.readAllBytes(new File(dir, "horizon-player.txt").toPath()), StandardCharsets.UTF_8).split("\n")) {
                if (l.startsWith("name:")) return l.substring(5).trim();
            }
        } catch (Exception e) {
            // No name yet: the game makes one.
        }
        return "";
    }

    private boolean readModel() {
        try {
            return new String(Files.readAllBytes(new File(dir, "horizon-skin.txt").toPath()), StandardCharsets.UTF_8).contains("model:slim");
        } catch (Exception e) {
            return false;
        }
    }

    private void updateModel() {
        model.setText(slim ? Ui.t("Delgados", "Slim") : Ui.t("Clásicos", "Classic"));
    }

    static boolean validName(String n) {
        return n.matches("[A-Za-z0-9_]{3,16}");
    }

    private void refreshAccount() {
        String n = Msa.signedIn(this);
        if (accountStatus != null) accountStatus.setText(accountLine());
        if (signOut != null) signOut.setVisibility(n.isEmpty() ? View.GONE : View.VISIBLE);
        if (microsoft != null) microsoft.setVisibility(n.isEmpty() ? View.VISIBLE : View.GONE);
        if (accountChip != null) {
            accountChip.setText(n.isEmpty() ? Ui.t("● Inicia sesión para jugar", "● Sign in to play") : Ui.t("● Con licencia: ", "● Licensed: ") + n);
            accountChip.setTextColor(n.isEmpty() ? Ui.MUTED : Ui.GREEN);
        }
        // The game takes the name from the account.
        name.setEnabled(false);
        if (!n.isEmpty()) name.setText(n);
        refreshHomeChips();
    }

    private boolean saveProfile() {
        String n = name.getText().toString().trim();
        if (!n.isEmpty() && !validName(n)) {
            message.setTextColor(Ui.WARN);
            message.setText(Ui.t("Nombre: 3–16 caracteres, letras, números y _ solamente.", "Name: 3–16 characters, letters, digits and _ only."));
            return false;
        }
        try {
            if (!n.isEmpty() && !n.equals(readName())) {
                write(new File(dir, "horizon-player.txt"), ("name:" + n + "\n").getBytes(StandardCharsets.UTF_8));
            }
            saveModel();
            return true;
        } catch (Exception e) {
            message.setText(Ui.t("No se pudo guardar.", "Could not save."));
            return false;
        }
    }

    private void saveModel() throws Exception {
        if (readModel() == slim && new File(dir, "horizon-skin.txt").isFile()) return;
        write(new File(dir, "horizon-skin.txt"), ("model:" + (slim ? "slim" : "classic") + "\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    protected void onPause() {
        super.onPause();
        String n = name.getText().toString().trim();
        if (n.isEmpty() || validName(n)) saveProfile();
    }

    public void onClick(View v) {
        if (v == pick) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, PICK);
        } else if (v == model) {
            slim = !slim;
            updateModel();
            showPreview();
            try {
                saveModel();
            } catch (Exception ignored) {
            }
        } else if (v == play) {
            startGame();
        } else if (v == driver) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, PICK_DRIVER);
        } else if (v == systemDriver) {
            Turnip.useSystem(this);
            driverStatus.setText(Turnip.status(this));
            message.setTextColor(Ui.GREEN);
            message.setText(Ui.t("Driver del sistema. Reinicia el juego.", "System driver. Restart the game."));
        } else if (v == copy) {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("code", code.getText()));
            copy.setText(Ui.t("Copiado ✓", "Copied ✓"));
        } else if (v == browser) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(verifyUri)));
            } catch (Exception e) {
                message.setText(Ui.t("Sin navegador. Abre ", "No browser. Open ") + verifyUri);
            }
        } else if (v == microsoft) {
            startSignIn();
        } else if (v == signOut) {
            Msa.cancel();
            Msa.signOut(this);
            codeBox.setVisibility(View.GONE);
            resetButtons();
            refreshAccount();
            message.setTextColor(Ui.GREEN);
            message.setText(Ui.t("Sesión cerrada.", "Signed out."));
        } else if (v == mods) {
            startActivity(new Intent(this, ModImportActivity.class));
        }
    }

    private final Msa.Listener listener = new Msa.Listener() {
        public void onCode(String userCode, String uri) {
            verifyUri = uri;
            code.setText(userCode);
            codeHint.setText(Ui.t("Abre ", "Open ") + uri.replace("https://", "")
                    + Ui.t(", introduce el código e inicia sesión. Esta pantalla avisa sola.", ", enter the code and sign in. This screen notices by itself."));
            copy.setText(Ui.t("Copiar código", "Copy code"));
            codeBox.setVisibility(View.VISIBLE);
            microsoft.setText(Ui.t("Pedir otro código", "Get another code"));
            microsoft.setEnabled(true);
            message.setText("");
        }

        public void onDone(String n) {
            codeBox.setVisibility(View.GONE);
            resetButtons();
            refreshAccount();
            message.setTextColor(Ui.GREEN);
            message.setText(Ui.t("Sesión iniciada: ", "Signed in: ") + n);
        }

        public void onError(String error) {
            codeBox.setVisibility(View.GONE);
            resetButtons();
            message.setTextColor(Ui.WARN);
            message.setText(error);
        }
    };

    private void resetButtons() {
        if (microsoft != null) {
            microsoft.setText(Ui.t("Iniciar sesión con Microsoft", "Sign in with Microsoft"));
            microsoft.setEnabled(true);
        }
    }

    private void startSignIn() {
        codeBox.setVisibility(View.GONE);
        message.setTextColor(Ui.WARN);
        message.setText(Ui.t("Solicitando código…", "Requesting a code…"));
        microsoft.setEnabled(false);
        Msa.start(this, Msa.CLIENT_ID, listener);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == PICK_CAPE) {
            message.setTextColor(Ui.WARN);
            try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 4 << 20) throw new Exception("too big");
                }
                byte[] cape = SkinStore.normalizeCape(out.toByteArray());
                if (cape == null) {
                    message.setText(Ui.t("No se pudo leer la imagen de la capa.", "Could not read the cape image."));
                    return;
                }
                SkinStore.setCape(dir, cape, "Personalizada");
                message.setTextColor(Ui.GREEN);
                message.setText(Ui.t("Capa personalizada activada ✓", "Capa personalizada activada ✓"));
                if (contentPage != null) contentPage.onCapeChanged();
            } catch (Exception e) {
                message.setText(Ui.t("No se pudo leer el archivo.", "Could not read the file."));
            }
            return;
        }
        if (request == PICK_DRIVER) {
            message.setTextColor(Ui.WARN);
            try {
                String n = Turnip.install(this, data.getData());
                driverStatus.setText(Turnip.status(this));
                message.setTextColor(Ui.GREEN);
                message.setText(Ui.t("Driver instalado: ", "Driver installed: ") + n
                        + Ui.t(". Cierra el juego del todo y ábrelo otra vez.", ". Fully close the game and open it again."));
            } catch (Exception e) {
                message.setText(Ui.t("El archivo no tiene un .so de driver (hace falta un zip con libvulkan_freedreno.so).",
                        "The archive has no driver .so (a zip with libvulkan_freedreno.so is needed)."));
            }
            return;
        }
        if (request != PICK) return;
        message.setTextColor(Ui.WARN);
        try (InputStream in = getContentResolver().openInputStream(data.getData())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 4 << 20) throw new Exception("too big");
            }
            byte[] png = normalizeSkin(out.toByteArray());
            if (png == null) {
                message.setText(Ui.t("Hace falta un skin: PNG 64×64 o 64×32 (HD 128/256… también vale).",
                        "A skin is needed: a 64×64 or 64×32 PNG (HD 128/256… works too)."));
                return;
            }
            write(new File(dir, "horizon-skin.png"), png);
            saveModel();
            message.setTextColor(Ui.GREEN);
            message.setText(Ui.t("Skin aplicado.", "Skin applied."));
            showPreview();
        } catch (Exception e) {
            message.setText(Ui.t("No se pudo leer el archivo.", "Could not read the file."));
        }
    }

    static byte[] normalizeSkin(byte[] bytes) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        o.inPremultiplied = false;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        if (w < 64 || w > 1024 || w % 64 != 0 || (h != w && h * 2 != w)) return null;
        if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, true);
        if (w != 64) b = Bitmap.createScaledBitmap(b, 64, h * 64 / w, false);
        int[] px = new int[64 * b.getHeight()];
        b.getPixels(px, 0, 64, 0, 0, 64, b.getHeight());
        if (b.getHeight() == 32) {
            boolean opaque = true;
            for (int y = 0; y < 16 && opaque; y++) {
                for (int x = 32; x < 64; x++) {
                    if ((px[y * 64 + x] >>> 24) < 128) {
                        opaque = false;
                        break;
                    }
                }
            }
            if (opaque) for (int y = 0; y < 16; y++) for (int x = 32; x < 64; x++) px[y * 64 + x] = 0;
        }
        Bitmap clean = Bitmap.createBitmap(64, b.getHeight(), Bitmap.Config.ARGB_8888);
        clean.setPremultiplied(false);
        clean.setPixels(px, 0, 64, 0, 0, 64, b.getHeight());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!clean.compress(Bitmap.CompressFormat.PNG, 100, out)) return null;
        return out.toByteArray();
    }

    private static void write(File f, byte[] bytes) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new Exception("rename");
        }
    }

    private void showPreview() {
        File f = new File(dir, "horizon-skin.png");
        Bitmap skin = null;
        if (f.isFile()) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            skin = BitmapFactory.decodeFile(f.getPath(), o);
            if (skin != null && (skin.getWidth() != 64 || (skin.getHeight() != 64 && skin.getHeight() != 32))) {
                try {
                    byte[] png = normalizeSkin(Files.readAllBytes(f.toPath()));
                    if (png != null) {
                        write(f, png);
                        skin = BitmapFactory.decodeByteArray(png, 0, png.length, o);
                    } else {
                        skin = null;
                    }
                } catch (Exception e) {
                    skin = null;
                }
            }
        }
        preview.set(skin, slim);
    }
}