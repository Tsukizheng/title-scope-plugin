package dev.amenhancer.plugin.titlescope;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Persistent bidirectional index mapping pre-correction (localized/romanized) library metadata
 * to corrected original-region metadata so searching the library by corrected titles, artists,
 * or albums can query the native Apple Music media library and merge matching entities.
 */
final class LibrarySearchIndex {
    private static final String FILE_NAME = "search_index.tsv";
    private static final int MAX_ENTRIES = 8_000;
    private static final long SAVE_DEBOUNCE_MS = 1_500L;

    static final class Entry {
        final String mediaId;
        final String rawTitle;
        final String rawArtist;
        final String rawAlbum;
        final String aliasTitle;
        final String aliasArtist;
        final String aliasAlbum;

        final String normRawTitle;
        final String normRawArtist;
        final String normRawAlbum;
        final String normAliasTitle;
        final String normAliasArtist;
        final String normAliasAlbum;

        Entry(
                String mediaId,
                String rawTitle,
                String rawArtist,
                String rawAlbum,
                String aliasTitle,
                String aliasArtist,
                String aliasAlbum
        ) {
            this.mediaId = sanitizeField(mediaId);
            this.rawTitle = sanitizeField(rawTitle);
            this.rawArtist = sanitizeField(rawArtist);
            this.rawAlbum = sanitizeField(rawAlbum);
            this.aliasTitle = sanitizeField(aliasTitle);
            this.aliasArtist = sanitizeField(aliasArtist);
            this.aliasAlbum = sanitizeField(aliasAlbum);

            this.normRawTitle = normalizeSearchText(this.rawTitle);
            this.normRawArtist = normalizeSearchText(this.rawArtist);
            this.normRawAlbum = normalizeSearchText(this.rawAlbum);
            this.normAliasTitle = normalizeSearchText(this.aliasTitle);
            this.normAliasArtist = normalizeSearchText(this.aliasArtist);
            this.normAliasAlbum = normalizeSearchText(this.aliasAlbum);
        }

        boolean sameValues(Entry other) {
            if (other == null) {
                return false;
            }
            return mediaId.equals(other.mediaId)
                    && rawTitle.equals(other.rawTitle)
                    && rawArtist.equals(other.rawArtist)
                    && rawAlbum.equals(other.rawAlbum)
                    && aliasTitle.equals(other.aliasTitle)
                    && aliasArtist.equals(other.aliasArtist)
                    && aliasAlbum.equals(other.aliasAlbum);
        }

        boolean hasAnyDifferentPair() {
            return isDifferentPair(normRawTitle, normAliasTitle)
                    || isDifferentPair(normRawArtist, normAliasArtist)
                    || isDifferentPair(normRawAlbum, normAliasAlbum);
        }

        private static boolean isDifferentPair(String a, String b) {
            return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
        }
    }

    static final class LiveCandidate {
        final String mediaId;
        final String rawTitle;
        final String rawArtist;
        final String rawAlbum;
        final String aliasTitle;
        final String aliasArtist;
        final String aliasAlbum;
        final boolean coldFallbackOnly;

        LiveCandidate(
                String mediaId,
                String rawTitle,
                String rawArtist,
                String rawAlbum,
                String aliasTitle,
                String aliasArtist,
                String aliasAlbum,
                boolean coldFallbackOnly
        ) {
            this.mediaId = sanitizeField(mediaId);
            this.rawTitle = sanitizeField(rawTitle);
            this.rawArtist = sanitizeField(rawArtist);
            this.rawAlbum = sanitizeField(rawAlbum);
            this.aliasTitle = sanitizeField(aliasTitle);
            this.aliasArtist = sanitizeField(aliasArtist);
            this.aliasAlbum = sanitizeField(aliasAlbum);
            this.coldFallbackOnly = coldFallbackOnly;
        }
    }

    static final class QueryPlan {
        final String normalizedQuery;
        final List<String> altPatterns;
        final Set<String> matchedMediaIds;
        final Set<String> matchedRawTitles;
        final Set<String> matchedRawArtists;
        final Set<String> matchedRawAlbums;

        QueryPlan(
                String normalizedQuery,
                List<String> altPatterns,
                Set<String> matchedMediaIds,
                Set<String> matchedRawTitles,
                Set<String> matchedRawArtists,
                Set<String> matchedRawAlbums
        ) {
            this.normalizedQuery = normalizedQuery;
            this.altPatterns = altPatterns;
            this.matchedMediaIds = matchedMediaIds;
            this.matchedRawTitles = matchedRawTitles;
            this.matchedRawArtists = matchedRawArtists;
            this.matchedRawAlbums = matchedRawAlbums;
        }

        static QueryPlan empty(String normalizedQuery) {
            return new QueryPlan(
                    normalizedQuery == null ? "" : normalizedQuery,
                    Collections.<String>emptyList(),
                    Collections.<String>emptySet(),
                    Collections.<String>emptySet(),
                    Collections.<String>emptySet(),
                    Collections.<String>emptySet()
            );
        }
    }

    private final File storageFile;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> artistAliasByNormRaw = new ConcurrentHashMap<>();
    private final ScheduledExecutorService executor;
    private final Object ioLock = new Object();
    private final Object scheduleLock = new Object();
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private volatile boolean closed = false;
    private ScheduledFuture<?> pendingSaveFuture;

    LibrarySearchIndex(File dataDir) {
        this.storageFile = dataDir != null ? new File(dataDir, FILE_NAME) : null;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "TitleScope-SearchIndex");
            t.setDaemon(true);
            return t;
        });
    }

    void loadAsync() {
        if (closed || storageFile == null) {
            return;
        }
        runBackground(this::loadFromDisk);
    }

    void runBackground(Runnable task) {
        if (closed || task == null) {
            return;
        }
        try {
            executor.execute(() -> {
                if (!closed) {
                    try {
                        task.run();
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    int size() {
        return entries.size();
    }

    Entry get(String mediaId) {
        if (mediaId == null) {
            return null;
        }
        return entries.get(mediaId.trim());
    }

    void record(
            String mediaId,
            String rawTitle,
            String rawArtist,
            String rawAlbum,
            String aliasTitle,
            String aliasArtist,
            String aliasAlbum
    ) {
        String id = sanitizeField(mediaId);
        if (id.isEmpty()) {
            return;
        }
        Entry prev = entries.get(id);
        String mergedRawTitle = pickNonEmpty(rawTitle, prev != null ? prev.rawTitle : "");
        String mergedRawArtist = pickNonEmpty(rawArtist, prev != null ? prev.rawArtist : "");
        String mergedRawAlbum = pickNonEmpty(rawAlbum, prev != null ? prev.rawAlbum : "");
        String mergedAliasTitle = pickNonEmpty(aliasTitle, prev != null ? prev.aliasTitle : "");
        String mergedAliasArtist = pickNonEmpty(aliasArtist, prev != null ? prev.aliasArtist : "");
        String mergedAliasAlbum = pickNonEmpty(aliasAlbum, prev != null ? prev.aliasAlbum : "");

        Entry next = new Entry(
                id,
                mergedRawTitle,
                mergedRawArtist,
                mergedRawAlbum,
                mergedAliasTitle,
                mergedAliasArtist,
                mergedAliasAlbum
        );
        if (!next.hasAnyDifferentPair()) {
            return;
        }
        if (prev != null && next.sameValues(prev)) {
            return;
        }
        if (prev == null && entries.size() >= MAX_ENTRIES) {
            pruneOverflow(256);
        }
        entries.put(id, next);
        indexArtistAlias(next);
        dirty.set(true);
        scheduleSave();
    }

    /**
     * Returns a previously recorded corrected artist display name for {@code rawArtist},
     * allowing the Library Artists page to sort and bucket corrected artists on frame 1
     * even before AM++ finishes warming in-memory caches.
     */
    String findCorrectedArtistByRawName(String rawArtist) {
        String norm = normalizeSearchText(rawArtist);
        if (norm.isEmpty()) {
            return null;
        }
        return artistAliasByNormRaw.get(norm);
    }

    private void indexArtistAlias(Entry entry) {
        if (entry == null
                || entry.normRawArtist.isEmpty()
                || entry.aliasArtist.isEmpty()
                || entry.normRawArtist.equals(entry.normAliasArtist)) {
            return;
        }
        artistAliasByNormRaw.put(entry.normRawArtist, entry.aliasArtist);
    }

    QueryPlan buildQueryPlan(String userQuery, int maxPatterns, Collection<LiveCandidate> liveCandidates) {
        if (!isEligibleQuery(userQuery) || maxPatterns <= 0) {
            return QueryPlan.empty(normalizeSearchText(userQuery));
        }
        String normQuery = normalizeSearchText(userQuery);
        if (normQuery.isEmpty()) {
            return QueryPlan.empty("");
        }

        Set<String> directArtistTerms = new LinkedHashSet<>();
        Set<String> directAlbumTerms = new LinkedHashSet<>();
        Set<String> directTitleTerms = new LinkedHashSet<>();
        Set<String> fallbackProbeTerms = new LinkedHashSet<>();
        Set<String> matchedMediaIds = new LinkedHashSet<>();
        Set<String> matchedRawTitles = new LinkedHashSet<>();
        Set<String> matchedRawArtists = new LinkedHashSet<>();
        Set<String> matchedRawAlbums = new LinkedHashSet<>();

        for (Entry entry : entries.values()) {
            considerCandidate(
                    entry.mediaId,
                    entry.rawTitle,
                    entry.rawArtist,
                    entry.rawAlbum,
                    entry.aliasTitle,
                    entry.aliasArtist,
                    entry.aliasAlbum,
                    entry.normAliasTitle,
                    entry.normAliasArtist,
                    entry.normAliasAlbum,
                    entry.normRawTitle,
                    entry.normRawArtist,
                    entry.normRawAlbum,
                    false,
                    normQuery,
                    directArtistTerms,
                    directAlbumTerms,
                    directTitleTerms,
                    fallbackProbeTerms,
                    matchedMediaIds,
                    matchedRawTitles,
                    matchedRawArtists,
                    matchedRawAlbums
            );
        }

        if (liveCandidates != null) {
            for (LiveCandidate c : liveCandidates) {
                if (c == null) {
                    continue;
                }
                if (c.coldFallbackOnly && !c.mediaId.isEmpty() && entries.containsKey(c.mediaId)) {
                    continue;
                }
                considerCandidate(
                        c.mediaId,
                        c.rawTitle,
                        c.rawArtist,
                        c.rawAlbum,
                        c.aliasTitle,
                        c.aliasArtist,
                        c.aliasAlbum,
                        normalizeSearchText(c.aliasTitle),
                        normalizeSearchText(c.aliasArtist),
                        normalizeSearchText(c.aliasAlbum),
                        normalizeSearchText(c.rawTitle),
                        normalizeSearchText(c.rawArtist),
                        normalizeSearchText(c.rawAlbum),
                        c.coldFallbackOnly,
                        normQuery,
                        directArtistTerms,
                        directAlbumTerms,
                        directTitleTerms,
                        fallbackProbeTerms,
                        matchedMediaIds,
                        matchedRawTitles,
                        matchedRawArtists,
                        matchedRawAlbums
                );
            }
        }

        List<String> altPatterns = new ArrayList<>(maxPatterns);
        Set<String> seenNormTerms = new LinkedHashSet<>();
        seenNormTerms.add(normQuery);
        appendUniqueTerms(altPatterns, seenNormTerms, directArtistTerms, maxPatterns);
        appendUniqueTerms(altPatterns, seenNormTerms, directAlbumTerms, maxPatterns);
        appendUniqueTerms(altPatterns, seenNormTerms, directTitleTerms, maxPatterns);
        appendUniqueTerms(altPatterns, seenNormTerms, fallbackProbeTerms, maxPatterns);

        return new QueryPlan(
                normQuery,
                altPatterns,
                matchedMediaIds,
                matchedRawTitles,
                matchedRawArtists,
                matchedRawAlbums
        );
    }

    static boolean isEligibleQuery(String query) {
        if (query == null) {
            return false;
        }
        String trimmed = query.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (ScopeConfig.containsCjkKanaOrHangul(trimmed)) {
            return true;
        }
        return normalizeSearchText(trimmed).length() >= 2;
    }

    static String normalizeSearchText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String lower = text.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(lower.length());
        int i = 0;
        while (i < lower.length()) {
            int cp = lower.codePointAt(i);
            if (cp >= 0xff01 && cp <= 0xff5e) {
                cp -= 0xfee0;
            } else if (cp >= 0x30a1 && cp <= 0x30f6) {
                cp -= 0x60;
            }
            if (cp == '$') {
                cp = 's';
            }
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(Character.toLowerCase(cp));
            }
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    static boolean matchesQuery(String candidate, String normalizedQuery) {
        if (normalizedQuery == null || normalizedQuery.isEmpty() || candidate == null || candidate.isEmpty()) {
            return false;
        }
        return normalizeSearchText(candidate).contains(normalizedQuery);
    }

    void close() {
        closed = true;
        synchronized (scheduleLock) {
            if (pendingSaveFuture != null) {
                pendingSaveFuture.cancel(false);
                pendingSaveFuture = null;
            }
        }
        if (dirty.get()) {
            saveToDisk();
        }
        try {
            executor.shutdownNow();
        } catch (Throwable ignored) {
        }
    }

    private void pruneOverflow(int count) {
        Iterator<String> it = entries.keySet().iterator();
        int removed = 0;
        while (it.hasNext() && removed < count) {
            it.next();
            it.remove();
            removed++;
        }
    }

    private void scheduleSave() {
        if (closed || storageFile == null) {
            return;
        }
        synchronized (scheduleLock) {
            if (closed) {
                return;
            }
            if (pendingSaveFuture != null) {
                pendingSaveFuture.cancel(false);
            }
            try {
                pendingSaveFuture = executor.schedule(this::flushSave, SAVE_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
        }
    }

    private void flushSave() {
        if (closed) {
            return;
        }
        if (dirty.compareAndSet(true, false)) {
            if (!saveToDisk()) {
                dirty.set(true);
            }
        }
    }

    private void loadFromDisk() {
        if (storageFile == null || !storageFile.isFile()) {
            return;
        }
        synchronized (ioLock) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(storageFile), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    String[] cols = line.split("\t", -1);
                    if (cols.length < 7) {
                        continue;
                    }
                    String id = sanitizeField(cols[0]);
                    if (id.isEmpty()) {
                        continue;
                    }
                    Entry loaded = new Entry(id, cols[1], cols[2], cols[3], cols[4], cols[5], cols[6]);
                    if (loaded.hasAnyDifferentPair() && entries.size() < MAX_ENTRIES) {
                        if (entries.putIfAbsent(id, loaded) == null) {
                            indexArtistAlias(loaded);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean saveToDisk() {
        if (storageFile == null) {
            return true;
        }
        synchronized (ioLock) {
            try {
                File dir = storageFile.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                    return false;
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream(8192);
                for (Map.Entry<String, Entry> mapEntry : entries.entrySet()) {
                    Entry e = mapEntry.getValue();
                    if (e == null) {
                        continue;
                    }
                    String line = e.mediaId
                            + "\t" + e.rawTitle
                            + "\t" + e.rawArtist
                            + "\t" + e.rawAlbum
                            + "\t" + e.aliasTitle
                            + "\t" + e.aliasArtist
                            + "\t" + e.aliasAlbum
                            + "\n";
                    buf.write(line.getBytes(StandardCharsets.UTF_8));
                }
                File tmp = new File(dir, FILE_NAME + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(buf.toByteArray());
                    out.getFD().sync();
                }
                if (storageFile.exists() && !storageFile.delete()) {
                    // Fall through to renameTo.
                }
                if (!tmp.renameTo(storageFile)) {
                    throw new IOException("Failed to replace " + storageFile);
                }
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private static void considerCandidate(
            String mediaId,
            String rawTitle,
            String rawArtist,
            String rawAlbum,
            String aliasTitle,
            String aliasArtist,
            String aliasAlbum,
            String normAliasTitle,
            String normAliasArtist,
            String normAliasAlbum,
            String normRawTitle,
            String normRawArtist,
            String normRawAlbum,
            boolean coldFallbackOnly,
            String normQuery,
            Set<String> directArtistTerms,
            Set<String> directAlbumTerms,
            Set<String> directTitleTerms,
            Set<String> fallbackProbeTerms,
            Set<String> matchedMediaIds,
            Set<String> matchedRawTitles,
            Set<String> matchedRawArtists,
            Set<String> matchedRawAlbums
    ) {
        boolean titleHit = !normAliasTitle.isEmpty() && normAliasTitle.contains(normQuery);
        boolean artistHit = !normAliasArtist.isEmpty() && normAliasArtist.contains(normQuery);
        boolean albumHit = !normAliasAlbum.isEmpty() && normAliasAlbum.contains(normQuery);
        if (!titleHit && !artistHit && !albumHit) {
            return;
        }
        if (mediaId != null && !mediaId.isEmpty()) {
            matchedMediaIds.add(mediaId);
        }
        if (coldFallbackOnly) {
            if (titleHit) {
                addNonMatchingField(aliasArtist, artistHit, normQuery, fallbackProbeTerms);
                addNonMatchingField(aliasAlbum, albumHit, normQuery, fallbackProbeTerms);
            }
            if (artistHit) {
                addNonMatchingField(aliasTitle, titleHit, normQuery, fallbackProbeTerms);
                addNonMatchingField(aliasAlbum, albumHit, normQuery, fallbackProbeTerms);
            }
            if (albumHit) {
                addNonMatchingField(aliasArtist, artistHit, normQuery, fallbackProbeTerms);
                addNonMatchingField(aliasTitle, titleHit, normQuery, fallbackProbeTerms);
            }
            return;
        }

        if (artistHit) {
            if (!normRawArtist.isEmpty()) {
                matchedRawArtists.add(normRawArtist);
                if (!normRawArtist.equals(normQuery)) {
                    directArtistTerms.add(rawArtist);
                }
            } else {
                addNonMatchingField(rawTitle, false, normQuery, fallbackProbeTerms);
            }
        }
        if (albumHit) {
            if (!normRawAlbum.isEmpty()) {
                matchedRawAlbums.add(normRawAlbum);
                if (!normRawAlbum.equals(normQuery)) {
                    directAlbumTerms.add(rawAlbum);
                }
            } else {
                addNonMatchingField(rawArtist, artistHit, normQuery, fallbackProbeTerms);
                addNonMatchingField(rawTitle, titleHit, normQuery, fallbackProbeTerms);
            }
        }
        if (titleHit) {
            if (!normRawTitle.isEmpty()) {
                matchedRawTitles.add(normRawTitle);
                if (!normRawTitle.equals(normQuery)) {
                    directTitleTerms.add(rawTitle);
                }
            } else {
                addNonMatchingField(rawArtist, artistHit, normQuery, fallbackProbeTerms);
            }
        }
    }

    private static void addNonMatchingField(
            String candidate,
            boolean fieldAlreadyMatchedQuery,
            String normQuery,
            Set<String> out
    ) {
        if (fieldAlreadyMatchedQuery || candidate == null || candidate.isEmpty()) {
            return;
        }
        String norm = normalizeSearchText(candidate);
        if (!norm.isEmpty() && !norm.equals(normQuery)) {
            out.add(candidate);
        }
    }

    private static void appendUniqueTerms(
            List<String> out,
            Set<String> seenNormTerms,
            Set<String> candidates,
            int maxPatterns
    ) {
        if (out.size() >= maxPatterns || candidates.isEmpty()) {
            return;
        }
        for (String term : candidates) {
            if (out.size() >= maxPatterns) {
                break;
            }
            if (!isEligibleQuery(term)) {
                continue;
            }
            String norm = normalizeSearchText(term);
            if (!norm.isEmpty() && seenNormTerms.add(norm)) {
                out.add(term);
            }
        }
    }

    private static String pickNonEmpty(String preferred, String fallback) {
        String s = sanitizeField(preferred);
        return !s.isEmpty() ? s : sanitizeField(fallback);
    }

    private static String sanitizeField(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
    }
}
