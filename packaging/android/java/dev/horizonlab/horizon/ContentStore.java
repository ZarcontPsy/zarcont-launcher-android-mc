package dev.horizonlab.horizon;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What the content hub installed: one small JSON manifest in the launcher's private files
 * (content-installed.json) naming each item's source, version, checksum and file in the game
 * folder, plus the game-folder files the launcher shares with the game (horizon-mods.txt and the
 * registry index record the in-game mod browser reads).
 */
final class ContentStore {
    static final class Installed {
        String key, source, kind, id, name, version, versionId, file, sha256, sha512, icon;
        long size, installedAt;
        boolean enabled = true;
        /** A mod package carrying code ([wasm]/[native]): on Android only its content loads. */
        boolean code;

        String toJson() {
            StringBuilder b = new StringBuilder();
            b.append('{');
            b.append("\"key\":").append(Json.quote(key)).append(',');
            b.append("\"source\":").append(Json.quote(source)).append(',');
            b.append("\"kind\":").append(Json.quote(kind)).append(',');
            b.append("\"id\":").append(Json.quote(id)).append(',');
            b.append("\"name\":").append(Json.quote(name)).append(',');
            b.append("\"version\":").append(Json.quote(version)).append(',');
            b.append("\"versionId\":").append(Json.quote(versionId)).append(',');
            b.append("\"file\":").append(Json.quote(file)).append(',');
            b.append("\"sha256\":").append(Json.quote(sha256)).append(',');
            b.append("\"sha512\":").append(Json.quote(sha512)).append(',');
            b.append("\"icon\":").append(Json.quote(icon)).append(',');
            b.append("\"size\":").append(size).append(',');
            b.append("\"installedAt\":").append(installedAt).append(',');
            b.append("\"enabled\":").append(enabled).append(',');
            b.append("\"code\":").append(code);
            b.append('}');
            return b.toString();
        }

        static Installed fromJson(Object o) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) return null;
            Installed it = new Installed();
            it.key = Json.str(m, "key", "");
            it.source = Json.str(m, "source", "");
            it.kind = Json.str(m, "kind", "");
            it.id = Json.str(m, "id", "");
            it.name = Json.str(m, "name", it.id);
            it.version = Json.str(m, "version", "");
            it.versionId = Json.str(m, "versionId");
            it.file = Json.str(m, "file", "");
            it.sha256 = Json.str(m, "sha256");
            it.sha512 = Json.str(m, "sha512");
            it.icon = Json.str(m, "icon");
            it.size = Json.num(m, "size", 0);
            it.installedAt = Json.num(m, "installedAt", 0);
            it.enabled = Json.bool(m, "enabled", true);
            it.code = Json.bool(m, "code", false);
            if (it.key.isEmpty() || it.file.isEmpty()) return null;
            return it;
        }
    }

    private final File file;
    private final List<Installed> items = new ArrayList<>();

    ContentStore(File internalDir) {
        if (!internalDir.isDirectory()) internalDir.mkdirs();
        file = new File(internalDir, "content-installed.json");
        load();
    }

    static String key(String source, String kind, String id) {
        return source + ":" + kind + ":" + id;
    }

    private void load() {
        items.clear();
        try {
            if (!file.isFile()) return;
            List<Object> arr = Json.arr(Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)));
            if (arr == null) return;
            for (Object o : arr) {
                Installed it = Installed.fromJson(o);
                if (it != null) items.add(it);
            }
        } catch (Exception e) {
            // A damaged manifest starts over; installed files stay on disk.
            items.clear();
        }
    }

    synchronized List<Installed> list() {
        return new ArrayList<>(items);
    }

    synchronized Installed find(String key) {
        for (Installed it : items) if (it.key.equals(key)) return it;
        return null;
    }

    synchronized Installed findByFile(String relative) {
        for (Installed it : items) if (it.file.equals(relative)) return it;
        return null;
    }

    synchronized boolean isEmpty() {
        return items.isEmpty();
    }

    synchronized void put(Installed it) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).key.equals(it.key)) {
                items.set(i, it);
                save();
                return;
            }
        }
        items.add(it);
        save();
    }

    synchronized void remove(String key) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).key.equals(key)) {
                items.remove(i);
                save();
                return;
            }
        }
    }

    synchronized void save() {
        StringBuilder b = new StringBuilder();
        b.append("[\n");
        for (int i = 0; i < items.size(); i++) {
            b.append("  ").append(items.get(i).toJson());
            if (i + 1 < items.size()) b.append(',');
            b.append('\n');
        }
        b.append("]\n");
        try {
            writeAtomic(file, b.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Nothing else to do: the next save retries.
        }
    }

    /** Writes bytes beside target and renames over it, so a crash never leaves half a file. */
    static void writeAtomic(File target, byte[] bytes) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        File tmp = new File(target.getPath() + ".part");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.flush();
        }
        if (!tmp.renameTo(target)) {
            if (target.exists() && !target.delete()) {
                tmp.delete();
                throw new IOException("could not replace " + target.getName());
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                throw new IOException("could not rename into " + target.getName());
            }
        }
    }

    /** A file name in folder no other tracked item owns (a name clash gets -<id> before its extension). */
    static String freeName(String folder, String name, ContentStore store, String myKey, String id) {
        String clean = HorizonRegistry.plainName(name);
        if (clean == null) throw new IllegalArgumentException("bad file name");
        String rel = folder + "/" + clean;
        Installed owner = store == null ? null : store.findByFile(rel);
        if (owner == null || owner.key.equals(myKey)) return clean;
        int dot = clean.lastIndexOf('.');
        String base = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        String alt = base + "-" + id.replaceAll("[^A-Za-z0-9_-]", "") + ext;
        return HorizonRegistry.plainName(alt) != null ? alt : base + "-" + Math.abs(myKey.hashCode()) + ext;
    }

    /** Turns mod.<id> on or off in horizon-mods.txt, keeping every other line as it was. */
    static void setModEnabled(File home, String id, boolean enabled) {
        File f = new File(home, "horizon-mods.txt");
        String prefix = "mod." + id + ":";
        StringBuilder out = new StringBuilder();
        try {
            if (f.isFile()) {
                for (String line : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n", -1)) {
                    if (line.trim().startsWith(prefix)) continue;
                    if (line.isEmpty() && out.length() == 0) continue;
                    out.append(line).append('\n');
                }
            }
            if (enabled) out.append(prefix).append("true\n");
            String text = out.toString();
            while (text.endsWith("\n\n")) text = text.substring(0, text.length() - 1);
            writeAtomic(f, text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // The file stays as it was.
        }
    }

    /** Publishes the verified registry index where the game reads it (mod-browser/v2). */
    static void writeIndexRecord(File home, HorizonRegistry.Verified v, byte[] indexBytes) {
        try {
            File dir = new File(home, "mod-browser/v2");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File index = new File(dir, "index-" + v.sha256 + ".json");
            if (!index.isFile() || index.length() != indexBytes.length) writeAtomic(index, indexBytes);
            String record = "{\n  \"epoch\": " + v.epoch + ",\n  \"seq\": " + v.seq + ",\n  \"index\": {\n    \"sha256\": \""
                    + v.sha256 + "\",\n    \"size\": " + v.size + "\n  }\n}";
            File rec = new File(dir, "record.json");
            byte[] want = record.getBytes(StandardCharsets.UTF_8);
            boolean same = rec.isFile() && rec.length() == want.length
                    && java.util.Arrays.equals(Files.readAllBytes(rec.toPath()), want);
            if (!same) writeAtomic(rec, want);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().startsWith("index-") && !f.getName().equals(index.getName())) f.delete();
                }
            }
        } catch (Exception e) {
            // Publishing is a bonus for the in-game browser; installing still works.
        }
    }
}
