package dev.amenhancer.plugin.titlescope;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable configuration for song title correction scope and album-page optimization.
 */
public final class ScopeConfig {
    private static final String FILE_NAME = "config.json";

    public final boolean allowJapanese;
    public final boolean allowKorean;
    public final boolean allowChinese;
    public final boolean allowEnglish;
    public final boolean allowOtherNonLatin;
    public final boolean romajiOnly;
    public final boolean filterCachedAliases;
    public final boolean optimizeAlbumPage;
    public final boolean optimizeLibrarySongs;
    public final boolean optimizeLibrarySearch;
    public final boolean optimizeArtistSorting;
    public final boolean restoreJapaneseHanTitles;

    private static final Set<String> WESTERN_ISRC_COUNTRIES;
    private static final String[] CJK_OR_ASIAN_GENRE_MARKERS = new String[]{
            "j-pop", "k-pop", "c-pop", "mandopop", "cantopop",
            "japanese", "korean", "chinese", "hong kong", "taiwan",
            "anime", "enka", "kayokyoku", "thai", "bollywood", "indian",
            "arabic", "russian",
            "日本", "日语", "日語", "韩国", "韓國", "韩语", "韓語",
            "国语", "國語", "华语", "華語", "粤语", "粵語", "中文",
            "中国", "中國", "台湾", "台灣", "香港", "亚洲", "亞洲",
            "演歌", "歌谣", "歌謠",
            "动漫", "動漫", "动画", "動畫"
    };

    static {
        WESTERN_ISRC_COUNTRIES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                "US", "GB", "UK", "CA", "AU", "NZ", "IE", "QM", "QZ", "GX", "BX",
                "SE", "NO", "DK", "FI", "IS", "NL", "BE", "DE", "AT", "CH", "FR",
                "ES", "PT", "IT", "PL", "CZ", "HU", "RO", "HR", "SK", "SI", "EE",
                "LV", "LT", "LU", "MT", "CY", "MX", "BR", "AR", "CL", "CO", "ZA",
                "JM", "BB", "TT", "PR"
        )));
    }

    public ScopeConfig(
            boolean allowJapanese,
            boolean allowKorean,
            boolean allowChinese,
            boolean allowEnglish,
            boolean allowOtherNonLatin,
            boolean romajiOnly,
            boolean filterCachedAliases,
            boolean optimizeAlbumPage,
            boolean optimizeLibrarySongs
    ) {
        this(
                allowJapanese,
                allowKorean,
                allowChinese,
                allowEnglish,
                allowOtherNonLatin,
                romajiOnly,
                filterCachedAliases,
                optimizeAlbumPage,
                optimizeLibrarySongs,
                true,
                true,
                true
        );
    }

    public ScopeConfig(
            boolean allowJapanese,
            boolean allowKorean,
            boolean allowChinese,
            boolean allowEnglish,
            boolean allowOtherNonLatin,
            boolean romajiOnly,
            boolean filterCachedAliases,
            boolean optimizeAlbumPage,
            boolean optimizeLibrarySongs,
            boolean optimizeLibrarySearch
    ) {
        this(
                allowJapanese,
                allowKorean,
                allowChinese,
                allowEnglish,
                allowOtherNonLatin,
                romajiOnly,
                filterCachedAliases,
                optimizeAlbumPage,
                optimizeLibrarySongs,
                optimizeLibrarySearch,
                true,
                true
        );
    }

    public ScopeConfig(
            boolean allowJapanese,
            boolean allowKorean,
            boolean allowChinese,
            boolean allowEnglish,
            boolean allowOtherNonLatin,
            boolean romajiOnly,
            boolean filterCachedAliases,
            boolean optimizeAlbumPage,
            boolean optimizeLibrarySongs,
            boolean optimizeLibrarySearch,
            boolean optimizeArtistSorting
    ) {
        this(
                allowJapanese,
                allowKorean,
                allowChinese,
                allowEnglish,
                allowOtherNonLatin,
                romajiOnly,
                filterCachedAliases,
                optimizeAlbumPage,
                optimizeLibrarySongs,
                optimizeLibrarySearch,
                optimizeArtistSorting,
                true
        );
    }

    public ScopeConfig(
            boolean allowJapanese,
            boolean allowKorean,
            boolean allowChinese,
            boolean allowEnglish,
            boolean allowOtherNonLatin,
            boolean romajiOnly,
            boolean filterCachedAliases,
            boolean optimizeAlbumPage,
            boolean optimizeLibrarySongs,
            boolean optimizeLibrarySearch,
            boolean optimizeArtistSorting,
            boolean restoreJapaneseHanTitles
    ) {
        this.allowJapanese = allowJapanese;
        this.allowKorean = allowKorean;
        this.allowChinese = allowChinese;
        this.allowEnglish = allowEnglish;
        this.allowOtherNonLatin = allowOtherNonLatin;
        this.romajiOnly = romajiOnly;
        this.filterCachedAliases = filterCachedAliases;
        this.optimizeAlbumPage = optimizeAlbumPage;
        this.optimizeLibrarySongs = optimizeLibrarySongs;
        this.optimizeLibrarySearch = optimizeLibrarySearch;
        this.optimizeArtistSorting = optimizeArtistSorting;
        this.restoreJapaneseHanTitles = restoreJapaneseHanTitles;
    }

    public static ScopeConfig defaults() {
        return new ScopeConfig(true, false, false, true, false, true, true, true, true, true, true, true);
    }

    public ScopeConfig withAllowJapanese(boolean value) {
        return new ScopeConfig(value, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withAllowKorean(boolean value) {
        return new ScopeConfig(allowJapanese, value, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withAllowChinese(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, value, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withAllowEnglish(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, value, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withAllowOtherNonLatin(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, value, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withRomajiOnly(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, value, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withFilterCachedAliases(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, value, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withOptimizeAlbumPage(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, value, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withOptimizeLibrarySongs(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, value, optimizeLibrarySearch, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withOptimizeLibrarySearch(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, value, optimizeArtistSorting, restoreJapaneseHanTitles);
    }

    public ScopeConfig withOptimizeArtistSorting(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, value, restoreJapaneseHanTitles);
    }

    public ScopeConfig withRestoreJapaneseHanTitles(boolean value) {
        return new ScopeConfig(allowJapanese, allowKorean, allowChinese, allowEnglish, allowOtherNonLatin, romajiOnly, filterCachedAliases, optimizeAlbumPage, optimizeLibrarySongs, optimizeLibrarySearch, optimizeArtistSorting, value);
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
        if (norm.equals("en") || norm.startsWith("en-")) {
            return allowEnglish;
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
        if (containsLatinLetter(combined) && !containsNonLatinLetter(combined)) {
            return allowEnglish;
        }
        return allowOtherNonLatin;
    }

    public static boolean isEnglishLanguage(String rawLanguage) {
        if (rawLanguage == null) {
            return false;
        }
        String norm = rawLanguage.trim().toLowerCase(Locale.ROOT);
        return norm.equals("en") || norm.startsWith("en-");
    }

    public static boolean isJapaneseLanguage(String rawLanguage) {
        if (rawLanguage == null) {
            return false;
        }
        String norm = rawLanguage.trim().toLowerCase(Locale.ROOT);
        return norm.equals("ja") || norm.startsWith("ja-");
    }

    public static boolean isJapaneseIsrc(String isrc) {
        if (isrc == null) {
            return false;
        }
        String trimmed = isrc.trim();
        return trimmed.length() >= 2 && trimmed.substring(0, 2).equalsIgnoreCase("JP");
    }

    public static boolean isJapaneseGenre(String genre) {
        if (genre == null) {
            return false;
        }
        String norm = genre.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return false;
        }
        return containsAnyMarker(norm, "j-pop", "japanese", "日本", "日语", "日語", "anime", "动漫", "動漫", "enka", "演歌", "kayokyoku");
    }

    public static boolean isChineseOrKoreanGenre(String genre) {
        if (genre == null) {
            return false;
        }
        String norm = genre.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return false;
        }
        return containsAnyMarker(
                norm,
                "k-pop", "korean", "韩国", "韓國", "韩语", "韓語",
                "mandopop", "cantopop", "c-pop", "chinese",
                "国语", "國語", "华语", "華語", "粤语", "粵語",
                "中文", "香港", "台湾", "台灣", "中国", "中國",
                "hong kong", "taiwan"
        );
    }

    public static boolean containsLatinLetter(String text) {
        if (text == null) {
            return false;
        }
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            if (Character.isLetter(cp) && Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean containsNonLatinLetter(String text) {
        if (text == null) {
            return false;
        }
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            if (Character.isLetter(cp) && Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean containsForeignNameMiddot(String text) {
        if (text == null) {
            return false;
        }
        return text.indexOf('\u00b7') >= 0 || text.indexOf('\u2022') >= 0 || text.indexOf('\u30fb') >= 0;
    }

    public static boolean isWesternIsrc(String isrc) {
        if (isrc == null) {
            return false;
        }
        String trimmed = isrc.trim();
        if (trimmed.length() < 2) {
            return false;
        }
        String country = trimmed.substring(0, 2).toUpperCase(Locale.ROOT);
        return WESTERN_ISRC_COUNTRIES.contains(country);
    }

    public static boolean isCjkOrAsianGenre(String genre) {
        if (genre == null) {
            return false;
        }
        String norm = genre.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return false;
        }
        for (String marker : CJK_OR_ASIAN_GENRE_MARKERS) {
            if (norm.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isWesternRestorationAlias(
            String aliasTitle,
            String aliasArtist,
            String localizedTitle,
            String localizedArtist
    ) {
        if (containsKana(localizedTitle) || containsHangul(localizedTitle)
                || containsKana(localizedArtist) || containsHangul(localizedArtist)) {
            return false;
        }
        boolean artistRestored = containsHan(localizedArtist)
                && aliasArtist != null && !aliasArtist.trim().isEmpty()
                && !containsCjkKanaOrHangul(aliasArtist)
                && containsLatinLetter(aliasArtist);
        boolean titleRestored = containsHan(localizedTitle)
                && aliasTitle != null && !aliasTitle.trim().isEmpty()
                && !containsCjkKanaOrHangul(aliasTitle)
                && containsLatinLetter(aliasTitle);
        return artistRestored || titleRestored;
    }

    /**
     * Detects Apple Music international-ID {@code ja-JP} responses that fall back to a
     * pure-Latin English title (e.g. {@code "Princess Mononoke (Original Soundtrack)"})
     * when replacing a Han-only localized title (e.g. {@code "幽灵公主动画电影原声带"}).
     */
    public static boolean isSuspiciousJapaneseLatinFallback(
            String language,
            String aliasTitle,
            String rawLocalizedTitle
    ) {
        if (!isJapaneseLanguage(language)) {
            return false;
        }
        if (rawLocalizedTitle == null || rawLocalizedTitle.trim().isEmpty()) {
            return false;
        }
        if (!containsHan(rawLocalizedTitle) || containsKana(rawLocalizedTitle)) {
            return false;
        }
        if (aliasTitle == null || aliasTitle.trim().isEmpty()) {
            return false;
        }
        return containsLatinLetter(aliasTitle) && !containsCjkKanaOrHangul(aliasTitle);
    }

    /**
     * Detects an {@code en-US} / English alias conflicting with a known non-English original
     * region language (e.g. an old cached {@code en-US} album alias for a confirmed {@code ja-JP}
     * artist such as Joe Hisaishi / 久石譲).
     */
    public static boolean isConflictingEnglishAliasForKnownLanguage(
            String aliasLanguage,
            String knownNonEnglishLanguage
    ) {
        if (!isEnglishLanguage(aliasLanguage)) {
            return false;
        }
        if (knownNonEnglishLanguage == null || knownNonEnglishLanguage.trim().isEmpty()) {
            return false;
        }
        return !isEnglishLanguage(knownNonEnglishLanguage);
    }

    /**
     * Accepts {@code ja-JP} song aliases where the localized artist is pure Latin (e.g.
     * {@code "ZUTOMAYO"}), the candidate artist contains Japanese Kana/Han (e.g.
     * {@code "ずっと真夜中でいいのに。"}), and the song title matches after ignoring case and
     * punctuation (e.g. {@code "Milabo"} -> {@code "MILABO"}, {@code "Dear. Mr\"F\""} ->
     * {@code "Dear Mr「F」"}).
     */
    public static boolean isConfidentJapaneseArtistRestoreAlias(
            String aliasTitle,
            String aliasArtist,
            String localizedTitle,
            String localizedArtist
    ) {
        if (aliasArtist == null || localizedArtist == null || aliasTitle == null || localizedTitle == null) {
            return false;
        }
        if (containsHangul(aliasArtist) || containsHangul(aliasTitle)) {
            return false;
        }
        if (containsCjkKanaOrHangul(localizedArtist) || !containsLatinLetter(localizedArtist)) {
            return false;
        }
        if (!containsKana(aliasArtist) && !containsHan(aliasArtist)) {
            return false;
        }
        String normAlias = normalizeAsciiAlphaNum(aliasTitle);
        String normLoc = normalizeAsciiAlphaNum(localizedTitle);
        if (normAlias.isEmpty() || normLoc.isEmpty()) {
            return false;
        }
        return normAlias.equals(normLoc);
    }

    private static String normalizeAsciiAlphaNum(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            } else if (c >= 'A' && c <= 'Z') {
                sb.append((char) (c + ('a' - 'A')));
            }
        }
        return sb.toString();
    }

    public static boolean isConfidentEnglishSongAlias(
            String aliasTitle,
            String aliasArtist,
            String aliasAlbum,
            String localizedTitle,
            String localizedArtist
    ) {
        if (containsKana(localizedTitle) || containsHangul(localizedTitle)
                || containsKana(localizedArtist) || containsHangul(localizedArtist)) {
            return false;
        }
        if (isWesternRestorationAlias(aliasTitle, aliasArtist, localizedTitle, localizedArtist)) {
            return true;
        }
        if (!containsCjkKanaOrHangul(localizedTitle)
                && !containsCjkKanaOrHangul(localizedArtist)
                && aliasTitle != null && !aliasTitle.trim().isEmpty()
                && !containsCjkKanaOrHangul(aliasTitle)
                && (aliasArtist == null || aliasArtist.trim().isEmpty() || !containsCjkKanaOrHangul(aliasArtist))) {
            return isCompatibleEnglishText(aliasTitle, localizedTitle)
                    && isCompatibleEnglishArtist(aliasArtist, localizedArtist);
        }
        return false;
    }

    private static boolean isCompatibleEnglishText(String a, String b) {
        String na = normalizeEnglishComparable(a);
        String nb = normalizeEnglishComparable(b);
        return !na.isEmpty() && !nb.isEmpty() && (na.equals(nb) || na.startsWith(nb) || nb.startsWith(na));
    }

    private static boolean isCompatibleEnglishArtist(String a, String b) {
        if (a == null || a.trim().isEmpty() || b == null || b.trim().isEmpty()) {
            return true;
        }
        String na = normalizeEnglishComparable(a);
        String nb = normalizeEnglishComparable(b);
        if (na.isEmpty() || nb.isEmpty()) {
            return true;
        }
        return na.equals(nb)
                || na.startsWith(nb)
                || nb.startsWith(na)
                || (Math.min(na.length(), nb.length()) >= 3 && (na.contains(nb) || nb.contains(na)));
    }

    private static String normalizeEnglishComparable(String value) {
        if (value == null) {
            return "";
        }
        String lower = value.trim().toLowerCase(Locale.ROOT).replace('$', 's');
        StringBuilder sb = new StringBuilder(lower.length());
        int i = 0;
        while (i < lower.length()) {
            int cp = lower.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    public boolean shouldProbeEnglishCandidate(
            String title,
            String artist,
            String genre,
            boolean isAlbumWesternCandidate
    ) {
        if (!allowEnglish) {
            return false;
        }
        if (containsKana(title) || containsHangul(title)
                || containsKana(artist) || containsHangul(artist)) {
            return false;
        }
        if (isCjkOrAsianGenre(genre)) {
            return false;
        }
        if (isAlbumWesternCandidate) {
            return true;
        }
        if (artist != null && !artist.trim().isEmpty()) {
            if (containsHan(artist)
                    && (containsForeignNameMiddot(artist) || artist.contains("乐队") || artist.contains("樂隊"))) {
                return true;
            }
            if (containsLatinLetter(artist) && !containsCjkKanaOrHangul(artist)) {
                return true;
            }
        }
        return genre != null && !genre.trim().isEmpty();
    }

    /**
     * Checks whether a Han-only (no Kana) title should bypass {@link #romajiOnly} so
     * Chinese-localized Japanese track titles (e.g. "停表错觉", "那个夏天") can proceed
     * to AM++'s catalog identity lookup and be restored when confirmed as Japanese
     * (by {@code JP} ISRC or Japanese catalog genre), across playlists, playback,
     * search, home, library, artist, and album pages.
     */
    public boolean shouldProbeJapaneseHanCandidate(
            String title,
            String artist,
            String genre,
            boolean isJapaneseContext
    ) {
        if (!allowJapanese || !restoreJapaneseHanTitles) {
            return false;
        }
        if (containsHangul(title) || containsHangul(artist)) {
            return false;
        }
        if (!containsHan(title) || containsKana(title)) {
            return false;
        }
        if (isJapaneseContext || containsKana(artist) || isJapaneseGenre(genre)) {
            return true;
        }
        return !isChineseOrKoreanGenre(genre);
    }

    public String inferOriginalLanguage(Collection<String> genres, Collection<String> isrcs) {
        boolean anyAsianGenre = false;
        if (genres != null) {
            for (String g : genres) {
                if (g == null || g.trim().isEmpty()) {
                    continue;
                }
                String norm = g.trim().toLowerCase(Locale.ROOT);
                if (containsAnyMarker(norm, "j-pop", "japanese", "日本", "日语", "日語", "anime", "动漫", "動漫", "enka", "演歌", "kayokyoku")) {
                    return allowJapanese ? "ja-JP" : null;
                }
                if (containsAnyMarker(norm, "k-pop", "korean", "韩国", "韓國", "韩语", "韓語")) {
                    return allowKorean ? "ko-KR" : null;
                }
                if (containsAnyMarker(norm, "mandopop", "cantopop", "c-pop", "chinese", "国语", "國語", "华语", "華語", "粤语", "粵語", "中文", "香港", "台湾", "台灣", "中国", "中國", "hong kong", "taiwan")) {
                    return allowChinese ? "zh-Hans-CN" : null;
                }
                if (isCjkOrAsianGenre(g)) {
                    anyAsianGenre = true;
                }
            }
        }
        if (anyAsianGenre) {
            return null;
        }
        if (isrcs != null) {
            for (String raw : isrcs) {
                if (raw == null) {
                    continue;
                }
                String trimmed = raw.trim();
                if (trimmed.length() < 2) {
                    continue;
                }
                String country = trimmed.substring(0, 2).toUpperCase(Locale.ROOT);
                if ("JP".equals(country)) {
                    return allowJapanese ? "ja-JP" : null;
                }
                if ("KR".equals(country)) {
                    return allowKorean ? "ko-KR" : null;
                }
                if ("CN".equals(country) || "HK".equals(country) || "MO".equals(country) || "TW".equals(country)) {
                    return allowChinese ? "zh-Hans-CN" : null;
                }
                if (isWesternIsrc(trimmed)) {
                    return allowEnglish ? "en-US" : null;
                }
            }
        }
        return null;
    }

    /**
     * Infers an allowed original-region catalog language for a standalone album (e.g. in
     * Recently Added or "You Might Also Like") where track ISRCs are unavailable.
     *
     * <p>Conservative for English: only returns {@code "en-US"} when the album carries no
     * CJK/Asian genre and clearly looks like a Chinese-localized Western artist/title, so
     * generic {@code Pop}/{@code Rock} albums are never blindly queried in {@code jp}.</p>
     */
    public String inferAlbumOriginalLanguage(Collection<String> genres, String title, String artist) {
        String byGenre = inferOriginalLanguage(genres, null);
        if (byGenre != null) {
            return byGenre;
        }
        if (allowJapanese
                && !containsHangul(title)
                && !containsHangul(artist)
                && (containsKana(title) || containsKana(artist))) {
            return "ja-JP";
        }
        if (genres != null) {
            for (String g : genres) {
                if (isCjkOrAsianGenre(g)) {
                    return null;
                }
            }
        }
        if (!allowEnglish) {
            return null;
        }
        if (containsKana(title) || containsHangul(title)
                || containsKana(artist) || containsHangul(artist)) {
            return null;
        }
        boolean chineseWesternArtist = artist != null && !artist.trim().isEmpty()
                && containsHan(artist)
                && (containsForeignNameMiddot(artist) || artist.contains("乐队") || artist.contains("樂隊"));
        boolean chineseTitleLatinArtist = containsHan(title)
                && artist != null && !artist.trim().isEmpty()
                && containsLatinLetter(artist)
                && !containsCjkKanaOrHangul(artist);
        if (chineseWesternArtist || chineseTitleLatinArtist) {
            return "en-US";
        }
        return null;
    }

    private static boolean containsAnyMarker(String normalized, String... markers) {
        for (String marker : markers) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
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
            json.put("allowEnglish", allowEnglish);
            json.put("allowOtherNonLatin", allowOtherNonLatin);
            json.put("romajiOnly", romajiOnly);
            json.put("filterCachedAliases", filterCachedAliases);
            json.put("optimizeAlbumPage", optimizeAlbumPage);
            json.put("optimizeLibrarySongs", optimizeLibrarySongs);
            json.put("optimizeLibrarySearch", optimizeLibrarySearch);
            json.put("optimizeArtistSorting", optimizeArtistSorting);
            json.put("restoreJapaneseHanTitles", restoreJapaneseHanTitles);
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
                json.optBoolean("allowEnglish", def.allowEnglish),
                json.optBoolean("allowOtherNonLatin", def.allowOtherNonLatin),
                json.optBoolean("romajiOnly", def.romajiOnly),
                json.optBoolean("filterCachedAliases", def.filterCachedAliases),
                json.optBoolean("optimizeAlbumPage", def.optimizeAlbumPage),
                json.optBoolean("optimizeLibrarySongs", def.optimizeLibrarySongs),
                json.optBoolean("optimizeLibrarySearch", def.optimizeLibrarySearch),
                json.optBoolean("optimizeArtistSorting", def.optimizeArtistSorting),
                json.optBoolean("restoreJapaneseHanTitles", def.restoreJapaneseHanTitles)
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
