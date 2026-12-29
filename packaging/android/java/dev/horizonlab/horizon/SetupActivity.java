package dev.horizonlab.horizon;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.StatFs;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * The launcher activity. Starts the game when the resources are ready; otherwise shows the
 * first-run screen that downloads and prepares the game files on the phone (android_setup.rs).
 * The Horizon data pack (horizon-derived.zip) ships in the APK's assets and is copied to the game
 * folder here; a build's HORIZON_DERIVED_URL or a zip the player picks still work instead.
 */
public class SetupActivity extends Activity
        implements View.OnClickListener, DialogInterface.OnClickListener, Runnable {
    static {
        // Rust threads (the game's main loop included) take their stack size from
        // RUST_MIN_STACK, read once before the first thread starts. The default 2 MiB
        // is too small for starting the game (desktops give the main thread 8 MiB).
        try {
            android.system.Os.setenv("RUST_MIN_STACK",
                    android.os.Process.is64Bit() ? "33554432" : "8388608", false);
        } catch (Exception e) {
            // keep the default
        }
        System.loadLibrary("horizon");
    }

    static native int nativeReady(String home);
    static native String nativeDefaultUrl();
    static native String nativeGameVersion();
    static native void nativeStart(String home, String derivedUrl);
    static native String nativeStatus();

    private static final long NEED_BYTES = 1500L * 1024 * 1024;
    private static final String PACK = "horizon-derived.zip";

    private String home;
    private TextView stage, detail, note;
    private Ui.Bar bar;
    private Button button, profile;
    private final Handler handler = new Handler();
    private long lastBytes = -1, lastTime;
    private double speed;
    private int failures;
    private String lastError = "";
    private Button copyError;
    private Boolean assetPack;

    static String home(Context c) {
        return Storage.home(c).getAbsolutePath();
    }

    /** Whether the APK carries the Horizon data pack in its assets. */
    private boolean hasDerivedAsset() {
        if (assetPack == null) {
            try (InputStream in = getAssets().open(PACK)) {
                assetPack = in.read() >= 0;
            } catch (Throwable e) {
                assetPack = false;
            }
        }
        return assetPack;
    }

    /** Copies the bundled data pack to the game folder when it isn't there yet. */
    private boolean installDerivedAsset() {
        if (!hasDerivedAsset()) return false;
        File dst = new File(home, PACK);
        if (dst.isFile() && dst.length() > 1024) return true;
        File tmp = new File(home, PACK + ".part");
        try (InputStream in = getAssets().open(PACK); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst)) throw new java.io.IOException("rename failed");
            return true;
        } catch (Throwable e) {
            tmp.delete();
            return false;
        }
    }

    /** Whether the derived pack can be found (bundled in the APK, a build URL, or the local zip). */
    private boolean haveDerived() {
        return new File(home, PACK).isFile() || !nativeDefaultUrl().isEmpty();
    }

    private String gameVersion() {
        try {
            String v = nativeGameVersion();
            if (v != null && !v.isEmpty()) return v;
        } catch (Throwable ignored) {
        }
        return "26.4.1";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        File chosen = Storage.chosen(this);
        if (chosen != null && !Storage.granted(this)) {
            Ui.card(this);
            new AlertDialog.Builder(this)
                    .setTitle(Ui.t("Sin acceso a la carpeta Horizon", "No access to the Horizon folder"))
                    .setMessage(Ui.t(
                            "Los archivos del juego están en " + chosen + ", pero la app ya no tiene acceso a todos los archivos. Vuelve a darlo o juega desde la carpeta de la app (los mundos en Horizon/ no estarán ahí).",
                            "The game files are in " + chosen + ", but the app no longer has all-files access. Grant it again, or play from the app folder (the worlds in Horizon/ won't be there)."))
                    .setCancelable(false)
                    .setPositiveButton(Ui.t("Dar acceso", "Grant access"), (d, w) -> {
                        waitingAccess = true;
                        Intent i = Storage.permissionIntent(this);
                        if (i != null) {
                            try {
                                startActivity(i);
                                return;
                            } catch (Exception ignored) {
                            }
                        }
                        requestPermissions(new String[] {android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
                    })
                    .setNegativeButton(Ui.t("Carpeta de la app", "App folder"), (d, w) -> {
                        try {
                            Storage.choose(this, null);
                        } catch (Exception ignored) {
                        }
                        recreate();
                    })
                    .show();
            return;
        }
        home = home(this);
        if (nativeReady(home) == 1) {
            launch();
            return;
        }
        if (hasDerivedAsset()) installDerivedAsset();

        LinearLayout card = Ui.card(this);
        card.addView(Ui.wordmark(this, 30));
        card.addView(Ui.display(this, Ui.t("Primer inicio", "First launch"), 32, Ui.TEXT), Ui.gap(this, 14));
        card.addView(Ui.text(this,
                Ui.t("Zarcont descarga Minecraft " + gameVersion() + " desde Mojang (unos 700 MB) y lo prepara en el teléfono. Requiere iniciar sesión con una cuenta que tenga Minecraft: Java Edition. Mejor con Wi-Fi.",
                        "Zarcont downloads Minecraft " + gameVersion() + " from Mojang (about 700 MB) and prepares it on the phone. Needs a sign-in with an account that owns Minecraft: Java Edition. Wi-Fi is best."),
                15, Ui.TEXT_BODY, false), Ui.gap(this, 8));

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(Ui.chip(this, "Minecraft " + gameVersion(), Ui.TEXT_STRONG));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(this, 6);
        TextView packChip = Ui.chip(this, haveDerived() ? Ui.t("● Paquete incluido", "● Data pack included") : Ui.t("● Falta paquete", "● Pack missing"),
                haveDerived() ? Ui.GREEN : Ui.WARN);
        chips.addView(packChip, clp);
        card.addView(chips, Ui.gap(this, 12));

        note = Ui.text(this, "", 14, Ui.WARN, false);
        note.setVisibility(View.GONE);
        card.addView(note, Ui.gap(this, 8));
        button = Ui.button(this, Ui.t("Descargar archivos del juego", "Download game files"), true);
        button.setOnClickListener(this);
        card.addView(button, Ui.gap(this, 16));
        Button pick = Ui.button(this, Ui.t("Elegir horizon-derived.zip", "Pick horizon-derived.zip"), false);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"});
                try {
                    startActivityForResult(i, PICK_ZIP);
                } catch (android.content.ActivityNotFoundException e) {
                    showNote(Ui.t("No hay app de archivos.", "No file picker app found."));
                }
            }
        });
        card.addView(pick, Ui.gap(this, 8));
        bar = new Ui.Bar(this);
        bar.setVisibility(View.GONE);
        card.addView(bar, Ui.gap(this, 18));
        copyError = Ui.button(this, Ui.t("Copiar el texto del error", "Copy the error text"), false);
        copyError.setVisibility(View.GONE);
        copyError.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("error",
                        "Zarcont " + version() + " setup: " + lastError));
                copyError.setText(Ui.t("Copiado ✓", "Copied ✓"));
            }
        });
        card.addView(copyError, Ui.gap(this, 8));
        stage = Ui.text(this, "", 15, Ui.TEXT, true);
        card.addView(stage, Ui.gap(this, 6));
        detail = Ui.text(this, "", 13, Ui.MUTED, false);
        card.addView(detail);
        Ui.section(card, "");
        LinearLayout links = new LinearLayout(this);
        links.setOrientation(LinearLayout.HORIZONTAL);
        Button turnip = Ui.button(this, Ui.t("Driver Vulkan (experimental)", "Vulkan driver (experimental)"), false);
        turnip.setOnClickListener(v -> startActivity(new Intent(SetupActivity.this, ProfileActivity.class)));
        links.addView(turnip, new LinearLayout.LayoutParams(0, -2, 1.15f));
        profile = Ui.button(this, Ui.t("Perfil: nombre y skin", "Profile: name and skin"), false);
        profile.setOnClickListener(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1f);
        plp.leftMargin = Ui.dp(this, 8);
        links.addView(profile, plp);
        card.addView(links, Ui.gap(this, 4));
        TextView ver = Ui.text(this, "Zarcont " + version() + " · Android", 11, Ui.FAINT, false);
        ver.setGravity(Gravity.CENTER_HORIZONTAL);
        card.addView(ver, Ui.gap(this, 12));

        if (!haveDerived()) {
            showNote(Ui.t(
                    "Esta compilación no trae paquete de datos de Zarcont. Pon horizon-derived.zip en la carpeta del juego o instala una compilación que lo incluya.",
                    "This build has no Zarcont data pack. Put horizon-derived.zip in the game folder or install a build that includes it."));
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && state == null
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED
                && !getSharedPreferences("setup", MODE_PRIVATE).getBoolean("notif-asked", false)) {
            getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("notif-asked", true).apply();
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, REQUEST_NOTIFICATIONS);
        }
        if (nativeStatus().contains("\trun\t")) {
            running();
        }
    }

    private static final int PICK_ZIP = 7;

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_ZIP || result != RESULT_OK || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        showNote(Ui.t("Copiando el archivo…", "Copying the archive…"));
        button.setEnabled(false);
        new Thread(new Runnable() {
            public void run() {
                File tmp = new File(home, PACK + ".part");
                String msg;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new java.io.IOException(Ui.t("el archivo no se abrió", "the file did not open"));
                    byte[] buf = new byte[1 << 16];
                    int n = in.read(buf, 0, 4);
                    if (n < 4 || buf[0] != 'P' || buf[1] != 'K' || buf[2] != 3 || buf[3] != 4)
                        throw new java.io.IOException(Ui.t("esto no es un zip", "this is not a zip archive"));
                    out.write(buf, 0, n);
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    out.flush();
                    File dst = new File(home, PACK);
                    if (dst.exists() && !dst.delete()) throw new java.io.IOException("delete failed");
                    if (!tmp.renameTo(dst)) throw new java.io.IOException("rename failed");
                    msg = Ui.t("Archivo listo. Pulsa Descargar archivos del juego.", "The archive is in place. Tap Download game files.");
                } catch (Exception e) {
                    tmp.delete();
                    msg = Ui.t("No se pudo copiar el archivo: ", "Could not copy the archive: ") + String.valueOf(e.getMessage() != null ? e.getMessage() : e);
                }
                final String m = msg;
                handler.post(new Runnable() {
                    public void run() {
                        showNote(m);
                        button.setEnabled(true);
                    }
                });
            }
        }).start();
    }

    private void showNote(String s) {
        note.setText(s);
        note.setVisibility(View.VISIBLE);
    }

    public void onClick(View v) {
        if (v == profile) {
            startActivity(new Intent(this, ProfileActivity.class));
        } else if (Msa.signedIn(this).isEmpty()) {
            // Nothing of the game is downloaded before an account that owns it has signed in.
            showNote(Ui.t("Inicia sesión con una cuenta que tenga Minecraft: Java Edition y vuelve aquí para descargar.",
                    "Sign in with an account that owns Minecraft: Java Edition, then come back here to download."));
            startActivity(new Intent(this, ProfileActivity.class).putExtra(ProfileActivity.EXTRA_ACCOUNT, true));
        } else {
            confirm();
        }
    }

    public void onClick(DialogInterface d, int w) {
        begin();
    }

    private void confirm() {
        StatFs fs = new StatFs(home);
        if (fs.getAvailableBytes() < NEED_BYTES) {
            showNote(Ui.t("No hay espacio. Hacen falta unos 1,5 GB, libres: ", "Not enough space. About 1.5 GB is needed, free: ")
                    + (fs.getAvailableBytes() >> 20) + Ui.t(" MB.", " MB."));
            return;
        }
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null && cm.isActiveNetworkMetered()) {
            new AlertDialog.Builder(this)
                    .setTitle(Ui.t("Datos móviles", "Mobile data"))
                    .setMessage(Ui.t("No estás en Wi-Fi. ¿Descargar unos 700 MB con datos móviles?",
                            "You are not on Wi-Fi. Download about 700 MB over mobile data?"))
                    .setPositiveButton(Ui.t("Descargar", "Download"), this)
                    .setNegativeButton(Ui.t("Cancelar", "Cancel"), null)
                    .show();
        } else {
            begin();
        }
    }

    private void begin() {
        // The bundled data pack goes to the game folder first; the native setup unpacks it.
        installDerivedAsset();
        Intent service = new Intent(this, SetupService.class);
        service.putExtra("home", home);
        service.putExtra("url", nativeDefaultUrl());
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            startForegroundService(service);
        } else {
            startService(service);
        }
        running();
    }

    private void running() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        button.setEnabled(false);
        button.setAlpha(0.5f);
        bar.setVisibility(View.VISIBLE);
        if (haveDerived()) note.setVisibility(View.GONE);
        lastBytes = -1;
        handler.removeCallbacks(this);
        handler.post(this);
    }

    static String stageName(String s) {
        if (s.equals("version") || s.equals("index")) return Ui.t("Preparando", "Preparing");
        if (s.equals("client")) return Ui.t("Descargando el juego", "Downloading the game");
        if (s.equals("extract")) return Ui.t("Desempaquetando", "Unpacking");
        if (s.equals("assets")) return Ui.t("Sonidos, fuentes e idiomas", "Sounds, fonts and languages");
        if (s.equals("derived")) return Ui.t("Datos de Zarcont", "Zarcont data");
        if (s.equals("done")) return Ui.t("Listo", "Ready");
        return Ui.t("Preparando", "Preparing");
    }

    /** A message a player can act on, from the native error text. */
    static String friendlyError(String raw) {
        String e = raw.replaceAll("https?://\\S+", "");
        if (e.contains("No space") || e.contains("ENOSPC")) {
            return Ui.t("El teléfono se quedó sin espacio.", "The phone ran out of space.");
        }
        if (e.startsWith("No derived pack")) {
            return Ui.t("No se encontró el paquete de datos de Zarcont. Pulsa Reintentar.",
                    "The Zarcont data pack was not found. Tap Retry.");
        }
        if (e.contains("status code 404") || e.contains("status code 410")) {
            return Ui.t("Falta un archivo en el servidor (404). El enlace de esta compilación está desactualizado: actualiza Zarcont.",
                    "A file is missing on the server (404). This build's link is out of date: update Zarcont.");
        }
        if (e.contains("status code 403") || e.contains("status code 429")) {
            return Ui.t("El servidor rechazó la descarga. Espera unos minutos o cambia de red (VPN o datos móviles).",
                    "The server refused the file. Wait a few minutes or switch networks (VPN or mobile data).");
        }
        if (e.contains("status code 5")) {
            return Ui.t("El servidor de descargas no responde bien ahora. Prueba más tarde.", "The download server is down for now. Try again later.");
        }
        if (e.contains("certificate") || e.contains("TLS") || e.contains("tls")) {
            return Ui.t("Falló una conexión segura. Revisa la fecha y hora del teléfono o cambia de red.",
                    "A secure connection failed. Check the phone's date and time, or switch networks.");
        }
        if (e.contains("zip") || e.contains("Zip") || e.contains("archive")) {
            return Ui.t("El paquete de datos está dañado. Borra horizon-derived.zip de la carpeta del juego y pulsa Reintentar.",
                    "The data pack is damaged. Delete horizon-derived.zip from the game folder and tap Retry.");
        }
        if (e.contains("SHA-1")) {
            return Ui.t("Un archivo llegó dañado. Pulsa Reintentar.", "A file arrived damaged. Tap Retry.");
        }
        if (e.contains("Dns") || e.contains("onnect") || e.contains("timed out") || e.contains("Network")) {
            return Ui.t("No se pudo conectar con el servidor. Revisa la conexión y pulsa Reintentar.",
                    "Could not reach the server. Check the connection and tap Retry.");
        }
        return Ui.t("Algo salió mal. Pulsa Reintentar; la descarga continúa donde se quedó.",
                "Something went wrong. Tap Retry, the download continues where it stopped.");
    }

    public void run() {
        String[] p = nativeStatus().split("\t", -1);
        if (p.length < 7) {
            handler.postDelayed(this, 300);
            return;
        }
        long files = Long.parseLong(p[1]), filesTotal = Long.parseLong(p[2]);
        long bytes = Long.parseLong(p[3]), bytesTotal = Long.parseLong(p[4]);
        long now = SystemClock.elapsedRealtime();
        if (lastBytes >= 0 && now > lastTime && bytes >= lastBytes) {
            double s = (bytes - lastBytes) * 1000.0 / (now - lastTime);
            speed = speed == 0 ? s : speed * 0.8 + s * 0.2;
        }
        lastBytes = bytes;
        lastTime = now;
        int permille = 0;
        String line = "";
        if (bytesTotal > 0) {
            permille = (int) (1000 * bytes / Math.max(1, bytesTotal));
            line = (bytes >> 20) + " / " + (bytesTotal >> 20) + " MB";
            if (speed > 1024) line += "  ·  " + String.format(java.util.Locale.ROOT, "%.1f", speed / 1048576) + " MB/s";
        } else if (filesTotal > 0) {
            permille = (int) (1000 * files / Math.max(1, filesTotal));
            line = files + " / " + filesTotal + Ui.t(" archivos", " files");
        }
        bar.set(permille);
        stage.setText(stageName(p[0]) + "  " + (permille / 10) + "%");
        detail.setText(line);
        if (p[5].equals("done")) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            launch();
            return;
        }
        if (p[5].equals("error")) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            stage.setText(Ui.t("La descarga se detuvo", "The download stopped"));
            detail.setText("");
            failures++;
            lastError = p[6];
            String raw = p[6].replaceAll("https?://\\S+", "").trim();
            if (raw.length() > 160) raw = raw.substring(0, 160) + "…";
            showNote(friendlyError(p[6]) + (failures >= 2 && !raw.isEmpty() ? "\n\n" + Ui.t("Detalles: ", "Details: ") + raw : ""));
            if (failures >= 3) copyError.setVisibility(View.VISIBLE);
            button.setText(Ui.t("Reintentar", "Retry") + (failures > 1 ? " (" + failures + ")" : ""));
            button.setEnabled(true);
            button.setAlpha(1f);
            return;
        }
        handler.postDelayed(this, 500);
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** The game files are ready: the launcher (nick, skin, account, settings, Play). */
    private void launch() {
        startActivity(new Intent(this, ProfileActivity.class));
        finish();
    }

    private boolean waitingAccess;

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingAccess) {
            waitingAccess = false;
            recreate();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == REQUEST_STORAGE) recreate();
    }

    private static final int REQUEST_STORAGE = 1;
    private static final int REQUEST_NOTIFICATIONS = 3;

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(this);
        super.onDestroy();
    }
}