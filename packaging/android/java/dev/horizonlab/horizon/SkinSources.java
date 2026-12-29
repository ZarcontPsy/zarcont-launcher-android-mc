package dev.horizonlab.horizon;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The skin hub's own sources (no Laby dependency): MineSkin's public API v2 for the skin gallery
 * and the official cape list, and Mojang's public profile API for looking a player up.
 * Pure Java (host self-test covers the parsing).
 */
final class SkinSources {
    private SkinSources() {}

    static String encode(String s) {
        return Modrinth.encode(s);
    }

    static boolean validHash(String h) {
        return h != null && h.matches("[0-9a-f]{64}");
    }

    static String textureUrl(String hash) {
        return "https://textures.minecraft.net/texture/" + hash;
    }

    static boolean allowedTextureUrl(String url) {
        return url != null && url.matches("https://textures\\.minecraft\\.net/texture/[0-9a-f]{64}");
    }

    private static String https(String url) {
        if (url == null) return null;
        String u = url.startsWith("http://") ? "https://" + url.substring(7) : url;
        return allowedTextureUrl(u) ? u : null;
    }

    // ------------------------------------------------------------------ MineSkin gallery

    static String msSkinsUrl(String after, int size) {
        StringBuilder u = new StringBuilder("https://api.mineskin.org/v2/skins?size=").append(Math.max(1, Math.min(30, size)));
        if (after != null && !after.isEmpty()) u.append("&after=").append(encode(after));
        return u.toString();
    }

    static final class MsSkin {
        String uuid, shortId, name, hash;
        long timestamp;
    }

    static final class MsPage {
        List<MsSkin> skins = new ArrayList<>();
        String nextAfter;
    }

    static MsPage parseMsSkins(String json) {
        MsPage page = new MsPage();
        Map<String, Object> root = Json.obj(Json.parse(json));
        if (root == null) return page;
        List<Object> arr = Json.list(root, "skins");
        if (arr != null) {
            for (Object o : arr) {
                Map<String, Object> m = Json.obj(o);
                if (m == null) continue;
                MsSkin s = new MsSkin();
                s.uuid = Json.str(m, "uuid", "");
                s.shortId = Json.str(m, "shortId", "");
                s.name = Json.str(m, "name");
                s.hash = Json.str(m, "texture", "");
                s.timestamp = Json.num(m, "timestamp", 0);
                if (!s.uuid.isEmpty() && validHash(s.hash)) page.skins.add(s);
            }
        }
        Map<String, Object> next = Json.map(Json.map(root, "pagination"), "next");
        page.nextAfter = Json.str(next, "after");
        return page;
    }

    static String msDetailUrl(String uuid) {
        return "https://api.mineskin.org/v2/skins/" + encode(uuid);
    }

    static final class MsDetail {
        String skinUrl, variant = "classic";
        boolean slim;
    }

    /** The skin's texture URL and arm model from a /v2/skins/{uuid} answer. */
    static MsDetail parseMsDetail(String json) {
        try {
            Map<String, Object> root = Json.obj(Json.parse(json));
            Map<String, Object> skin = Json.map(root, "skin");
            if (skin == null) return null;
            MsDetail d = new MsDetail();
            d.variant = Json.str(skin, "variant", "classic");
            d.slim = "slim".equalsIgnoreCase(d.variant);
            String value = Json.str(Json.map(Json.map(skin, "texture"), "data"), "value");
            if (value == null) return null;
            Map<String, Object> tex = Json.obj(Json.parse(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)));
            Map<String, Object> textures = Json.map(tex, "textures");
            Object skinObj = textures == null ? null : textures.get("SKIN");
            Map<String, Object> skinMap = Json.obj(skinObj);
            if (skinMap == null) return null;
            d.skinUrl = https(Json.str(skinMap, "url"));
            Map<String, Object> meta = Json.map(skinMap, "metadata");
            if (meta != null && "slim".equalsIgnoreCase(Json.str(meta, "model"))) d.slim = true;
            return d.skinUrl == null ? null : d;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ capes (public list)

    static String capeListUrl() {
        return "https://api.mineskin.org/v2/capes";
    }

    static final class Cape {
        String uuid, alias, hash, url;
        boolean supported;
    }

    static List<Cape> parseCapes(String json) {
        List<Cape> out = new ArrayList<>();
        Map<String, Object> root = Json.obj(Json.parse(json));
        List<Object> arr = Json.list(root, "capes");
        if (arr == null) return out;
        for (Object o : arr) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) continue;
            Cape c = new Cape();
            c.uuid = Json.str(m, "uuid", "");
            c.alias = Json.str(m, "alias", "Cape");
            c.hash = Json.str(m, "hash", "");
            c.url = https(Json.str(m, "url"));
            c.supported = Json.bool(m, "supported", true);
            if (c.url != null) out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------------ Mojang player lookup

    static String mojangUserUrl(String name) {
        return "https://api.mojang.com/users/profiles/minecraft/" + encode(name);
    }

    static String mojangProfileUrl(String uuid) {
        return "https://sessionserver.mojang.com/session/minecraft/profile/" + encode(uuid);
    }

    static final class Player {
        String name, uuid, skinUrl, capeUrl;
        boolean slim;
    }

    static Player parsePlayer(String userJson, String profileJson) {
        try {
            Map<String, Object> u = Json.obj(Json.parse(userJson));
            if (u == null) return null;
            String id = Json.str(u, "id"), name = Json.str(u, "name");
            if (id == null || name == null) return null;
            Map<String, Object> p = Json.obj(Json.parse(profileJson));
            if (p == null) return null;
            Player pl = new Player();
            pl.name = name;
            pl.uuid = id;
            List<Object> props = Json.list(p, "properties");
            if (props != null) {
                for (Object po : props) {
                    Map<String, Object> pm = Json.obj(po);
                    if (pm == null || !"textures".equals(Json.str(pm, "name"))) continue;
                    String value = Json.str(pm, "value");
                    if (value == null) continue;
                    Map<String, Object> tex = Json.obj(Json.parse(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)));
                    Map<String, Object> textures = Json.map(tex, "textures");
                    if (textures == null) continue;
                    Map<String, Object> skin = Json.obj(textures.get("SKIN"));
                    if (skin != null) {
                        pl.skinUrl = https(Json.str(skin, "url"));
                        Map<String, Object> meta = Json.map(skin, "metadata");
                        if (meta != null && "slim".equalsIgnoreCase(Json.str(meta, "model"))) pl.slim = true;
                    }
                    Map<String, Object> cape = Json.obj(textures.get("CAPE"));
                    if (cape != null) pl.capeUrl = https(Json.str(cape, "url"));
                }
            }
            return pl.skinUrl == null ? null : pl;
        } catch (Exception e) {
            return null;
        }
    }
}
