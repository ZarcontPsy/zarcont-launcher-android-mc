package dev.horizonlab.horizon;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Modrinth's public API v2 (no key): resource packs and shader packs made for 26.4.1. */
final class Modrinth {
    static final String API = "https://api.modrinth.com/v2";
    static final int PAGE = 20;
    /** Preferred game versions, best first. */
    static final String[] GAMES = {"26.4.1", "26.4", "26.3"};
    private static final String[] SHADER_LOADERS = {"iris", "optifine", "canvas"};

    private Modrinth() {}

    static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    static String searchUrl(String projectType, String query, String order, int offset, int limit) {
        String facets = "[[\"project_type:" + projectType + "\"],[\"versions:26.4.1\"]]";
        String index;
        if ("downloads".equals(order)) index = "downloads";
        else if ("newest".equals(order)) index = "newest";
        else if ("updated".equals(order)) index = "updated";
        else index = "relevance";
        StringBuilder u = new StringBuilder(API).append("/search?facets=").append(encode(facets))
                .append("&index=").append(index).append("&offset=").append(Math.max(0, offset))
                .append("&limit=").append(Math.max(1, Math.min(100, limit)));
        if (query != null && !query.trim().isEmpty()) u.append("&query=").append(encode(query.trim()));
        return u.toString();
    }

    static String versionsUrl(String projectId) {
        return API + "/project/" + encode(projectId) + "/version";
    }

    static final class Hit {
        String projectId, slug, title, description, author, iconUrl, projectType, dateModified;
        long downloads, follows;
        List<String> categories = new ArrayList<>();
    }

    static final class HitPage {
        List<Hit> hits = new ArrayList<>();
        long total;
    }

    static HitPage parseSearch(String json) {
        HitPage page = new HitPage();
        Map<String, Object> root = Json.obj(Json.parse(json));
        if (root == null) return page;
        page.total = Json.num(root, "total_hits", 0);
        List<Object> hits = Json.list(root, "hits");
        if (hits == null) return page;
        for (Object ho : hits) {
            Map<String, Object> hm = Json.obj(ho);
            if (hm == null) continue;
            Hit h = new Hit();
            h.projectId = Json.str(hm, "project_id", "");
            h.slug = Json.str(hm, "slug", "");
            h.title = Json.str(hm, "title", h.slug);
            h.description = Json.str(hm, "description", "");
            h.author = Json.str(hm, "author", "");
            h.iconUrl = Json.str(hm, "icon_url");
            h.projectType = Json.str(hm, "project_type", "");
            h.dateModified = Json.str(hm, "date_modified", "");
            h.downloads = Json.num(hm, "downloads", 0);
            h.follows = Json.num(hm, "follows", 0);
            h.categories = Json.strings(hm, "display_categories");
            if (h.categories.isEmpty()) h.categories = Json.strings(hm, "categories");
            if (!h.projectId.isEmpty()) page.hits.add(h);
        }
        return page;
    }

    static final class File {
        String url, filename, sha512, sha1;
        long size;
        boolean primary;
    }

    static final class Version {
        String id, projectId, name, versionNumber, versionType, datePublished;
        List<String> gameVersions = new ArrayList<>(), loaders = new ArrayList<>();
        List<File> files = new ArrayList<>();

        File primaryFile() {
            for (File f : files) if (f.primary) return f;
            return files.isEmpty() ? null : files.get(0);
        }
    }

    static List<Version> parseVersions(String json) {
        List<Version> out = new ArrayList<>();
        List<Object> arr = Json.arr(Json.parse(json));
        if (arr == null) return out;
        for (Object vo : arr) {
            Map<String, Object> vm = Json.obj(vo);
            if (vm == null) continue;
            Version v = new Version();
            v.id = Json.str(vm, "id", "");
            v.projectId = Json.str(vm, "project_id", "");
            v.name = Json.str(vm, "name", "");
            v.versionNumber = Json.str(vm, "version_number", v.name);
            v.versionType = Json.str(vm, "version_type", "release");
            v.datePublished = Json.str(vm, "date_published", "");
            v.gameVersions = Json.strings(vm, "game_versions");
            v.loaders = Json.strings(vm, "loaders");
            List<Object> files = Json.list(vm, "files");
            if (files != null) {
                for (Object fo : files) {
                    Map<String, Object> fm = Json.obj(fo);
                    if (fm == null) continue;
                    File f = new File();
                    f.url = Json.str(fm, "url", "");
                    f.filename = Json.str(fm, "filename", "");
                    f.size = Json.num(fm, "size", 0);
                    f.primary = Json.bool(fm, "primary", false);
                    Map<String, Object> hashes = Json.map(fm, "hashes");
                    f.sha512 = Json.str(hashes, "sha512");
                    f.sha1 = Json.str(hashes, "sha1");
                    v.files.add(f);
                }
            }
            if (!v.id.isEmpty()) out.add(v);
        }
        return out;
    }

    private static int gameRank(Version v, String kind) {
        if ("shader".equals(kind) && !v.loaders.isEmpty()) {
            boolean loader = false;
            for (String l : v.loaders) for (String ok : SHADER_LOADERS) if (ok.equals(l)) loader = true;
            if (!loader) return -1;
        }
        int best = -1;
        for (int i = 0; i < GAMES.length; i++) {
            if (v.gameVersions.contains(GAMES[i]) && (best < 0 || i < best)) best = i;
        }
        return best;
    }

    /**
     * The version to install: the best game version match (26.4.1, then 26.4, then 26.3), release
     * before beta/alpha, newest first. Null when none fits.
     */
    static Version pickVersion(List<Version> versions, String kind) {
        Version best = null;
        int bestGame = 99, bestType = 99;
        String bestDate = "";
        for (Version v : versions) {
            if (v.primaryFile() == null || v.primaryFile().url == null) continue;
            int game = gameRank(v, kind);
            if (game < 0) continue;
            int type = "release".equals(v.versionType) ? 0 : "beta".equals(v.versionType) ? 1 : 2;
            String date = v.datePublished == null ? "" : v.datePublished;
            boolean better;
            if (best == null) better = true;
            else if (game != bestGame) better = game < bestGame;
            else if (type != bestType) better = type < bestType;
            else better = date.compareTo(bestDate) > 0;
            if (better) {
                best = v;
                bestGame = game;
                bestType = type;
                bestDate = date;
            }
        }
        return best;
    }

    static boolean allowedCdnUrl(String url) {
        if (url == null) return false;
        boolean host = url.startsWith("https://cdn.modrinth.com/data/") || url.startsWith("https://cdn-raw.modrinth.com/data/");
        return host && !url.contains("..") && !url.contains(" ");
    }

    static boolean allowedIconUrl(String url) {
        if (url == null) return false;
        boolean host = url.startsWith("https://cdn.modrinth.com/") || url.startsWith("https://cdn-raw.modrinth.com/");
        return host && !url.contains("..") && !url.contains(" ");
    }
}
