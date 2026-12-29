package dev.horizonlab.horizon;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Horizon's signed registry list and index (docs/mod-browser.md, docs/modding/src/reference/registry-index.md):
 * the list at dl.playhorizon.dev/dist/registry.json is signed (Ed25519) by the registry role of
 * the built-in roles-1.json chain (whose root key is built into Horizon); it pins the index.json
 * by SHA-256 and size, and names the bases its objects are fetched from. The index lists the
 * Horizon mods, resource packs, shader packs and shaders this launcher offers.
 */
final class HorizonRegistry {
    static final String GAME = "26.4.1";
    static final String SHADER_API = "0.2";
    static final String LIST_URL = "https://dl.playhorizon.dev/dist/registry.json";
    static final long MAX_LIST_BYTES = 64 * 1024;
    static final long MAX_INDEX_BYTES = 16L * 1024 * 1024;
    static final long MAX_FILE_BYTES = 64L * 1024 * 1024;

    private static final String ROOT_KEY = "M552DlGPycMhcT7WEZ9xWhkUE+tAUO1KSNOx1sdQ9lU=";
    private static final String ROLES_PAYLOAD_B64 = "ewogICJlcG9jaCI6IDEsCiAgImZsb29ycyI6IHsKICAgICJyZWdpc3RyeSI6IDE3OTY2MDE2MDAsCiAgICAicmVsZWFzZXMiOiAxNzk2NjAxNjAwCiAgfSwKICAiZm9ybWF0IjogMiwKICAiaXNzdWVkX2F0IjogIjIwMjYtMTItMDdUMTg6MDA6MjZaIiwKICAibGF1bmNoZXIiOiBbCiAgICAiYzhSM0xnbm02S1dON09PWWhWbGpuTzRPUHpFUElrOFVwb1JqYzVRdVB3ST0iCiAgXSwKICAicmVnaXN0cnkiOiBbCiAgICAiM3J5c0ZBME1odVU2TmFDTnJsR0lWLzBwaEFrQ1dVbk4rdzAzT2tMeEtBVT0iCiAgXSwKICAicmVsZWFzZXMiOiBbCiAgICAibSsrSkpBc1ZPcXd3VmZPQXJXUjR5dndjdEI3bXhKYmVhcHZGczJaY1Vmdz0iCiAgXSwKICAicm9sZSI6ICJyb2xlcyIsCiAgInJvb3QiOiB7CiAgICAia2V5cyI6IFsKICAgICAgIk01NTJEbEdQeWNNaGNUN1dFWjl4V2hrVUUrdEFVTzFLU05PeDFzZFE5bFU9IgogICAgXSwKICAgICJ0aHJlc2hvbGQiOiAxCiAgfSwKICAic2VxIjogMTc5NjY2NjQyNgp9";
    private static final String ROLES_SIG_B64 = "gsJFOZmUpMGs59iNZscB8h1vG0cw2xrPAYePo5uN6ehRcpeY3y7GYjN7D65blJvVZ/QZPr9iJhGvbqpyo+e7Dg==";
    private static final long ROLES_EPOCH = 1;
    private static final long REGISTRY_FLOOR = 1796601600L;
    private static final String[] REGISTRY_KEYS;

    static {
        REGISTRY_KEYS = verifyRoles();
        if (REGISTRY_KEYS.length == 0) throw new IllegalStateException("built-in roles-1.json does not verify");
    }

    private HorizonRegistry() {}

    private static byte[] decode(String b64) {
        return Base64.getDecoder().decode(b64);
    }

    /** Verifies the built-in roles-1.json against the root key and returns the registry role keys. */
    private static String[] verifyRoles() {
        try {
            byte[] payload = decode(ROLES_PAYLOAD_B64);
            byte[] sig = decode(ROLES_SIG_B64);
            byte[] root = decode(ROOT_KEY);
            byte[] prefix = "horizon dist v2 roles\n".getBytes(StandardCharsets.UTF_8);
            byte[] msg = new byte[prefix.length + payload.length];
            System.arraycopy(prefix, 0, msg, 0, prefix.length);
            System.arraycopy(payload, 0, msg, prefix.length, payload.length);
            if (!Ed25519.verify(root, msg, sig)) return new String[0];
            Map<String, Object> body = Json.obj(Json.parse(new String(payload, StandardCharsets.UTF_8)));
            if (body == null) return new String[0];
            if (Json.num(body, "format", 0) != 2 || !"roles".equals(Json.str(body, "role"))
                    || Json.num(body, "epoch", -1) != ROLES_EPOCH) return new String[0];
            Map<String, Object> rootBody = Json.map(body, "root");
            List<String> rootKeys = Json.strings(rootBody, "keys");
            if (Json.num(rootBody, "threshold", 0) != 1 || rootKeys.size() != 1 || !ROOT_KEY.equals(rootKeys.get(0))) {
                return new String[0];
            }
            List<String> keys = Json.strings(body, "registry");
            return keys.toArray(new String[0]);
        } catch (Exception e) {
            return new String[0];
        }
    }

    static final class Verified {
        long epoch;
        long seq;
        String sha256;
        long size;
        List<String> bases = new ArrayList<>();

        String indexUrl() {
            String base = bases.get(0);
            return base.replace("{tag}", "objects").replace("{file}", sha256);
        }

        boolean allows(String url) {
            if (url == null) return false;
            for (String base : bases) {
                int brace = base.indexOf('{');
                String head = brace >= 0 ? base.substring(0, brace) : base;
                int slash = head.lastIndexOf('/');
                if (slash > "https://".length()) {
                    String prefix = head.substring(0, slash + 1);
                    if (url.startsWith(prefix)) return true;
                }
            }
            return false;
        }
    }

    /** Verifies a registry.json envelope (signature by the registry role, format, epoch, floor, pin). */
    static Verified verifyList(byte[] envelopeBytes) {
        try {
            Map<String, Object> env = Json.obj(Json.parse(new String(envelopeBytes, StandardCharsets.UTF_8)));
            if (env == null) return null;
            String payloadB64 = Json.str(env, "payload");
            List<String> sigs = Json.strings(env, "signatures");
            if (payloadB64 == null || sigs.isEmpty()) return null;
            byte[] payload = decode(payloadB64);
            byte[] prefix = "horizon dist v2 registry\n".getBytes(StandardCharsets.UTF_8);
            byte[] msg = new byte[prefix.length + payload.length];
            System.arraycopy(prefix, 0, msg, 0, prefix.length);
            System.arraycopy(payload, 0, msg, prefix.length, payload.length);
            boolean signed = false;
            for (String s : sigs) {
                byte[] sig;
                try {
                    sig = decode(s);
                } catch (Exception e) {
                    continue;
                }
                for (String key : REGISTRY_KEYS) {
                    if (Ed25519.verify(decode(key), msg, sig)) {
                        signed = true;
                        break;
                    }
                }
                if (signed) break;
            }
            if (!signed) return null;
            Map<String, Object> body = Json.obj(Json.parse(new String(payload, StandardCharsets.UTF_8)));
            if (body == null) return null;
            if (Json.num(body, "format", 0) != 2 || !"registry".equals(Json.str(body, "role"))) return null;
            long epoch = Json.num(body, "epoch", -1);
            long seq = Json.num(body, "seq", -1);
            if (epoch != ROLES_EPOCH || seq < REGISTRY_FLOOR) return null;
            Map<String, Object> pin = Json.map(body, "index");
            String sha = Json.str(pin, "sha256");
            long size = Json.num(pin, "size", -1);
            if (sha == null || !sha.matches("[0-9a-f]{64}") || size <= 0 || size > MAX_INDEX_BYTES) return null;
            Verified v = new Verified();
            v.epoch = epoch;
            v.seq = seq;
            v.sha256 = sha;
            v.size = size;
            for (String base : Json.strings(body, "bases")) {
                if (base.startsWith("https://") && base.contains("{tag}") && base.contains("{file}")
                        && !base.contains("..") && !base.contains("@")) v.bases.add(base);
            }
            if (v.bases.isEmpty()) return null;
            return v;
        } catch (Exception e) {
            return null;
        }
    }

    static final class FileEntry {
        String name, url, sha256, signature;
        long size;
    }

    static final class Version {
        String version, published, api, side, game;
        List<String> capabilities = new ArrayList<>();
        boolean wasm;
        FileEntry file;

        boolean targets(String kind, String game) {
            if (this.game == null) return false;
            if (this.game.equals(game)) return true;
            boolean previous = ("26.4".equals(this.game) || "26.3".equals(this.game)) && "26.4.1".equals(game);
            if (!previous) return false;
            if ("mod".equals(kind)) return "0.2".equals(api);
            return "resourcepack".equals(kind) || "shader".equals(kind) || "shaderpack".equals(kind)
                    || "datapack".equals(kind);
        }

        boolean knownCapabilities() {
            for (String c : capabilities) if (!"registries".equals(c)) return false;
            return true;
        }
    }

    static final class Revoked {
        String id, sha256, reason;
    }

    static final class Project {
        String id, kind, name, summary, license, source, icon, key, updated;
        List<String> authors = new ArrayList<>(), categories = new ArrayList<>(), tags = new ArrayList<>(),
                screenshots = new ArrayList<>();
        long downloads, stars;
        List<Version> versions = new ArrayList<>();
    }

    static final class Index {
        List<Project> projects = new ArrayList<>();
        List<Revoked> revoked = new ArrayList<>();

        Project project(String id) {
            for (Project p : projects) if (p.id.equals(id)) return p;
            return null;
        }

        /** Why the file of id with this sha256 was taken down, or null. */
        String revocation(String id, String sha256) {
            for (Revoked r : revoked) {
                if (r.id.equals(id) && (r.sha256 == null || r.sha256.equalsIgnoreCase(sha256))) return r.reason;
            }
            return null;
        }

        /** A project's newest version this build may install (game 26.4.1, known capabilities, not taken down). */
        Version installable(Project p) {
            if (p == null) return null;
            for (Version v : p.versions) {
                if (v.file == null || v.file.sha256 == null) continue;
                if (!v.targets(p.kind, GAME)) continue;
                if (!v.knownCapabilities()) continue;
                if ("mod".equals(p.kind) && v.wasm) continue;
                if ("shader".equals(p.kind) && !SHADER_API.equals(v.api)) continue;
                if (revocation(p.id, v.file.sha256) != null) continue;
                return v;
            }
            return null;
        }
    }

    static Index parseIndex(byte[] bytes) {
        Map<String, Object> root = Json.obj(Json.parse(new String(bytes, StandardCharsets.UTF_8)));
        if (root == null) throw new IllegalArgumentException("index is not an object");
        if (Json.num(root, "schema", 0) != 1) throw new IllegalArgumentException("unsupported registry schema");
        Index index = new Index();
        List<Object> projects = Json.list(root, "projects");
        if (projects != null) {
            for (Object po : projects) {
                Map<String, Object> pm = Json.obj(po);
                if (pm == null) continue;
                Project p = new Project();
                p.id = Json.str(pm, "id", "");
                p.kind = Json.str(pm, "kind", "");
                p.name = Json.str(pm, "name", p.id);
                p.summary = Json.str(pm, "summary", "");
                p.license = Json.str(pm, "license", "");
                p.source = Json.str(pm, "source", "");
                p.icon = Json.str(pm, "icon");
                p.key = Json.str(pm, "key");
                p.updated = Json.str(pm, "updated", "");
                p.authors = Json.strings(pm, "authors");
                p.categories = Json.strings(pm, "categories");
                p.tags = Json.strings(pm, "tags");
                p.screenshots = Json.strings(pm, "screenshots");
                p.downloads = Json.num(pm, "downloads", 0);
                p.stars = Json.num(pm, "stars", 0);
                List<Object> versions = Json.list(pm, "versions");
                if (versions != null) {
                    for (Object vo : versions) {
                        Map<String, Object> vm = Json.obj(vo);
                        if (vm == null) continue;
                        Version v = new Version();
                        v.version = Json.str(vm, "version", "");
                        v.published = Json.str(vm, "published", "");
                        v.api = Json.str(vm, "api", "");
                        v.side = Json.str(vm, "side", "");
                        v.game = Json.str(vm, "game", "");
                        v.capabilities = Json.strings(vm, "capabilities");
                        v.wasm = Json.map(vm, "wasm") != null;
                        Map<String, Object> fm = Json.map(vm, "file");
                        if (fm != null) {
                            FileEntry f = new FileEntry();
                            f.name = Json.str(fm, "name", "");
                            f.url = Json.str(fm, "url", "");
                            f.sha256 = Json.str(fm, "sha256", "");
                            f.signature = Json.str(fm, "signature");
                            f.size = Json.num(fm, "size", 0);
                            v.file = f;
                        }
                        p.versions.add(v);
                    }
                }
                index.projects.add(p);
            }
        }
        List<Object> revoked = Json.list(root, "revoked");
        if (revoked != null) {
            for (Object ro : revoked) {
                Map<String, Object> rm = Json.obj(ro);
                if (rm == null) continue;
                Revoked r = new Revoked();
                r.id = Json.str(rm, "id", "");
                r.sha256 = Json.str(rm, "sha256");
                r.reason = Json.str(rm, "reason", "");
                index.revoked.add(r);
            }
        }
        return index;
    }

    /** A plain file name, or null when it could escape its folder or confuse a filesystem. */
    static String plainName(String name) {
        if (name == null) return null;
        String n = name.trim();
        if (n.isEmpty() || n.length() > 128 || !n.equals(name)) return null;
        if (n.startsWith(".") || n.contains("/") || n.contains("\\") || n.contains(":")) return null;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '"' || c == '*' || c == '?' || c == '<' || c == '>' || c == '|') return null;
        }
        return n;
    }

    /** Where a registry file may come from: a GitHub release asset or the registry's own file host. */
    static boolean allowedFileUrl(String url) {
        if (url == null) return false;
        if (url.startsWith("https://dl.playhorizon.dev/mods/")) {
            return !url.contains("..") && !url.contains("?") && !url.contains("#") && plainName(url.substring(url.lastIndexOf('/') + 1)) != null;
        }
        if (!url.startsWith("https://github.com/")) return false;
        String rest = url.substring("https://github.com/".length());
        String[] p = rest.split("/", -1);
        if (p.length != 6 || !"releases".equals(p[2]) || !"download".equals(p[3])) return false;
        if (!p[0].matches("[A-Za-z0-9_.-]+") || !p[1].matches("[A-Za-z0-9_.-]+") || !p[4].matches("[A-Za-z0-9_.+-]+")) return false;
        return plainName(p[5]) != null;
    }

    static boolean allowedIconUrl(String url) {
        return url != null && url.startsWith("https://horizon-rust.github.io/horizon-mods/") && !url.contains("..");
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
