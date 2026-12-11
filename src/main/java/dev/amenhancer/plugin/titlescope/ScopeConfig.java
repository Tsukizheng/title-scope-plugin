package dev.amenhancer.plugin.titlescope;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Immutable configuration for song title correction scope and album-page optimization.
 */
public final class ScopeConfig {
    private static final String FILE_NAME = "config.json";

    public final boolean allowJapanese;
    public final boolean allowKorean;
    public final boolean allowChinese;
    public final boolean allowOtherNonLatin;
    public final boolean romajiOnly;
    public final boolean filterCachedAliases;
    public final boolean optimizeAlbumPage;
    public final boolean optimizeLibrarySongs;

    public ScopeConfig(
            boolean allowJapanese,
            boolean allowKorean,
            boolean allowChinese,
            boolean allowOtherNonLatin,
            boolean romajiOnly,
            boolean filterCachedAliases,
            boolean optimizeAlbumPage,
            boolean optimizeLibrarySongs
    ) {
        this.allowJapanese = allowJapanese;
        this.allowKorean = allowKorean;
        this.allowChinese = allowChinese;
        this.allowOtherNonLatin = allowOtherNonLatin;
        this.romajiOnly = romajiOnly;
        this.filterCachedAliases = filterCachedAliases;
        this.optimizeAlbumPage = optimizeAlbumPage;
        this.optimizeLibrarySongs = optimizeLibrarySongs;
    }

    public static ScopeConfig defaults() {
        return new ScopeConfig(true, false, false, false, true, true, true, true);
    }

    public ScopeConfig withAllowJapanese(boolean value) {
        return new ScopeConfig(value, allowKorean, allowChinese, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs);
    }

    public ScopeConfig withAllowKorean(boolean value) {
        return new ScopeConfig(allowJapanese, value, allowChinese, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs);
    }

    public ScopeConfig withAllowChinese(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, value, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs);
    }

    public ScopeConfig withAllowOtherNonLatin(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, value, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs);
    }

    public ScopeConfig withRomajiOnly(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowOtherNonLatin, value, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs);
    }

    public ScopeConfig withFilterCachedAliases(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowOtherNonLatin, romajiOnly, value, optimizeAlbumPage, optimizeLibrarySongs);
    }

    public ScopeConfig withOptimizeAlbumPage(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowOtherNonLatin, romajiOnly, filterCachedAliases, value, optimizeLibrarySongs);
    }

    public ScopeConfig withOptimizeLibrarySongs(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, value);
    }

    /**
     * Checks whether a catalog language tag (e.g. "ja-JP", "ko-KR", "zh-Hans-CN") is allowed.
     */
    public boolean isLanguageAllowed(String rawLanguage) {
        if (rawLanguage == null) {
            return false;
        }
        String norm = rawLanguage.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return false;
        }
        if (norm.equals("ja") || norm.startsWith("ja-")) {
            return allowJapanese;
        }
        if (norm.equals("ko") || norm.startsWith("ko-")) {
            return allowKorean;
        }
        if (norm.equals("zh") || norm.startsWith("zh-")) {
            return allowChinese;
        }
        return allowOtherNonLatin;
    }

    /**
     * Checks whether the current account title should trigger original-region correction.
     * When {@link #romajiOnly} is true, titles that already contain CJK/Kana/Hangul characters
     * are skipped so only romanized/Latin titles are corrected.
     */
    public boolean shouldCorrectTitle(String title) {
        if (!romajiOnly) {
            return true;
        }
        if (title == null || title.trim().isEmpty()) {
            return false;
        }
        return !containsCjkKanaOrHangul(title);
    }

    /**
     * Checks whether an already-resolved or cached alias is allowed to be displayed.
     */
    public boolean isAliasAllowed(String language, String title, String artist) {
        if (language != null && !language.trim().isEmpty()) {
            return isLanguageAllowed(language);
        }
        String combined = ((title == null ? "" : title) + " " + (artist == null ? "" : artist)).trim();
        if (combined.isEmpty()) {
            return false;
        }
        if (containsHangul(combined)) {
            return allowKorean;
        }
        if (containsKana(combined)) {
            return allowJapanese;
        }
        if (containsHan(combined)) {
            return allowJapanese || allowChinese;
        }
        return allowOtherNonLatin;
    }

    public static boolean containsCjkKanaOrHangul(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isKanaChar(c) || isHanChar(c) || isHangulChar(c)) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsKana(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (isKanaChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsHangul(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (isHangulChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsHan(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (isHanChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isKanaChar(char c) {
        return (c >= '\u3040' && c <= '\u30ff') || (c >= '\uff65' && c <= '\uff9f');
    }

    private static boolean isHanChar(char c) {
        return (c >= '\u3400' && c <= '\u4dbf') || (c >= '\u4e00' && c <= '\u9fff');
    }

    private static boolean isHangulChar(char c) {
        return (c >= '\uac00' && c <= '\ud7af')
                || (c >= '\u1100' && c <= '\u11ff')
                || (c >= '\u3130' && c <= '\u318f');
    }

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("allowJapanese", allowJapanese);
            json.put("allowKorean", allowKorean);
            json.put("allowChinese", allowChinese);
            json.put("allowOtherNonLatin", allowOtherNonLatin);
            json.put("romajiOnly", romajiOnly);
            json.put("filterCachedAliases", filterCachedAliases);
            json.put("optimizeAlbumPage", optimizeAlbumPage);
            json.put("optimizeLibrarySongs", optimizeLibrarySongs);
        } catch (Exception ignored) {
        }
        return json;
    }

    public static ScopeConfig fromJson(JSONObject json) {
        ScopeConfig def = defaults();
        if (json == null) {
            return def;
        }
        return new ScopeConfig(
                json.optBoolean("allowJapanese", def.allowJapanese),
                json.optBoolean("allowKorean", def.allowKorean),
                json.optBoolean("allowChinese", def.allowChinese),
                json.optBoolean("allowOtherNonLatin", def.allowOtherNonLatin),
                json.optBoolean("romajiOnly", def.romajiOnly),
                json.optBoolean("filterCachedAliases", def.filterCachedAliases),
                json.optBoolean("optimizeAlbumPage", def.optimizeAlbumPage),
                json.optBoolean("optimizeLibrarySongs", def.optimizeLibrarySongs)
        );
    }

    public static synchronized ScopeConfig load(File dataDir) {
        if (dataDir == null) {
            return defaults();
        }
        File file = new File(dataDir, FILE_NAME);
        if (!file.isFile()) {
            return defaults();
        }
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            return fromJson(new JSONObject(text));
        } catch (Throwable ignored) {
            return defaults();
        }
    }

    public static synchronized void save(File dataDir, ScopeConfig config) throws IOException {
        if (dataDir == null || config == null) {
            return;
        }
        if (!dataDir.isDirectory() && !dataDir.mkdirs()) {
            throw new IOException("Unable to create plugin data directory: " + dataDir);
        }
        File target = new File(dataDir, FILE_NAME);
        File temp = new File(dataDir, FILE_NAME + ".tmp");
        String serialized;
        try {
            serialized = config.toJson().toString(2);
        } catch (org.json.JSONException e) {
            serialized = config.toJson().toString();
        }
        byte[] bytes = serialized.getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        if (target.exists() && !target.delete()) {
            // Fall through to renameTo on platforms that support overwrite.
        }
        if (!temp.renameTo(target)) {
            throw new IOException("Unable to persist config to " + target);
        }
    }
}
