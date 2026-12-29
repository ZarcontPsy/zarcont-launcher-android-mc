package dev.horizonlab.horizon;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * What the content hub does to the game folder: keeps Horizon's verified registry index (and
 * publishes it where the game's in-game mod browser reads it), downloads with size and checksum
 * checks (SHA-256 and the author's minisign for Horizon; SHA-512 for Modrinth), installs into
 * horizon-mods/ resourcepacks/ or shaderpacks/, records what it installed, and finds and applies
 * updates. Pure Java (no android.*), so the whole flow is exercised by a host self-test.
 */
final class ContentOps {
    static final long INDEX_FRESH_MS = 10 * 60 * 1000L;
    static final long MAX_MODRINTH_FILE = 128L * 1024 * 1024;
    static final long FREE_MARGIN = 48L * 1024 * 1024;

    interface Listener {
        void status(String text);
    }

    private ContentOps() {}

    // ------------------------------------------------------------------ registry index

    private static byte[] indexBytes;
    private static String indexSha;
    private static HorizonRegistry.Index index;
    private static HorizonRegistry.Verified verified;
    private static long indexCheckedAt;
    private static String indexError;

    static synchronized HorizonRegistry.Index ensureIndex(File cacheDir, File home, boolean allowNetwork, boolean force, Listener l)
            throws IOException {
        if (index == null) loadDisk(cacheDir);
        boolean fresh = index != null && System.currentTimeMillis() - indexCheckedAt < INDEX_FRESH_MS;
        if (index != null && !force && (!allowNetwork || fresh)) return index;
        if (!allowNetwork) {
            if (index != null) return index;
            throw new IOException("El catálogo de Zarcont aún no está descargado");
        }
        try {
            if (l != null) l.status("Actualizando catálogo de Zarcont…");
            byte[] list = Net.getBytes(HorizonRegistry.LIST_URL, (int) HorizonRegistry.MAX_LIST_BYTES);
            HorizonRegistry.Verified v = HorizonRegistry.verifyList(list);
            if (v == null) throw new IOException("La lista del registro no superó la verificación de firma");
            byte[] bytes = Net.getBytes(v.indexUrl(), (int) HorizonRegistry.MAX_INDEX_BYTES);
            if (bytes.length != v.size) throw new IOException("El tamaño del índice no coincide con la lista");
            String sha = sha256Hex(bytes);
            if (!sha.equals(v.sha256)) throw new IOException("El SHA-256 del índice no coincide con la lista");
            HorizonRegistry.Index parsed = (index != null && sha.equals(indexSha)) ? index : HorizonRegistry.parseIndex(bytes);
            if (!cacheDir.isDirectory()) cacheDir.mkdirs();
            ContentStore.writeAtomic(new File(cacheDir, "registry-list.json"), list);
            ContentStore.writeAtomic(new File(cacheDir, "registry-index-" + sha + ".json"), bytes);
            deleteOldIndexes(cacheDir, sha);
            indexBytes = bytes;
            indexSha = sha;
            index = parsed;
            verified = v;
            indexCheckedAt = System.currentTimeMillis();
            indexError = null;
            ContentStore.writeIndexRecord(home, v, bytes);
            return index;
        } catch (Exception e) {
            indexError = friendly(e);
            if (index != null) return index;
            throw e instanceof IOException ? (IOException) e : new IOException(indexError, e);
        }
    }

    static synchronized String indexError() {
        return indexError;
    }

    private static void loadDisk(File cacheDir) {
        try {
            File listFile = new File(cacheDir, "registry-list.json");
            if (!listFile.isFile()) return;
            HorizonRegistry.Verified v = HorizonRegistry.verifyList(Files.readAllBytes(listFile.toPath()));
            if (v == null) return;
            File idxFile = new File(cacheDir, "registry-index-" + v.sha256 + ".json");
            if (!idxFile.isFile() || idxFile.length() != v.size) return;
            byte[] bytes = Files.readAllBytes(idxFile.toPath());
            if (bytes.length != v.size || !sha256Hex(bytes).equals(v.sha256)) return;
            indexBytes = bytes;
            indexSha = v.sha256;
            index = HorizonRegistry.parseIndex(bytes);
            verified = v;
            indexCheckedAt = listFile.lastModified();
        } catch (Exception e) {
            index = null;
        }
    }

    private static void deleteOldIndexes(File cacheDir, String keepSha) {
        File[] files = cacheDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith("registry-index-") && !n.equals("registry-index-" + keepSha + ".json")) f.delete();
        }
    }

    // ------------------------------------------------------------------ hashing

    static String hex(byte[] b) {
        char[] out = new char[b.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < b.length; i++) {
            out[i * 2] = digits[(b[i] >> 4) & 0xf];
            out[i * 2 + 1] = digits[b[i] & 0xf];
        }
        return new String(out);
    }

    static String sha256Hex(byte[] data) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String digestHex(File f, String algorithm) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return hex(md.digest());
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.getMessage());
        }
    }

    // ------------------------------------------------------------------ install

    static String kindGroup(String registryKind) {
        if ("mod".equals(registryKind)) return "mod";
        if ("resourcepack".equals(registryKind)) return "resourcepack";
        if ("shader".equals(registryKind) || "shaderpack".equals(registryKind)) return "shader";
        return null;
    }

    static String folderFor(String kind) {
        if ("mod".equals(kind)) return "horizon-mods";
        if ("resourcepack".equals(kind)) return "resourcepacks";
        return "shaderpacks";
    }

    private static boolean isInside(File home, File f) {
        try {
            String base = home.getCanonicalPath() + File.separator;
            return f.getCanonicalPath().startsWith(base);
        } catch (IOException e) {
            return false;
        }
    }

    private static void checkSpace(File home, long size) throws IOException {
        if (home.getUsableSpace() < size + FREE_MARGIN) throw new IOException("Sin espacio libre suficiente en el almacenamiento");
    }

    private static Net.Progress progress(final Listener l, final String label) {
        return new Net.Progress() {
            public void onProgress(long done, long total) {
                if (l == null) return;
                if (total > 0) l.status(label + " " + Math.min(100, (int) (done * 100 / total)) + "%");
                else l.status(label + " " + (done >> 10) + " KB");
            }

            public boolean cancelled() {
                return false;
            }
        };
    }

    /** Moves a verified part file over target, keeping the old file until the new one is in place. */
    private static void moveInto(File part, File target) throws IOException {
        File old = new File(target.getPath() + ".old");
        old.delete();
        boolean had = target.isFile();
        if (had && !target.renameTo(old)) {
            if (!target.delete()) throw new IOException("No se pudo reemplazar " + target.getName());
            had = false;
        }
        if (!part.renameTo(target)) {
            try (InputStream in = new FileInputStream(part); OutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
            } catch (IOException e) {
                if (had) old.renameTo(target);
                throw e;
            }
            part.delete();
        }
        old.delete();
    }

    static ContentStore.Installed installHorizon(File home, ContentStore store, HorizonRegistry.Index idx,
            HorizonRegistry.Project p, HorizonRegistry.Version v, Listener l) throws IOException {
        if (p == null || v == null || v.file == null) throw new IOException("El proyecto no tiene una versión instalable");
        String kind = kindGroup(p.kind);
        if (kind == null) throw new IOException("Este tipo de contenido no se instala en Android");
        HorizonRegistry.FileEntry f = v.file;
        if (!HorizonRegistry.allowedFileUrl(f.url)) throw new IOException("Dirección de descarga no permitida");
        String name = HorizonRegistry.plainName(f.name);
        if (name == null) throw new IOException("Nombre de archivo no válido");
        if (f.size <= 0 || f.size > HorizonRegistry.MAX_FILE_BYTES) throw new IOException("Tamaño de archivo no válido");
        if (f.sha256 == null || !f.sha256.matches("[0-9a-f]{64}")) throw new IOException("Hash del archivo no válido");
        String revoked = idx.revocation(p.id, f.sha256);
        if (revoked != null) throw new IOException("Retirado del registro: " + revoked);
        String key = ContentStore.key("horizon", kind, p.id);
        File staging = new File(home, ".horizon-content");
        if (!staging.isDirectory() && !staging.mkdirs()) throw new IOException("No se pudo crear la carpeta temporal");
        File part = new File(staging, name + ".part");
        part.delete();
        try {
            checkSpace(home, f.size);
            if (l != null) l.status("Descargando " + p.name + "…");
            long got = Net.download(f.url, part, f.size, progress(l, "Descargando " + p.name));
            if (got != f.size) throw new IOException("El tamaño recibido no coincide");
            if (!digestHex(part, "SHA-256").equals(f.sha256)) throw new IOException("El SHA-256 no coincide");
            if (p.key != null) {
                if (f.signature == null || !Minisign.verify(p.key, f.signature, part)) {
                    throw new IOException("La firma del autor no es válida");
                }
            }
            if (l != null) l.status("Instalando " + p.name + "…");
            String folder = folderFor(kind);
            ContentStore.Installed prev = store.find(key);
            String targetName;
            if ("mod".equals(kind)) {
                targetName = HorizonRegistry.plainName(p.id + ".hmod");
                if (targetName == null) throw new IOException("Identificador de mod no válido");
                ContentStore.Installed owner = store.findByFile(folder + "/" + targetName);
                if (owner != null && !owner.key.equals(key)) {
                    targetName = ContentStore.freeName(folder, targetName, store, key, p.id);
                }
            } else {
                targetName = ContentStore.freeName(folder, name, store, key, p.id);
            }
            File dir = new File(home, folder);
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No se pudo crear " + folder);
            File target = new File(dir, targetName);
            moveInto(part, target);
            String rel = folder + "/" + targetName;
            if (prev != null && !prev.file.equals(rel)) {
                File old = new File(home, prev.file);
                if (old.isFile() && isInside(home, old)) old.delete();
            }
            ContentStore.Installed it = new ContentStore.Installed();
            it.key = key;
            it.source = "horizon";
            it.kind = kind;
            it.id = p.id;
            it.name = p.name;
            it.version = v.version;
            it.file = rel;
            it.sha256 = f.sha256;
            it.size = f.size;
            it.icon = HorizonRegistry.allowedIconUrl(p.icon) ? p.icon : null;
            it.installedAt = System.currentTimeMillis();
            it.enabled = true;
            if ("mod".equals(kind)) it.code = modHasCode(new File(home, rel));
            store.put(it);
            if ("mod".equals(kind)) ContentStore.setModEnabled(home, p.id, true);
            return it;
        } finally {
            part.delete();
        }
    }

    static ContentStore.Installed installModrinth(File home, ContentStore store, String kind, String projectId,
            String title, String iconUrl, Modrinth.Version v, Listener l) throws IOException {
        if (v == null || v.primaryFile() == null) throw new IOException("Sin versión compatible con 26.4.1");
        Modrinth.File f = v.primaryFile();
        if (!Modrinth.allowedCdnUrl(f.url)) throw new IOException("Dirección de descarga no permitida");
        String name = HorizonRegistry.plainName(f.filename);
        if (name == null) throw new IOException("Nombre de archivo no válido");
        if (f.size <= 0 || f.size > MAX_MODRINTH_FILE) throw new IOException("Tamaño de archivo no válido");
        if (f.sha512 == null || !f.sha512.matches("[0-9a-f]{128}")) throw new IOException("Hash del archivo no válido");
        String key = ContentStore.key("modrinth", kind, projectId);
        File staging = new File(home, ".horizon-content");
        if (!staging.isDirectory() && !staging.mkdirs()) throw new IOException("No se pudo crear la carpeta temporal");
        File part = new File(staging, name + ".part");
        part.delete();
        try {
            checkSpace(home, f.size);
            if (l != null) l.status("Descargando " + title + "…");
            long got = Net.download(f.url, part, f.size, progress(l, "Descargando " + title));
            if (got != f.size) throw new IOException("El tamaño recibido no coincide");
            if (!digestHex(part, "SHA-512").equalsIgnoreCase(f.sha512)) throw new IOException("El SHA-512 no coincide");
            if (l != null) l.status("Instalando " + title + "…");
            String folder = folderFor(kind);
            ContentStore.Installed prev = store.find(key);
            String targetName = ContentStore.freeName(folder, name, store, key, projectId);
            File dir = new File(home, folder);
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No se pudo crear " + folder);
            File target = new File(dir, targetName);
            moveInto(part, target);
            String rel = folder + "/" + targetName;
            if (prev != null && !prev.file.equals(rel)) {
                File old = new File(home, prev.file);
                if (old.isFile() && isInside(home, old)) old.delete();
            }
            ContentStore.Installed it = new ContentStore.Installed();
            it.key = key;
            it.source = "modrinth";
            it.kind = kind;
            it.id = projectId;
            it.name = title;
            it.version = v.versionNumber != null && !v.versionNumber.isEmpty() ? v.versionNumber : v.name;
            it.versionId = v.id;
            it.file = rel;
            it.sha512 = f.sha512;
            it.size = f.size;
            it.icon = Modrinth.allowedIconUrl(iconUrl) ? iconUrl : null;
            it.installedAt = System.currentTimeMillis();
            it.enabled = true;
            store.put(it);
            return it;
        } finally {
            part.delete();
        }
    }

    static Modrinth.Version resolveModrinthVersion(String projectId, String kind) throws IOException {
        String json = Net.getText(Modrinth.versionsUrl(projectId), 4 << 20);
        Modrinth.Version v = Modrinth.pickVersion(Modrinth.parseVersions(json), kind);
        if (v == null) throw new IOException("Sin versión compatible con Minecraft 26.4.1");
        return v;
    }

    /** Whether a mod package carries code (a [wasm] or [native] section of its manifest): on
     * Android that code cannot run (only its blocks, assets and data load). */
    static boolean modHasCode(File file) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(file)) {
            java.util.zip.ZipEntry e = z.getEntry("horizon-mod.toml");
            if (e == null) return false;
            byte[] all = new byte[1 << 16];
            int len = 0;
            try (InputStream in = z.getInputStream(e)) {
                int n;
                while (len < all.length && (n = in.read(all, len, all.length - len)) > 0) len += n;
            }
            for (String line : new String(all, 0, len, StandardCharsets.UTF_8).split("\n")) {
                String t = line.trim();
                if (t.equals("[wasm]") || t.equals("[native]")) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static boolean removeInstalled(File home, ContentStore store, ContentStore.Installed it) {
        File f = new File(home, it.file);
        boolean deleted = !f.exists() || (isInside(home, f) && deleteTree(f));
        if ("mod".equals(it.kind)) ContentStore.setModEnabled(home, it.id, false);
        store.remove(it.key);
        return deleted;
    }

    /** Deletes a file, or a folder pack/shader (zip or extracted folder) and everything in it. */
    private static boolean deleteTree(File f) {
        if (!f.exists()) return true;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File kid : kids) deleteTree(kid);
        }
        return f.delete();
    }

    static void setModEnabled(File home, ContentStore store, ContentStore.Installed it, boolean enabled) {
        ContentStore.setModEnabled(home, it.id, enabled);
        it.enabled = enabled;
        store.put(it);
    }

    // ------------------------------------------------------------------ updates

    static final class Pending {
        ContentStore.Installed entry;
        HorizonRegistry.Project project;
        HorizonRegistry.Version horizon;
        Modrinth.Version modrinth;
        String revoked;
        String error;
    }

    static final class Summary {
        int updated, available, revoked, failed;
        String error;
    }

    static List<Pending> findUpdates(File cacheDir, File home, ContentStore store, boolean allowNetwork, Listener l) {
        List<ContentStore.Installed> items = store.list();
        List<Pending> out = new ArrayList<>();
        if (items.isEmpty()) return out;
        boolean needIndex = false;
        for (ContentStore.Installed it : items) if ("horizon".equals(it.source)) needIndex = true;
        HorizonRegistry.Index idx = null;
        String idxErr = null;
        if (needIndex) {
            try {
                idx = ensureIndex(cacheDir, home, allowNetwork, false, l);
            } catch (Exception e) {
                idxErr = friendly(e);
            }
        }
        for (ContentStore.Installed it : items) {
            Pending p = new Pending();
            p.entry = it;
            if ("horizon".equals(it.source)) {
                if (idx == null) {
                    p.error = idxErr != null ? idxErr : "El catálogo de Zarcont no está disponible";
                    out.add(p);
                    continue;
                }
                HorizonRegistry.Project proj = idx.project(it.id);
                if (proj == null) {
                    p.revoked = "Ya no está en el registro de Zarcont";
                    out.add(p);
                    continue;
                }
                HorizonRegistry.Version v = idx.installable(proj);
                if (v == null) {
                    String why = idx.revocation(it.id, it.sha256);
                    if (why != null) {
                        p.revoked = why;
                        out.add(p);
                    } else {
                        p.error = "No hay versión compatible con 26.4.1";
                        out.add(p);
                    }
                    continue;
                }
                if (it.sha256 == null || !v.file.sha256.equals(it.sha256)) {
                    p.project = proj;
                    p.horizon = v;
                    out.add(p);
                }
            } else if ("modrinth".equals(it.source)) {
                if (!allowNetwork) continue;
                try {
                    Modrinth.Version v = resolveModrinthVersion(it.id, it.kind);
                    if (it.versionId == null || !v.id.equals(it.versionId)) {
                        p.modrinth = v;
                        out.add(p);
                    }
                } catch (Exception e) {
                    p.error = friendly(e);
                    out.add(p);
                }
            }
        }
        return out;
    }

    static Summary applyUpdates(File cacheDir, File home, ContentStore store, boolean allowNetwork, Listener l) {
        Summary s = new Summary();
        List<Pending> pending = findUpdates(cacheDir, home, store, allowNetwork, l);
        for (Pending p : pending) {
            if (p.error != null) {
                s.failed++;
                if (s.error == null) s.error = p.error;
                continue;
            }
            if (p.revoked != null) {
                s.revoked++;
                ContentStore.Installed it = p.entry;
                if ("mod".equals(it.kind) && it.enabled) {
                    ContentStore.setModEnabled(home, it.id, false);
                    it.enabled = false;
                    store.put(it);
                }
                continue;
            }
            s.available++;
            try {
                if (p.horizon != null) {
                    HorizonRegistry.Index idx = ensureIndex(cacheDir, home, allowNetwork, false, l);
                    installHorizon(home, store, idx, p.project, p.horizon, l);
                } else if (p.modrinth != null) {
                    installModrinth(home, store, p.entry.kind, p.entry.id, p.entry.name, p.entry.icon, p.modrinth, l);
                }
                s.updated++;
            } catch (Exception e) {
                s.failed++;
                if (s.error == null) s.error = friendly(e);
            }
        }
        return s;
    }

    static Summary autoUpdate(File cacheDir, File home, File internalDir, Listener l) {
        ContentStore store = new ContentStore(internalDir);
        if (store.isEmpty()) return new Summary();
        return applyUpdates(cacheDir, home, store, true, l);
    }

    static String friendly(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
        if (e instanceof Net.HttpError) {
            int code = ((Net.HttpError) e).status;
            if (code == 404 || code == 410) return "Archivo no encontrado en el servidor (HTTP " + code + ")";
            if (code == 403 || code == 429) return "El servidor rechazó la petición (HTTP " + code + "); espera un momento";
            if (code >= 500) return "El servidor no responde bien ahora (HTTP " + code + ")";
        }
        if (m.contains("too large")) return "El archivo es demasiado grande";
        if (m.contains("timed out") || m.contains("Unable to resolve host") || m.contains("Failed to connect")
                || m.contains("UnknownHost")) return "Sin conexión con el servidor";
        if (m.contains("not an https")) return "Dirección no permitida";
        return m;
    }
}
