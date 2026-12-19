package dev.amenhancer.plugin.titlescope;

import android.icu.text.AlphabeticIndex;
import android.icu.text.Collator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Locale-aware sorting and alphabet-section bucketing engine for the Library Artists page.
 *
 * <p>Uses Android ICU {@link AlphabeticIndex} and {@link Collator} at runtime so corrected names
 * follow the user's system locale (e.g. {@code 宇多田ヒカル} buckets under {@code Y} in Chinese
 * locales via Pinyin), while accepting an injectable {@link LocaleBucketizer} for deterministic
 * JVM unit tests.</p>
 */
final class ArtistSectionSorter {
    static final String MISC_BUCKET_LABEL = "#";
    static final int MISC_BUCKET_ORDER = Integer.MAX_VALUE;

    private ArtistSectionSorter() {
    }

    static final class ArtistEntry {
        final int nativeIndex;
        final String rawName;
        final String displayName;

        ArtistEntry(int nativeIndex, String rawName, String displayName) {
            this.nativeIndex = nativeIndex;
            this.rawName = rawName == null ? "" : rawName;
            this.displayName = displayName == null ? "" : displayName;
        }
    }

    static final class SectionSpec {
        final String title;
        final long startIndex;
        final long count;

        SectionSpec(String title, long startIndex, long count) {
            this.title = title == null ? MISC_BUCKET_LABEL : title;
            this.startIndex = startIndex;
            this.count = count;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof SectionSpec)) {
                return false;
            }
            SectionSpec that = (SectionSpec) other;
            return startIndex == that.startIndex
                    && count == that.count
                    && title.equals(that.title);
        }

        @Override
        public int hashCode() {
            return Objects.hash(title, startIndex, count);
        }

        @Override
        public String toString() {
            return "SectionSpec{" + title + ", start=" + startIndex + ", count=" + count + "}";
        }
    }

    static final class SortResult {
        final int[] sortedToNative;
        final List<SectionSpec> sections;
        final boolean orderChanged;

        SortResult(int[] sortedToNative, List<SectionSpec> sections, boolean orderChanged) {
            this.sortedToNative = sortedToNative;
            this.sections = sections;
            this.orderChanged = orderChanged;
        }
    }

    interface LocaleBucketizer {
        int bucketOrder(String sortKey);

        String bucketLabel(String sortKey);

        int compareKeys(String keyA, String keyB);
    }

    private static final class PreparedEntry {
        final int nativeIndex;
        final String sortKey;
        final int bucketOrder;
        final String bucketLabel;

        PreparedEntry(int nativeIndex, String sortKey, int bucketOrder, String bucketLabel) {
            this.nativeIndex = nativeIndex;
            this.sortKey = sortKey;
            this.bucketOrder = bucketOrder;
            this.bucketLabel = bucketLabel;
        }
    }

    static String normalizeSortKey(String displayName) {
        if (displayName == null) {
            return "";
        }
        String trimmed = displayName.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("the ") && trimmed.length() > 4) {
            return trimmed.substring(4).trim();
        }
        if (lower.startsWith("an ") && trimmed.length() > 3) {
            return trimmed.substring(3).trim();
        }
        if (lower.startsWith("a ") && trimmed.length() > 2) {
            return trimmed.substring(2).trim();
        }
        return trimmed;
    }

    static SortResult sort(List<ArtistEntry> entries, LocaleBucketizer bucketizer) {
        return sort(entries, bucketizer, null);
    }

    static SortResult sort(
            List<ArtistEntry> entries,
            LocaleBucketizer bucketizer,
            List<SectionSpec> previousSections
    ) {
        return sort(entries, bucketizer, null, previousSections);
    }

    static SortResult sort(
            List<ArtistEntry> entries,
            LocaleBucketizer bucketizer,
            int[] previousOrder,
            List<SectionSpec> previousSections
    ) {
        if (entries == null || entries.isEmpty()) {
            List<SectionSpec> emptySections = Collections.emptyList();
            boolean changed = (previousOrder != null && previousOrder.length > 0)
                    || (previousSections != null && !previousSections.isEmpty());
            return new SortResult(new int[0], emptySections, changed);
        }
        LocaleBucketizer activeBucketizer = bucketizer != null
                ? bucketizer
                : createDefaultBucketizer(Locale.getDefault());

        int count = entries.size();
        List<PreparedEntry> prepared = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ArtistEntry entry = entries.get(i);
            String effective = !isBlank(entry.displayName) ? entry.displayName : entry.rawName;
            String sortKey = normalizeSortKey(effective);
            String label = activeBucketizer.bucketLabel(sortKey);
            int order = activeBucketizer.bucketOrder(sortKey);
            if (isBlank(label) || MISC_BUCKET_LABEL.equals(label)) {
                label = MISC_BUCKET_LABEL;
                order = MISC_BUCKET_ORDER;
            }
            prepared.add(new PreparedEntry(entry.nativeIndex, sortKey, order, label));
        }

        Collections.sort(prepared, new Comparator<PreparedEntry>() {
            @Override
            public int compare(PreparedEntry a, PreparedEntry b) {
                int cmp = Integer.compare(a.bucketOrder, b.bucketOrder);
                if (cmp != 0) {
                    return cmp;
                }
                cmp = a.bucketLabel.compareTo(b.bucketLabel);
                if (cmp != 0) {
                    return cmp;
                }
                cmp = activeBucketizer.compareKeys(a.sortKey, b.sortKey);
                if (cmp != 0) {
                    return cmp;
                }
                return Integer.compare(a.nativeIndex, b.nativeIndex);
            }
        });

        int[] sortedToNative = new int[count];
        List<SectionSpec> sections = new ArrayList<>();
        boolean permutationChanged = previousOrder != null && previousOrder.length != count;

        String currentLabel = null;
        long runStart = 0L;
        long runCount = 0L;
        for (int i = 0; i < count; i++) {
            PreparedEntry item = prepared.get(i);
            sortedToNative[i] = item.nativeIndex;
            if (!permutationChanged) {
                int baseline = (previousOrder != null) ? previousOrder[i] : i;
                if (item.nativeIndex != baseline) {
                    permutationChanged = true;
                }
            }
            if (currentLabel == null) {
                currentLabel = item.bucketLabel;
                runStart = 0L;
                runCount = 1L;
            } else if (currentLabel.equals(item.bucketLabel)) {
                runCount++;
            } else {
                sections.add(new SectionSpec(currentLabel, runStart, runCount));
                currentLabel = item.bucketLabel;
                runStart = i;
                runCount = 1L;
            }
        }
        if (currentLabel != null) {
            sections.add(new SectionSpec(currentLabel, runStart, runCount));
        }

        boolean sectionsChanged = previousSections != null && !previousSections.equals(sections);
        boolean orderChanged = permutationChanged || sectionsChanged;
        return new SortResult(sortedToNative, sections, orderChanged);
    }

    static LocaleBucketizer createDefaultBucketizer(Locale locale) {
        Locale target = locale != null ? locale : Locale.getDefault();
        try {
            return new IcuLocaleBucketizer(target);
        } catch (Throwable ignored) {
            return new AsciiFallbackBucketizer();
        }
    }

    private static final class IcuLocaleBucketizer implements LocaleBucketizer {
        private final AlphabeticIndex.ImmutableIndex<Void> index;
        private final Collator collator;

        IcuLocaleBucketizer(Locale locale) {
            AlphabeticIndex<Void> builder = new AlphabeticIndex<>(locale);
            this.index = builder.buildImmutableIndex();
            Collator c = Collator.getInstance(locale);
            try {
                c.setStrength(Collator.SECONDARY);
            } catch (Throwable ignored) {
            }
            this.collator = c;
        }

        @Override
        public int bucketOrder(String sortKey) {
            if (isBlank(sortKey)) {
                return MISC_BUCKET_ORDER;
            }
            int idx = index.getBucketIndex(sortKey);
            AlphabeticIndex.Bucket<Void> bucket = index.getBucket(idx);
            if (isMiscBucket(bucket)) {
                return MISC_BUCKET_ORDER;
            }
            return idx;
        }

        @Override
        public String bucketLabel(String sortKey) {
            if (isBlank(sortKey)) {
                return MISC_BUCKET_LABEL;
            }
            int idx = index.getBucketIndex(sortKey);
            AlphabeticIndex.Bucket<Void> bucket = index.getBucket(idx);
            if (isMiscBucket(bucket)) {
                return MISC_BUCKET_LABEL;
            }
            return bucket.getLabel();
        }

        @Override
        public int compareKeys(String keyA, String keyB) {
            String a = keyA == null ? "" : keyA;
            String b = keyB == null ? "" : keyB;
            synchronized (collator) {
                return collator.compare(a, b);
            }
        }

        private static boolean isMiscBucket(AlphabeticIndex.Bucket<Void> bucket) {
            if (bucket == null) {
                return true;
            }
            AlphabeticIndex.Bucket.LabelType type = bucket.getLabelType();
            if (type == AlphabeticIndex.Bucket.LabelType.UNDERFLOW
                    || type == AlphabeticIndex.Bucket.LabelType.INFLOW
                    || type == AlphabeticIndex.Bucket.LabelType.OVERFLOW) {
                return true;
            }
            String label = bucket.getLabel();
            return isBlank(label) || "\u2026".equals(label) || "...".equals(label);
        }
    }

    static final class AsciiFallbackBucketizer implements LocaleBucketizer {
        @Override
        public int bucketOrder(String sortKey) {
            char ch = firstUpperAsciiLetter(sortKey);
            if (ch >= 'A' && ch <= 'Z') {
                return ch - 'A';
            }
            return MISC_BUCKET_ORDER;
        }

        @Override
        public String bucketLabel(String sortKey) {
            char ch = firstUpperAsciiLetter(sortKey);
            if (ch >= 'A' && ch <= 'Z') {
                return String.valueOf(ch);
            }
            return MISC_BUCKET_LABEL;
        }

        @Override
        public int compareKeys(String keyA, String keyB) {
            String a = keyA == null ? "" : keyA;
            String b = keyB == null ? "" : keyB;
            return String.CASE_INSENSITIVE_ORDER.compare(a, b);
        }

        private static char firstUpperAsciiLetter(String sortKey) {
            if (isBlank(sortKey)) {
                return '\0';
            }
            char c = Character.toUpperCase(sortKey.trim().charAt(0));
            return (c >= 'A' && c <= 'Z') ? c : '\0';
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
