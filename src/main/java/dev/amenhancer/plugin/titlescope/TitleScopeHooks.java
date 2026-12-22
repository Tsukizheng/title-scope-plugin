package dev.amenhancer.plugin.titlescope;

import android.database.Observable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import dev.amenhancer.plugin.api.AmppPlugin;
import dev.amenhancer.plugin.api.PluginChain;
import dev.amenhancer.plugin.api.PluginContext;
import dev.amenhancer.plugin.api.PluginHooks;
import dev.amenhancer.plugin.api.PluginInterceptor;
import dev.amenhancer.plugin.api.PluginObservation;
import dev.amenhancer.plugin.api.PluginObserver;
import dev.amenhancer.plugin.api.PluginRegistration;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Installs AM++ internal metadata hooks using ONLY low-frequency policy/source boundaries,
 * collection2 album ViewModel observers, and Library Details / Recently Added visible-row scans.
 *
 * <p>Design invariants to guarantee zero main-thread lag and zero state-machine loops:
 * <ul>
 *   <li>No hooks on high-frequency UI getters ({@code effectiveAlias}, {@code originalMetadata},
 *       {@code selectEffectiveMetadataAlias}, {@code shouldResolveMetadataFromGetter}, etc.).</li>
 *   <li>No blocking {@code before} hooks on {@code AppleMetadataOverrideStore.remember*} or
 *       {@code AppleMetadataOverrideApplicationCoordinator.apply}; AM++'s state machine always
 *       completes normally.</li>
 *   <li>One-time bridge capture observers close themselves immediately once captured.</li>
 *   <li>All reflected {@link Field} and {@link Method} handles are cached during setup.</li>
 * </ul>
 * </p>
 */
final class TitleScopeHooks {
    private static final String CLS_SURFACE_BRIDGE =
            "dev.amenhancer.module.hook.HleMetadataSurfaceBridge";
    private static final String CLS_CATALOG_RESOLVER_COMPANION =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$Companion";
    private static final String CLS_ALIAS =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$Alias";
    private static final String CLS_REQUEST_PRIORITY =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$RequestPriority";
    private static final String CLS_ORIGINAL_POLICY =
            "com.juren233.hyperlyricsenhanced.common.lyric.AppleOriginalMetadataPolicy";
    private static final String CLS_RESOLUTION_COORDINATOR =
            "io.github.proify.lyricon.amprovider.xposed.AppleInAppMetadataResolutionCoordinator";
    private static final String CLS_OVERRIDE_APP_COORDINATOR =
            "io.github.proify.lyricon.amprovider.xposed.AppleMetadataOverrideApplicationCoordinator";
    private static final String CLS_LIBRARY_SURFACE_HOOKS =
            "io.github.proify.lyricon.amprovider.xposed.AppleLibrarySurfaceHooks";
    private static final String CLS_REG_COORDINATOR =
            "io.github.proify.lyricon.amprovider.xposed.AppleInAppMetadataRegistrationCoordinator";
    private static final String CLS_ORIGINAL_RESOLUTION_MODE =
            "io.github.proify.lyricon.amprovider.xposed.InAppOriginalResolutionMode";
    private static final String CLS_LIBRARY_ENTITY_KIND =
            "io.github.proify.lyricon.amprovider.xposed.InAppLibraryEntityKind";
    private static final String CLS_LOCALIZED_ENTITY_TYPE =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$LocalizedEntityType";
    private static final String CLS_ACCOUNT_METADATA =
            "io.github.proify.lyricon.amprovider.xposed.AccountMetadata";
    private static final String CLS_ATTR_SNAPSHOTS =
            "io.github.proify.lyricon.amprovider.xposed.AppleMediaApiAttributeSnapshots";
    private static final String CLS_SV_MEDIA_LIBRARY_NATIVE =
            "com.apple.android.medialibrary.javanative.medialibrary.library.SVMediaLibrary$SVMediaLibraryNative";
    private static final String CLS_SV_QUERY_RESULTS_VECTOR =
            "com.apple.android.medialibrary.javanative.medialibrary.svqueryresults.SVQueryResultsNativeVector";
    private static final String CLS_SEARCH_SESSION_COMPANION =
            "com.apple.android.music.mediaapi.repository.MediaApiSearchSessionImpl$Companion";
    private static final String CLS_SEARCH_RESULTS_RESPONSE =
            "com.apple.android.music.mediaapi.models.internals.SearchResultsResponse";
    private static final String CLS_SEARCH_SECTION_RESULT =
            "com.apple.android.music.mediaapi.models.internals.SearchResultsResponse$SearchSectionResultResponse";

    // Apple Music host classes (7.1.0-1635 collection2 + MediaApi models + Library fragments)
    private static final String CLS_COLLECTION2_BASE_VM =
            "com.apple.android.music.collection2.viewmodel.BaseCollectionViewModel";
    private static final String CLS_ALBUM_VIEW_MODEL =
            "com.apple.android.music.collection2.viewmodel.AlbumViewModel";
    private static final String CLS_MEDIA_ENTITY =
            "com.apple.android.music.mediaapi.models.MediaEntity";
    private static final String CLS_MEDIA_META =
            "com.apple.android.music.mediaapi.models.internals.Meta";
    private static final String CLS_ALBUM_LIBRARY_ATTRIBUTES =
            "com.apple.android.music.mediaapi.models.internals.AlbumLibraryAttributes";
    private static final String CLS_ITEM_LIBRARY_ATTRIBUTES =
            "com.apple.android.music.mediaapi.models.internals.ItemLibraryAttributes";
    private static final String CLS_MEDIA_RELATIONSHIP =
            "com.apple.android.music.mediaapi.models.internals.Relationship";
    private static final String CLS_MEDIA_ATTRIBUTES =
            "com.apple.android.music.mediaapi.models.internals.Attributes";
    private static final String CLS_LIBRARY_DETAILS_PAGE_FRAGMENT =
            "com.apple.android.music.library.fragments.LibraryDetailsPageFragment";
    private static final String CLS_LIBRARY_RECENTLY_ADDED_FRAGMENT =
            "com.apple.android.music.library.fragments.LibraryRecentlyAddedFragment";
    private static final String CLS_LIBRARY_FRAGMENT =
            "com.apple.android.music.library.fragments.LibraryFragment";
    private static final String CLS_LIBRARY_MAIN_EPOXY_CONTROLLER =
            "com.apple.android.music.library2.LibraryMainContentEpoxyController";
    private static final String CLS_LIBRARY_COMPOSE_CONTENT_FRAGMENT =
            "com.apple.android.music.library3.LibraryComposeContentFragment";
    private static final String CLS_BASE_ACTIVITY_FRAGMENT =
            "com.apple.android.music.common.BaseActivityFragment";
    private static final String CLS_LIBRARY_VIEW_MODEL =
            "com.apple.android.music.library2.LibraryViewModel";
    private static final String CLS_GENERIC_PROFILE_VIEW_MODEL =
            "com.apple.android.music.profiles2.GenericProfileViewModel";
    private static final String CLS_BASE_PROFILE_EPOXY_CONTROLLER =
            "com.apple.android.music.profiles.BaseProfileEpoxyController";
    private static final String CLS_PATH_ROOM_VIEW_MODEL =
            "com.apple.android.music.room2.PathRoomViewModel";
    private static final String CLS_PATH_ROOM_FRAGMENT =
            "com.apple.android.music.room2.PathRoomFragment";
    private static final String CLS_PAGINATED_PATH_ROOM_EPOXY_CONTROLLER =
            "com.apple.android.music.room.epoxy.PaginatedPathRoomEpoxyController";
    private static final String CLS_PATH_ROOM_EPOXY_CONTROLLER =
            "com.apple.android.music.room.epoxy.PathRoomEpoxyController";
    private static final String CLS_BASE_MEDIA_API_ROOM_EPOXY_CONTROLLER =
            "com.apple.android.music.room.epoxy.BaseMediaApiRoomEpoxyController";
    private static final int MAX_ARTIST_PROFILE_ITEMS = 200;
    private static final int MAX_ARTIST_PROFILE_WALK_DEPTH = 4;
    private static final String CLS_TYPED5_EPOXY_CONTROLLER =
            "com.apple.android.music.common.recyclerview.Typed5EpoxyController";
    private static final String CLS_LIBRARY_ATTRIBUTES =
            "com.apple.android.music.mediaapi.models.internals.LibraryAttributes";
    private static final String CLS_LIBRARY_DETAILS_VIEW_MODEL =
            "com.apple.android.music.library.LibraryDetailsViewModel";
    private static final String CLS_FAST_SCROLLER =
            "com.apple.android.music.library.FastScroller";
    private static final String CLS_COMMON_HEADER_ITEM =
            "com.apple.android.music.model.CommonHeaderCollectionItem";
    private static final String CLS_SAFE_RECYCLER_VIEW =
            "com.apple.android.music.common.recyclerview.SafeRecyclerView";
    private static final String CLS_RECYCLER_VIEW =
            "androidx.recyclerview.widget.RecyclerView";
    private static final String CLS_VIEW_DATA_BINDING =
            "androidx.databinding.ViewDataBinding";
    private static final String CLS_COLLECTION_ITEM_VIEW =
            "com.apple.android.music.model.CollectionItemView";
    private static final String CLS_BASE_CONTENT_ITEM =
            "com.apple.android.music.model.BaseContentItem";
    private static final String CLS_BASE_PLAYBACK_ITEM =
            "com.apple.android.music.model.BasePlaybackItem";
    private static final String CLS_MODEL_SONG =
            "com.apple.android.music.model.Song";
    private static final String CLS_MODEL_ALBUM =
            "com.apple.android.music.model.Album";
    private static final String CLS_MODEL_ALBUM_COLLECTION_ITEM =
            "com.apple.android.music.model.AlbumCollectionItem";
    private static final String CLS_MODEL_ARTIST_ITEM =
            "com.apple.android.music.model.ArtistCollectionItem";
    private static final String CLS_MODEL_MUSIC_VIDEO =
            "com.apple.android.music.model.MusicVideo";

    private static final String[] ALBUM_VIEW_KEYS = new String[]{
            "more-by-artist",
            "you-might-also-like",
            "other-versions",
            "appears-on",
            "related-videos",
            "video-extras",
            "audio-extras"
    };
    private static final Set<String> ALBUM_VIEW_KEY_SET = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(ALBUM_VIEW_KEYS)));
    private static final Set<String> SAME_ARTIST_VIEW_KEYS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("more-by-artist", "other-versions")));
    private static final int ARTIST_PAGE_CONTENT_TYPE = 6;
    private static final int MAX_ARTIST_SORT_ITEMS = 10_000;
    private static final int MAX_ALBUM_VIEW_ENTITIES = 60;
    private static final long ARTIST_RESORT_DEBOUNCE_MS = 500L;
    private static final long ARTIST_RESORT_IDLE_DELAY_MS = 150L;

    private static final long REFRESH_DEBOUNCE_MS = 200L;
    private static final int MAX_BRIDGE_CAPTURE_ATTEMPTS = 8;
    private static final long LIBRARY_SCAN_DEBOUNCE_MS = 160L;
    private static final long LIBRARY_SCAN_MAX_WAIT_MS = 450L;
    private static final long LIBRARY_REBIND_DEBOUNCE_MS = 120L;
    private static final int MAX_LIBRARY_EPOXY_RECENT_ITEMS = 80;
    private static final long LIBRARY_EPOXY_REBUILD_DEBOUNCE_MS = 160L;
    private static final int MAX_LIBRARY_EPOXY_BRIDGE_RETRIES = 4;
    private static final int MAX_LIBRARY_VISIBLE_CHILDREN = 32;
    private static final int MAX_LIBRARY_BATCH_IDS = 32;
    private static final int MAX_LIBRARY_BRIDGE_RETRIES = 3;
    private static final int MAX_LIBRARY_EMPTY_RETRIES = 3;
    private static final long LIBRARY_RESCHEDULE_COOLDOWN_MS = 35_000L;
    private static final int MAX_LIBRARY_SCHEDULE_ATTEMPTS = 2;
    private static final long LIBRARY_VISIBLE_KEEPALIVE_MS = 1_200L;
    private static final int MAX_WESTERN_ALBUM_TRACK_IDS = 512;
    private static final int MAX_EXTRA_SEARCH_TERMS = 6;
    private static final int MAX_PENDING_EXTRA_SEARCHES = 6;
    private static final long PENDING_EXTRA_SEARCH_TTL_MS = 5_000L;
    private static final int MAX_SYNC_PREAPPLY_TRACKS = 120;
    private static final Field[] EMPTY_FIELDS = new Field[0];

    private final PluginContext context;
    private final AtomicReference<ScopeConfig> configRef;
    private final LibrarySearchIndex searchIndex;
    private final List<PluginRegistration> registrations = new ArrayList<>();
    private final Handler fallbackMainHandler = new Handler(Looper.getMainLooper());

    // Pre-cached Alias fields
    private Field aliasLanguageField;
    private Field aliasTitleField;
    private Field aliasArtistField;
    private Field aliasAlbumField;

    // Pre-cached host class methods (7.1.0-1635 collection2)
    private Method vmRefreshDataMethod;
    private Method vmRefreshStateMethod;
    private Method vmPublishHeaderMethod;
    private Method vmGetDataMethod;
    private Method albumVmGetSortedViewsMethod;
    private Method albumVmBuildSortedViewsMethod;
    private Method mediaEntityGetIdMethod;
    private Method mediaEntityCatalogIdMethod;
    private Method mediaEntityGetTypeMethod;
    private Method mediaEntityGetPersistentIdMethod;
    private Method mediaEntityGetMetaMethod;
    private Method mediaEntityGetLibraryAttributesMethod;
    private Method mediaEntityGetRelationshipsMethod;
    private Method mediaEntityGetViewsMethod;
    private Method mediaEntityGetAttributesMethod;
    private Method metaGetFormerIdsMethod;
    private Method metaGetCatalogIdsMethod;
    private Method albumLibAttrsGetStoreIdMethod;
    private Method libAttrsGetCloudIdMethod;
    private Method itemLibAttrsGetAssetAdamIdMethod;
    private Method itemLibAttrsGetPlaybackIdMethod;
    private Method relationshipGetEntitiesMethod;
    private Method relationshipSetEntitiesMethod;
    private Method relationshipGetTitleMethod;
    private Method relationshipSetTitleMethod;
    private Method attributesGetNameMethod;
    private Method attributesSetNameMethod;
    private Method attributesGetArtistNameMethod;
    private Method attributesSetArtistNameMethod;
    private Method attributesGetAlbumNameMethod;
    private Method attributesSetAlbumNameMethod;
    private Method attributesGetIsrcMethod;
    private Method attributesGetGenreNamesMethod;
    private Method attributesGetGenreNameMethod;
    private Method attributesGetDiscNumberMethod;
    private Method attributesGetTrackNumberMethod;
    private Method attributesGetKindMethod;

    // Dynamic Compose sortedViews (ReadonlyStateFlow -> MutableStateFlow + section item) cache
    private volatile Field sortedViewsInnerFlowField;
    private volatile Method mutableFlowGetValueMethod;
    private volatile Method mutableFlowSetValueMethod;
    private volatile Constructor<?> viewSectionCtor;
    private volatile Field viewSectionKeyField;
    private volatile Field viewSectionTitleField;
    private volatile Field viewSectionEntitiesField;
    private volatile Field viewSectionHasNextField;

    // Pre-cached host class handles (7.1.0-1635 Library fragments + ViewDataBinding + Models)
    private Class<?> recyclerViewCls;
    private Class<?> libDetailsFragCls;
    private Field libFragRecyclerField;
    private Field libFragFastScrollerField;
    private Method libFragRefreshAdapterMethod;
    private Method recyclerGetAdapterMethod;
    private Method adapterNotifyDataSetChangedMethod;
    private Field adapterObservableField;
    private Method observableNotifyChangedMethod;
    private Method fastScrollerSetSectionsDataMethod;
    private Method libDetailsVmIsShowAlbumsListMethod;
    private final ConcurrentHashMap<Class<?>, Object> recyclerAccessorByFragClass = new ConcurrentHashMap<>();
    private Class<?> viewDataBindingCls;
    private Method vdbGetBindingMethod;
    private Method vdbInvalidateAllMethod;
    private Method vdbExecutePendingMethod;
    private Class<?> collectionItemViewCls;
    private Class<?> commonHeaderItemCls;
    private Class<?> modelSongCls;
    private Class<?> modelAlbumCls;
    private Class<?> modelAlbumCollectionItemCls;
    private Class<?> modelArtistItemCls;
    private Class<?> modelMusicVideoCls;
    private Method typed5SetDataMethod;
    private Field[] typed5DataFields;
    private Method albumItemGetCloudIdMethod;
    private Method albumItemGetGenreNameMethod;
    private Method artistItemGetCloudIdMethod;
    private Method itemGetTitleMethod;
    private Method itemGetArtistNameMethod;
    private Method itemGetCollectionNameMethod;
    private Method itemGetSubscriptionStoreIdMethod;
    private Method itemGetIdMethod;
    private Method itemGetAssetAdamIdMethod;
    private Method itemGetReportingAdamIdMethod;
    private Method itemGetPersistentIdMethod;
    private Method itemSetTitleMethod;
    private Method itemSetArtistNameMethod;
    private Method itemSetCollectionNameMethod;
    private Method itemSetSubTitleMethod;
    private Method itemNotifyChangeMethod;
    private Field songSubTitleField;
    private final ConcurrentHashMap<Class<?>, Field[]> bindingCandidateFieldsCache = new ConcurrentHashMap<>();

    // Dynamic Artists page sorting structural metadata (zero hardcoded obfuscated names)
    private volatile Class<?> dbiBaseCls;
    private volatile Class<?> r9bBaseCls;
    private volatile Method dbiGetItemCountMethod;
    private volatile Method dbiGetItemAtIndexMethod;
    private volatile Method dbiGetSectionsMethod;
    private volatile Method r9bBuildSectionHeadersMethod;
    private volatile Method r9bGetItemCountMethod;
    private volatile Method r9bIsEnabledMethod;
    private volatile Method adapterGetDataSourceMethod;
    private volatile Field adapterDataSourceField;
    private volatile Field fastScrollerDataSourceField;
    private volatile Class<?> sectionModelCls;
    private volatile Constructor<?> sectionModelCtor;
    private volatile Field sectionTitleField;
    private volatile Field sectionLocationField;
    private volatile Field sectionCountField;
    private volatile Field r9bDbiField;
    private volatile Field r9bHeaderMapField;
    private volatile Field r9bHeaderPositionsField;
    private volatile Field r9bSectionCountField;
    private volatile Field[] r9bLruCacheFields;
    private volatile Method[] r9bLruClearMethods;
    private final Set<Class<?>> hookedArtistDbiClasses = ConcurrentHashMap.newKeySet();
    private final Map<Object, ArtistSortState> artistSortStatesByDbi =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<Object, ArtistSortState> artistSortStatesByDataSource =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final ThreadLocal<Boolean> bypassArtistSort = new ThreadLocal<>();
    private static final AtomicBoolean ALLOCATOR_INIT = new AtomicBoolean(false);
    private static volatile Object unsafeInstance;
    private static volatile Method unsafeAllocateInstanceMethod;
    private static volatile Method oisNewInstanceMethod;

    // Pre-cached AM++ host-container fields for one-time bridge capture
    private Field appCoordResolutionCoordField;
    private Field appCoordLibraryHooksField;
    private Field resolutionCoordHostField;
    private Field libraryHooksHostField;
    private Field regCoordResolutionCoordField;

    // Self-closing one-time bridge capture
    private final Object bridgeLock = new Object();
    private volatile boolean bridgeCaptured = false;
    private volatile BridgeHandles bridgeHandles = null;
    private final AtomicInteger bridgeCaptureAttempts = new AtomicInteger(0);
    private final AtomicReference<PluginRegistration> libCaptureReg = new AtomicReference<>(null);
    private final AtomicReference<PluginRegistration> schedCaptureReg = new AtomicReference<>(null);
    private final AtomicReference<PluginRegistration> regCaptureReg = new AtomicReference<>(null);

    // Apple Music 7.1.0 collection2 album tracking
    private final Map<Object, Collection2AlbumSession> collection2SessionsByVm =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, WeakReference<Collection2AlbumSession>> collection2SessionByMediaId =
            new ConcurrentHashMap<>();
    private final Set<String> westernAlbumTrackIds =
            Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<String> japaneseAlbumTrackIds =
            Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<String> loggedNoBridgeWarning = ConcurrentHashMap.newKeySet();

    // Apple Music 7.1.0 LibraryDetailsPageFragment / RecentlyAdded / LibraryFragment tracking
    private final Map<Object, LibraryDetailsSession> librarySessionsByFragment =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<ViewGroup, LibraryDetailsSession> librarySessionsByRecyclerView =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, WeakReference<LibraryDetailsSession>> librarySessionByMediaId =
            new ConcurrentHashMap<>();

    // Apple Music 7.1.0 library2 LibraryMainContentEpoxyController recently-added grid tracking
    private final Map<Object, LibraryEpoxySession> libraryEpoxySessionsByController =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final ConcurrentHashMap<String, WeakReference<LibraryEpoxySession>> libraryEpoxySessionByMediaId =
            new ConcurrentHashMap<>();
    private volatile int libraryEpoxyHookCount = 0;

    // Apple Music 7.1.0 library3 LibraryComposeContentFragment recently-added Compose grid tracking
    private volatile Method baseFragGetLibraryVmMethod;
    private volatile Method libVmGetRecentItemsLiveResultMethod;
    private volatile Method liveDataGetValueMethod;
    private volatile int libraryComposeHookCount = 0;

    // Apple Music 7.1.0 Artist profile (Compose canvas/flat shelves, Epoxy fallback, PathRoom see-all) tracking
    private Class<?> mediaEntityCls;
    private final ConcurrentHashMap<Class<?>, Field> profileStateEntityFieldByClass = new ConcurrentHashMap<>();
    private final Set<Class<?>> checkedProfileStateClasses = ConcurrentHashMap.newKeySet();
    private final Map<Object, ArtistProfileSession> artistProfileSessionsByOwner =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final ConcurrentHashMap<String, WeakReference<ArtistProfileSession>> artistProfileSessionByMediaId =
            new ConcurrentHashMap<>();
    private volatile int artistProfileHookCount = 0;

    // Compose PathRoomViewModel (room2) StateFlow -> a$c refresh cache
    private static final Pattern PATH_ROOM_ARTIST_ID_PATTERN =
            Pattern.compile("/artists/([0-9]+)(?:/|$|\\?)");
    private static final long PATH_ROOM_REFRESH_DEBOUNCE_MS = 80L;
    private static final long PATH_ROOM_REFRESH_RETRY_MS = 120L;
    private static final int MAX_PATH_ROOM_REFRESH_RETRIES = 5;
    private volatile Method pathRoomGetUiStateFlowMethod;
    private volatile Field pathRoomInnerFlowField;
    private volatile Method pathRoomMutableFlowGetMethod;
    private volatile Method pathRoomMutableFlowSetMethod;
    private volatile Class<?> pathRoomSuccessStateCls;
    private volatile Constructor<?> pathRoomSuccessStateCtor;
    private volatile Field[] pathRoomSuccessStateFields;
    private volatile int pathRoomListFieldIndex = 3;
    private final Map<Object, ArtistProfileSession> pathRoomSessionByEntitiesList =
            Collections.synchronizedMap(new WeakHashMap<>());
    private volatile WeakReference<ArtistProfileSession> latestArtistProfileSessionRef;
    private final Map<Object, Boolean> seenLockupLists =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<Object, Boolean> seenLockupEntities =
            Collections.synchronizedMap(new WeakHashMap<>());

    // PaginatedPathRoomEpoxyController / PathRoomEpoxyController (room.epoxy) handles
    private static final long EPOXY_ROOM_BATCH_DELAY_MS = 24L;
    private static final long EPOXY_ROOM_REFRESH_DEBOUNCE_MS = 80L;
    private volatile Field paginatedRoomViewModelField;
    private volatile Method paginatedRoomVmGetPathMethod;
    private volatile Method paginatedRoomRequestForcedBuildMethod;
    private volatile Method legacyRoomGetViewModelMethod;
    private volatile Method legacyRoomVmGetPathMethod;
    private volatile Method legacyRoomRebuildModelsMethod;

    // Apple Music 7.1.0 library search reverse-lookup handles & state
    private volatile Method svSearchForPatternMethod;
    private volatile Method svVectorSizeMethod;
    private volatile Method svVectorClearMethod;
    private volatile Method svVectorDeallocateMethod;
    private volatile Method searchTransformMethod;
    private volatile Field searchHolderPatternField;
    private volatile Field searchHolderVectorField;
    private volatile Method sectionGetDataMethod;
    private volatile Method sectionSetDataMethod;
    private volatile java.lang.reflect.Constructor<?> sectionDefaultCtor;
    private volatile SectionAccessor[] searchSectionAccessors;
    private final ThreadLocal<Boolean> inExtraLibrarySearch = new ThreadLocal<>();
    private final ThreadLocal<Boolean> inExtraTransform = new ThreadLocal<>();
    private final Object pendingSearchLock = new Object();
    private final Map<IdentityKey, PendingExtraSearch> pendingExtraSearches = new LinkedHashMap<>();

    // Diagnostics counters
    private volatile int corePolicyHookCount = 0;
    private volatile int langHookCount = 0;
    private volatile int cacheHookCount = 0;
    private volatile int albumHookCount = 0;
    private volatile int libraryHookCount = 0;
    private volatile int searchHookCount = 0;
    private final AtomicLong blockedCount = new AtomicLong(0L);
    private final AtomicLong albumTriggerCount = new AtomicLong(0L);
    private final AtomicLong libraryTriggerCount = new AtomicLong(0L);
    private final AtomicLong searchHitCount = new AtomicLong(0L);

    TitleScopeHooks(PluginContext context, AtomicReference<ScopeConfig> configRef) {
        this.context = context;
        this.configRef = configRef;
        this.searchIndex = new LibrarySearchIndex(context.getDataDirectory());
    }

    int getCorePolicyHookCount() {
        return corePolicyHookCount;
    }

    int getInstalledHookCount() {
        return langHookCount + cacheHookCount + albumHookCount + libraryHookCount + artistProfileHookCount + searchHookCount;
    }

    int getSearchHookCount() {
        return searchHookCount;
    }

    int getSearchIndexSize() {
        return searchIndex.size();
    }

    long getSearchHitCount() {
        return searchHitCount.get();
    }

    int getLangHookCount() {
        return langHookCount;
    }

    int getCacheHookCount() {
        return cacheHookCount;
    }

    int getAlbumHookCount() {
        return albumHookCount;
    }

    int getLibraryHookCount() {
        return libraryHookCount;
    }

    long getBlockedCount() {
        return blockedCount.get();
    }

    long getAlbumTriggerCount() {
        return albumTriggerCount.get();
    }

    long getLibraryTriggerCount() {
        return libraryTriggerCount.get();
    }

    boolean isBridgeReady() {
        return bridgeCaptured && bridgeHandles != null;
    }

    void onConfigChanged() {
        ScopeConfig cfg = configRef.get();
        if (!cfg.allowJapanese || !cfg.restoreJapaneseHanTitles) {
            japaneseAlbumTrackIds.clear();
        }
        BridgeHandles handles = bridgeHandles;
        if (handles != null) {
            purgeLockFreeStoreMaps(handles, cfg);
        }
        List<LibraryDetailsSession> activeLibSessions = new ArrayList<>();
        synchronized (librarySessionsByFragment) {
            for (LibraryDetailsSession session : librarySessionsByFragment.values()) {
                if (session != null && !session.destroyed) {
                    session.lastScheduledAtMs.clear();
                    session.scheduleAttempts.clear();
                    session.directAlbumResolveIds.clear();
                    session.lastVisibleKeepAliveAtMs = 0L;
                    session.lastAppliedSignatureByBinding.clear();
                    session.lastAppliedSignatureByMediaId.clear();
                    session.lastAppliedSignatureByItem.clear();
                    session.pendingRebindMediaIds.clear();
                    activeLibSessions.add(session);
                }
            }
        }
        List<LibraryEpoxySession> activeEpoxySessions = new ArrayList<>();
        synchronized (libraryEpoxySessionsByController) {
            for (LibraryEpoxySession session : libraryEpoxySessionsByController.values()) {
                if (session != null) {
                    session.triggeredResolveIds.clear();
                    session.lastAppliedSignatureById.clear();
                    activeEpoxySessions.add(session);
                }
            }
        }
        if (!activeEpoxySessions.isEmpty()) {
            Handler h = getMainHandler();
            h.post(() -> {
                for (LibraryEpoxySession session : activeEpoxySessions) {
                    reprocessLibraryEpoxySessionFromController(session);
                }
            });
        }
        List<ArtistSortState> states = new ArrayList<>();
        synchronized (artistSortStatesByDbi) {
            states.addAll(artistSortStatesByDbi.values());
        }
        if (!states.isEmpty()) {
            Handler h = getMainHandler();
            h.post(() -> {
                for (ArtistSortState state : states) {
                    if (state != null && state.active) {
                        applyArtistSortConfigChange(state, activeLibSessions, cfg.optimizeArtistSorting);
                    }
                }
            });
        }
    }

    void installAll() {
        ClassLoader amppLoader = AmppPlugin.class.getClassLoader();
        ClassLoader hostLoader = context.getHostClassLoader();

        searchIndex.loadAsync();
        initPreCachedHandles(amppLoader, hostLoader);
        installScopePolicyHooks(amppLoader);
        installSelfClosingBridgeCapture(amppLoader);
        installCollection2AlbumHooks(amppLoader, hostLoader);
        installLibraryDetailsHooks(hostLoader);
        installLibraryMainEpoxyHooks(hostLoader);
        installLibraryComposeHooks(hostLoader);
        installArtistProfileHooks(hostLoader);
        installLibraryArtistSortHooks(hostLoader);
        installLibrarySearchHooks(hostLoader);

        context.log(
                "TitleScopeHooks v1.4.3 (SDK v" + PluginContext.API_VERSION
                        + ") installed total=" + getInstalledHookCount()
                        + " (core=" + corePolicyHookCount
                        + ", lang=" + langHookCount
                        + ", cache=" + cacheHookCount
                        + ", album=" + albumHookCount
                        + ", lib=" + libraryHookCount
                        + ", libEpoxy=" + libraryEpoxyHookCount
                        + ", libCompose=" + libraryComposeHookCount
                        + ", artistProfile=" + artistProfileHookCount
                        + ", search=" + searchHookCount
                        + ", vdbGet=" + (vdbGetBindingMethod != null)
                        + ", vdbInv=" + (vdbInvalidateAllMethod != null)
                        + ", vdbExec=" + (vdbExecutePendingMethod != null)
                        + ", libRv=" + (libFragRecyclerField != null)
                        + ", views=" + (mediaEntityGetViewsMethod != null)
                        + ", sortedViews=" + (albumVmGetSortedViewsMethod != null)
                        + ", artistSort=" + (dbiGetSectionsMethod != null && r9bBuildSectionHeadersMethod != null)
                        + ", refreshState=" + (vmRefreshStateMethod != null)
                        + ")",
                null
        );
    }

    void closeAll() {
        closeCaptureRegistrations();
        List<LibraryDetailsSession> activeLibrarySessions = new ArrayList<>();
        synchronized (librarySessionsByFragment) {
            activeLibrarySessions.addAll(librarySessionsByFragment.values());
            librarySessionsByFragment.clear();
        }
        for (LibraryDetailsSession session : activeLibrarySessions) {
            detachSessionInternal(session);
        }
        librarySessionsByRecyclerView.clear();
        librarySessionByMediaId.clear();
        List<LibraryEpoxySession> activeEpoxySessions = new ArrayList<>();
        synchronized (libraryEpoxySessionsByController) {
            activeEpoxySessions.addAll(libraryEpoxySessionsByController.values());
            libraryEpoxySessionsByController.clear();
        }
        Handler mainHandler = getMainHandler();
        for (LibraryEpoxySession session : activeEpoxySessions) {
            cancelLibraryEpoxySession(mainHandler, session);
        }
        libraryEpoxySessionByMediaId.clear();
        synchronized (artistProfileSessionsByOwner) {
            artistProfileSessionsByOwner.clear();
        }
        artistProfileSessionByMediaId.clear();
        profileStateEntityFieldByClass.clear();
        checkedProfileStateClasses.clear();
        artistSortStatesByDbi.clear();
        artistSortStatesByDataSource.clear();
        hookedArtistDbiClasses.clear();
        recyclerAccessorByFragClass.clear();
        for (int i = registrations.size() - 1; i >= 0; i--) {
            try {
                registrations.get(i).close();
            } catch (Throwable ignored) {
            }
        }
        registrations.clear();
        List<Collection2AlbumSession> activeCollection2Sessions = new ArrayList<>();
        synchronized (collection2SessionsByVm) {
            activeCollection2Sessions.addAll(collection2SessionsByVm.values());
            collection2SessionsByVm.clear();
        }
        BridgeHandles activeHandles = bridgeHandles;
        for (Collection2AlbumSession session : activeCollection2Sessions) {
            cancelCollection2Session(activeHandles, session);
        }
        collection2SessionByMediaId.clear();
        westernAlbumTrackIds.clear();
        japaneseAlbumTrackIds.clear();
        bindingCandidateFieldsCache.clear();
        releaseAllPendingSearches();
        searchIndex.close();
        bridgeHandles = null;
        bridgeCaptured = false;
    }

    private void initPreCachedHandles(ClassLoader amppLoader, ClassLoader hostLoader) {
        Class<?> aliasCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ALIAS);
        if (aliasCls != null) {
            aliasLanguageField = AmppReflect.findFieldInHierarchy(aliasCls, "language");
            aliasTitleField = AmppReflect.findFieldInHierarchy(aliasCls, "title");
            aliasArtistField = AmppReflect.findFieldInHierarchy(aliasCls, "artist");
            aliasAlbumField = AmppReflect.findFieldInHierarchy(aliasCls, "album");
        }

        Class<?> appCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_APP_COORDINATOR);
        if (appCoordCls != null) {
            appCoordResolutionCoordField = AmppReflect.findFieldInHierarchy(appCoordCls, "resolutionCoordinator");
            appCoordLibraryHooksField = AmppReflect.findFieldInHierarchy(appCoordCls, "librarySurfaceHooks");
        }

        Class<?> resCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_COORDINATOR);
        if (resCoordCls != null) {
            resolutionCoordHostField = AmppReflect.findFieldInHierarchy(resCoordCls, "host");
        }

        Class<?> libHooksCls = AmppReflect.loadClassOrNull(amppLoader, CLS_LIBRARY_SURFACE_HOOKS);
        if (libHooksCls != null) {
            libraryHooksHostField = AmppReflect.findFieldInHierarchy(libHooksCls, "host");
        }

        Class<?> regCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_REG_COORDINATOR);
        if (regCoordCls != null) {
            regCoordResolutionCoordField = AmppReflect.findFieldInHierarchy(regCoordCls, "resolutionCoordinator");
        }

        Class<?> baseVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COLLECTION2_BASE_VM);
        if (baseVmCls != null) {
            vmRefreshDataMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "refreshData", 0);
            vmRefreshStateMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "refreshState", 0);
            vmPublishHeaderMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "publishHeader", 0);
            vmGetDataMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "getData", 0);
        }

        Class<?> albumVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_ALBUM_VIEW_MODEL);
        if (albumVmCls != null) {
            albumVmGetSortedViewsMethod = AmppReflect.findMethodInHierarchy(albumVmCls, "getSortedViews", 0);
            albumVmBuildSortedViewsMethod = AmppReflect.findMethodInHierarchy(albumVmCls, "buildSortedViews", 1);
        }

        Class<?> entityCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ENTITY);
        mediaEntityCls = entityCls;
        if (entityCls != null) {
            mediaEntityGetIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "getId", 0);
            mediaEntityCatalogIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "catalogId", 0);
            mediaEntityGetTypeMethod = AmppReflect.findMethodInHierarchy(entityCls, "getType", 0);
            mediaEntityGetPersistentIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "getPersistentId", 0);
            mediaEntityGetMetaMethod = AmppReflect.findMethodInHierarchy(entityCls, "getMeta", 0);
            mediaEntityGetLibraryAttributesMethod = AmppReflect.findMethodInHierarchy(entityCls, "getLibraryAttributes", 0);
            mediaEntityGetRelationshipsMethod = AmppReflect.findMethodInHierarchy(entityCls, "getRelationships", 0);
            mediaEntityGetViewsMethod = AmppReflect.findMethodInHierarchy(entityCls, "getViews", 0);
            mediaEntityGetAttributesMethod = AmppReflect.findMethodInHierarchy(entityCls, "getAttributes", 0);
        }

        Class<?> metaCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_META);
        if (metaCls != null) {
            metaGetFormerIdsMethod = AmppReflect.findMethodInHierarchy(metaCls, "getFormerIds", 0);
            metaGetCatalogIdsMethod = AmppReflect.findMethodInHierarchy(metaCls, "getCatalogIds", 0);
        }

        Class<?> albumLibCls = AmppReflect.loadClassOrNull(hostLoader, CLS_ALBUM_LIBRARY_ATTRIBUTES);
        if (albumLibCls != null) {
            albumLibAttrsGetStoreIdMethod = AmppReflect.findMethodInHierarchy(albumLibCls, "getStoreId", 0);
        }

        Class<?> libAttrsCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_ATTRIBUTES);
        if (libAttrsCls != null) {
            libAttrsGetCloudIdMethod = AmppReflect.findMethodInHierarchy(libAttrsCls, "getCloudId", 0);
        }

        Class<?> itemLibCls = AmppReflect.loadClassOrNull(hostLoader, CLS_ITEM_LIBRARY_ATTRIBUTES);
        if (itemLibCls != null) {
            itemLibAttrsGetAssetAdamIdMethod = AmppReflect.findMethodInHierarchy(itemLibCls, "getAssetAdamId", 0);
            itemLibAttrsGetPlaybackIdMethod = AmppReflect.findMethodInHierarchy(itemLibCls, "getPlaybackId", 0);
        }

        Class<?> relCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_RELATIONSHIP);
        if (relCls != null) {
            relationshipGetEntitiesMethod = AmppReflect.findMethodInHierarchy(relCls, "getEntities", 0);
            relationshipSetEntitiesMethod = AmppReflect.findMethodInHierarchy(relCls, "setEntities", 1);
            relationshipGetTitleMethod = AmppReflect.findMethodInHierarchy(relCls, "getTitle", 0);
            relationshipSetTitleMethod = AmppReflect.findMethodInHierarchy(relCls, "setTitle", 1);
        }

        Class<?> attrCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ATTRIBUTES);
        if (attrCls != null) {
            attributesGetNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getName", 0);
            attributesSetNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setName", 1);
            attributesGetArtistNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getArtistName", 0);
            attributesSetArtistNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setArtistName", 1);
            attributesGetAlbumNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getAlbumName", 0);
            attributesSetAlbumNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setAlbumName", 1);
            attributesGetIsrcMethod = AmppReflect.findMethodInHierarchy(attrCls, "getIsrc", 0);
            attributesGetGenreNamesMethod = AmppReflect.findMethodInHierarchy(attrCls, "getGenreNames", 0);
            attributesGetGenreNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getGenreName", 0);
            attributesGetDiscNumberMethod = AmppReflect.findMethodInHierarchy(attrCls, "getDiscNumber", 0);
            attributesGetTrackNumberMethod = AmppReflect.findMethodInHierarchy(attrCls, "getTrackNumber", 0);
            attributesGetKindMethod = AmppReflect.findMethodInHierarchy(attrCls, "getKind", 0);
        }

        recyclerViewCls = AmppReflect.loadClassOrNull(hostLoader, CLS_RECYCLER_VIEW);
        if (recyclerViewCls != null) {
            recyclerGetAdapterMethod = AmppReflect.findMethodInHierarchy(recyclerViewCls, "getAdapter", 0);
            if (recyclerGetAdapterMethod != null) {
                Class<?> adapterBaseCls = recyclerGetAdapterMethod.getReturnType();
                initAdapterNotifyHandles(adapterBaseCls);
            }
        }

        libDetailsFragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_DETAILS_PAGE_FRAGMENT);
        Class<?> fastScrollerCls = AmppReflect.loadClassOrNull(hostLoader, CLS_FAST_SCROLLER);
        if (fastScrollerCls != null) {
            fastScrollerSetSectionsDataMethod = AmppReflect.findMethodInHierarchy(fastScrollerCls, "setSectionsData", 1);
        }
        if (libDetailsFragCls != null) {
            libFragRecyclerField = findRecyclerFieldOnFragment(libDetailsFragCls, recyclerViewCls);
            libFragRefreshAdapterMethod = AmppReflect.findMethodInHierarchy(libDetailsFragCls, "refreshAdapter", 1);
            if (fastScrollerCls != null) {
                libFragFastScrollerField = findFieldOfType(libDetailsFragCls, fastScrollerCls);
            }
        }

        Class<?> libDetailsVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_DETAILS_VIEW_MODEL);
        if (libDetailsVmCls != null) {
            libDetailsVmIsShowAlbumsListMethod = AmppReflect.findMethodInHierarchy(
                    libDetailsVmCls, "isShowAlbumsListForContentType", 0);
        }

        viewDataBindingCls = AmppReflect.loadClassOrNull(hostLoader, CLS_VIEW_DATA_BINDING);
        if (viewDataBindingCls != null) {
            vdbGetBindingMethod = findViewDataBindingGetter(viewDataBindingCls);
            vdbInvalidateAllMethod = findViewDataBindingInvalidateAll(viewDataBindingCls);
            vdbExecutePendingMethod = findViewDataBindingExecutePending(viewDataBindingCls);
        }

        collectionItemViewCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COLLECTION_ITEM_VIEW);
        commonHeaderItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COMMON_HEADER_ITEM);
        Class<?> baseContentItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_BASE_CONTENT_ITEM);
        Class<?> basePlaybackItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_BASE_PLAYBACK_ITEM);
        modelSongCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_SONG);
        modelAlbumCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_ALBUM);
        Class<?> albumCollectionItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_ALBUM_COLLECTION_ITEM);
        modelAlbumCollectionItemCls = albumCollectionItemCls;
        modelArtistItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_ARTIST_ITEM);
        modelMusicVideoCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_MUSIC_VIDEO);

        Class<?> typed5Cls = AmppReflect.loadClassOrNull(hostLoader, CLS_TYPED5_EPOXY_CONTROLLER);
        if (typed5Cls != null) {
            typed5SetDataMethod = AmppReflect.findMethodInHierarchy(typed5Cls, "setData", 5);
            Field[] fields = new Field[5];
            boolean allPresent = true;
            for (int i = 0; i < 5; i++) {
                fields[i] = AmppReflect.findFieldInHierarchy(typed5Cls, "data" + (i + 1));
                if (fields[i] == null) {
                    allPresent = false;
                }
            }
            if (allPresent) {
                typed5DataFields = fields;
            }
        }

        if (albumCollectionItemCls != null) {
            albumItemGetCloudIdMethod = AmppReflect.findMethodInHierarchy(albumCollectionItemCls, "getCloudId", 0);
            albumItemGetGenreNameMethod = AmppReflect.findMethodInHierarchy(albumCollectionItemCls, "getGenreName", 0);
        }
        if (modelArtistItemCls != null) {
            artistItemGetCloudIdMethod = AmppReflect.findMethodInHierarchy(modelArtistItemCls, "getCloudId", 0);
        }
        if (basePlaybackItemCls != null) {
            itemGetSubscriptionStoreIdMethod = AmppReflect.findMethodInHierarchy(basePlaybackItemCls, "getSubscriptionStoreId", 0);
            itemSetCollectionNameMethod = AmppReflect.findMethodInHierarchy(basePlaybackItemCls, "setCollectionName", 1);
        }
        if (baseContentItemCls != null) {
            itemGetTitleMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getTitle", 0);
            itemGetArtistNameMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getArtistName", 0);
            itemGetIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getId", 0);
            itemGetAssetAdamIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getAssetAdamId", 0);
            itemGetReportingAdamIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getReportingAdamId", 0);
            itemGetPersistentIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getPersistentId", 0);
            itemSetTitleMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "setTitle", 1);
            itemSetArtistNameMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "setArtistName", 1);
            itemSetSubTitleMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "setSubTitle", 1);
            itemNotifyChangeMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "notifyChange", 0);
        }
        if (basePlaybackItemCls != null) {
            itemGetCollectionNameMethod = AmppReflect.findMethodInHierarchy(basePlaybackItemCls, "getCollectionName", 0);
        }
        if (itemSetSubTitleMethod == null && collectionItemViewCls != null) {
            itemSetSubTitleMethod = AmppReflect.findMethodInHierarchy(collectionItemViewCls, "setSubTitle", 1);
        }
        if (modelSongCls != null) {
            songSubTitleField = AmppReflect.findFieldInHierarchy(modelSongCls, "subTitle");
        }
    }

    private void initAdapterNotifyHandles(Class<?> adapterBaseCls) {
        if (adapterBaseCls == null || adapterBaseCls == Object.class) {
            return;
        }
        Method direct = AmppReflect.findMethodInHierarchy(adapterBaseCls, "notifyDataSetChanged", 0);
        if (direct != null && direct.getReturnType() == void.class) {
            adapterNotifyDataSetChangedMethod = direct;
            return;
        }
        // Structural discovery via android.database.Observable (never obfuscated by R8).
        for (Field f : adapterBaseCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            if (Observable.class.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                adapterObservableField = f;
                for (Method m : f.getType().getDeclaredMethods()) {
                    if (Modifier.isStatic(m.getModifiers()) || m.isBridge() || m.isSynthetic()) {
                        continue;
                    }
                    if (m.getParameterCount() == 0 && m.getReturnType() == void.class) {
                        m.setAccessible(true);
                        observableNotifyChangedMethod = m;
                        break;
                    }
                }
                if (observableNotifyChangedMethod != null) {
                    return;
                }
            }
        }
        // Secondary fallback: sole public final void () method on RecyclerView.Adapter.
        Method candidate = null;
        for (Method m : adapterBaseCls.getDeclaredMethods()) {
            int mods = m.getModifiers();
            if (!Modifier.isStatic(mods)
                    && Modifier.isPublic(mods)
                    && Modifier.isFinal(mods)
                    && !m.isBridge()
                    && !m.isSynthetic()
                    && m.getParameterCount() == 0
                    && m.getReturnType() == void.class) {
                if (candidate != null) {
                    candidate = null;
                    break;
                }
                candidate = m;
            }
        }
        if (candidate != null) {
            candidate.setAccessible(true);
            adapterNotifyDataSetChangedMethod = candidate;
        }
    }

    private static Field findFieldOfType(Class<?> ownerCls, Class<?> targetType) {
        Class<?> current = ownerCls;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && targetType.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    return f;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private static Field findRecyclerFieldOnFragment(Class<?> fragmentCls, Class<?> recyclerViewCls) {
        Field fallback = null;
        Class<?> current = fragmentCls;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Class<?> type = f.getType();
                String typeName = type.getName();
                if (CLS_SAFE_RECYCLER_VIEW.equals(typeName)) {
                    f.setAccessible(true);
                    return f;
                }
                if (fallback == null
                        && ViewGroup.class.isAssignableFrom(type)
                        && (typeName.endsWith("RecyclerView")
                                || (recyclerViewCls != null && recyclerViewCls.isAssignableFrom(type)))) {
                    f.setAccessible(true);
                    fallback = f;
                }
            }
            current = current.getSuperclass();
        }
        return fallback;
    }

    private static Method findViewDataBindingGetter(Class<?> vdbCls) {
        Method direct = AmppReflect.findMethod(vdbCls, "getBinding", 1);
        if (direct != null && Modifier.isStatic(direct.getModifiers())) {
            Class<?>[] p = direct.getParameterTypes();
            if (p.length == 1 && View.class.isAssignableFrom(p[0]) && vdbCls.isAssignableFrom(direct.getReturnType())) {
                return direct;
            }
        }
        for (Method m : vdbCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.isBridge() || m.isSynthetic()) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 1 && p[0] == View.class && m.getReturnType() == vdbCls) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Method findViewDataBindingInvalidateAll(Class<?> vdbCls) {
        Method direct = AmppReflect.findMethod(vdbCls, "invalidateAll", 0);
        if (direct != null && direct.getReturnType() == void.class) {
            return direct;
        }
        Method obf = AmppReflect.findMethod(vdbCls, "w", 0);
        if (obf != null && obf.getReturnType() == void.class && Modifier.isAbstract(obf.getModifiers())) {
            return obf;
        }
        return null;
    }

    private static Method findViewDataBindingExecutePending(Class<?> vdbCls) {
        Method direct = AmppReflect.findMethod(vdbCls, "executePendingBindings", 0);
        if (direct != null && direct.getReturnType() == void.class) {
            return direct;
        }
        Method obf = AmppReflect.findMethod(vdbCls, "n", 0);
        if (obf != null && obf.getReturnType() == void.class
                && Modifier.isPublic(obf.getModifiers())
                && Modifier.isFinal(obf.getModifiers())) {
            return obf;
        }
        return null;
    }

    private boolean registerIntercept(Method method, int priority, PluginInterceptor interceptor) {
        if (method == null) {
            return false;
        }
        PluginRegistration reg = context.getHooks().intercept(method, priority, false, interceptor);
        registrations.add(reg);
        return true;
    }

    private boolean registerObserve(Method method, PluginObserver observer) {
        return registerObserve(method, PluginHooks.PRIORITY_DEFAULT, observer);
    }

    private boolean registerObserve(Method method, int priority, PluginObserver observer) {
        if (method == null) {
            return false;
        }
        PluginRegistration reg = context.getHooks().observe(method, priority, observer);
        registrations.add(reg);
        return true;
    }

    private boolean registerObserveExecutable(Executable executable, PluginObserver observer) {
        if (executable == null) {
            return false;
        }
        PluginRegistration reg = context.getHooks().observe(executable, PluginHooks.PRIORITY_DEFAULT, observer);
        registrations.add(reg);
        return true;
    }

    private boolean isAliasObjectAllowedFast(ScopeConfig cfg, Object alias) {
        if (alias == null) {
            return true;
        }
        String language = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
        String title = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        return cfg.isAliasAllowed(language, title, artist);
    }

    // -------------------------------------------------------------------------
    // 1. Low-frequency Language & Cache Policy Hooks (5 SDK v2 interceptors)
    // -------------------------------------------------------------------------

    private void installScopePolicyHooks(ClassLoader amppLoader) {
        Class<?> companionCls = AmppReflect.loadClassOrNull(amppLoader, CLS_CATALOG_RESOLVER_COMPANION);
        if (companionCls != null) {
            // Hook 1: storefrontForOriginalLanguage(String)
            // Gatekeeper for supportedOriginalLanguageOrNull, canonicalCachedOriginalAlias,
            // AppleOriginalMetadataCache SQLite/SharedPreferences reads, and original entity queries.
            for (Method m : AmppReflect.findMethods(companionCls, "storefrontForOriginalLanguage", 1)) {
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    boolean overrideResult = false;
                    String replacement = null;
                    try {
                        Object arg0 = chain.getArg(0);
                        if (arg0 instanceof String) {
                            String lang = (String) arg0;
                            if (ScopeConfig.isEnglishLanguage(lang)) {
                                overrideResult = true;
                                if (configRef.get().allowEnglish) {
                                    replacement = "us";
                                } else {
                                    blockedCount.incrementAndGet();
                                    replacement = null;
                                }
                            } else if (!configRef.get().isLanguageAllowed(lang)) {
                                blockedCount.incrementAndGet();
                                overrideResult = true;
                                replacement = null;
                            }
                        }
                    } catch (Throwable err) {
                        context.log("storefrontForOriginalLanguage filter error", err);
                    }
                    if (overrideResult) {
                        return replacement;
                    }
                    return chain.proceed();
                })) {
                    cacheHookCount++;
                    corePolicyHookCount++;
                }
            }

            // Hook 2: isAcceptableOriginalAlias(Alias, String)
            // Filters pre-warmed memoryCache entries in AppleOriginalMetadataCache.
            for (Method m : AmppReflect.findMethods(companionCls, "isAcceptableOriginalAlias", 2)) {
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    boolean reject = false;
                    try {
                        ScopeConfig cfg = configRef.get();
                        if (cfg.filterCachedAliases) {
                            Object alias = chain.getArg(0);
                            Object rawSourceLang = chain.getArg(1);
                            String sourceLang = rawSourceLang instanceof String ? (String) rawSourceLang : null;
                            if ((sourceLang != null && !cfg.isLanguageAllowed(sourceLang))
                                    || (alias != null && !isAliasObjectAllowedFast(cfg, alias))) {
                                blockedCount.incrementAndGet();
                                reject = true;
                            }
                        }
                    } catch (Throwable err) {
                        context.log("isAcceptableOriginalAlias filter error", err);
                    }
                    if (reject) {
                        return Boolean.FALSE;
                    }
                    return chain.proceed();
                })) {
                    cacheHookCount++;
                    corePolicyHookCount++;
                }
            }

            // Hook 3: languageTagsForOriginalMetadata(4-arg)
            for (Method m : AmppReflect.findMethods(companionCls, "languageTagsForOriginalMetadata", 4)) {
                if (!List.class.isAssignableFrom(m.getReturnType())) {
                    continue;
                }
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    String genre = null;
                    Object catalogGenresObj = null;
                    String isrc = null;
                    Object artistLanguagesObj = null;
                    try {
                        Object arg0 = chain.getArg(0);
                        genre = arg0 instanceof String ? (String) arg0 : null;
                        catalogGenresObj = chain.getArg(1);
                        Object arg2 = chain.getArg(2);
                        isrc = arg2 instanceof String ? (String) arg2 : null;
                        artistLanguagesObj = chain.getArg(3);
                    } catch (Throwable err) {
                        context.log("languageTagsForOriginalMetadata arg read error", err);
                    }
                    Object res = chain.proceed();
                    try {
                        if (!(res instanceof List<?>)) {
                            return res;
                        }
                        List<?> rawList = (List<?>) res;
                        ScopeConfig cfg = configRef.get();
                        if (rawList.isEmpty()) {
                            boolean hasNonEnArtistLang = false;
                            if (artistLanguagesObj instanceof Collection<?>) {
                                for (Object langItem : (Collection<?>) artistLanguagesObj) {
                                    if (langItem instanceof String) {
                                        String al = ((String) langItem).trim();
                                        if (!al.isEmpty() && !ScopeConfig.isEnglishLanguage(al)) {
                                            hasNonEnArtistLang = true;
                                            break;
                                        }
                                    }
                                }
                            }
                            if (cfg.allowEnglish
                                    && !hasNonEnArtistLang
                                    && ScopeConfig.isWesternIsrc(isrc)
                                    && !hasCjkOrAsianGenre(genre, catalogGenresObj)) {
                                return Collections.singletonList("en-US");
                            }
                            return res;
                        }
                        List<Object> filtered = null;
                        for (int i = 0; i < rawList.size(); i++) {
                            Object item = rawList.get(i);
                            boolean allowed = item != null && cfg.isLanguageAllowed(item.toString());
                            if (!allowed && filtered == null) {
                                filtered = new ArrayList<>(rawList.size());
                                for (int j = 0; j < i; j++) {
                                    filtered.add(rawList.get(j));
                                }
                            } else if (allowed && filtered != null) {
                                filtered.add(item);
                            }
                        }
                        if (filtered != null) {
                            blockedCount.addAndGet(rawList.size() - filtered.size());
                            return filtered;
                        }
                    } catch (Throwable err) {
                        context.log("languageTagsForOriginalMetadata filter error", err);
                    }
                    return res;
                })) {
                    langHookCount++;
                    corePolicyHookCount++;
                }
            }

            // Hook 5: isConfidentOriginalSongAlias(Alias, String, String)
            // Accepts en-US aliases only when replacing Han artist/title with Latin letters.
            for (Method m : AmppReflect.findMethods(companionCls, "isConfidentOriginalSongAlias", 3)) {
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    boolean overrideResult = false;
                    boolean accepted = false;
                    try {
                        ScopeConfig cfg = configRef.get();
                        Object alias = chain.getArg(0);
                        if (alias != null) {
                            String lang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
                            Object rawLocTitle = chain.getArg(1);
                            String localizedTitle = rawLocTitle instanceof String ? (String) rawLocTitle : null;
                            if (cfg.allowEnglish && ScopeConfig.isEnglishLanguage(lang)) {
                                String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
                                String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
                                String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
                                Object rawLocArtist = chain.getArg(2);
                                String localizedArtist = rawLocArtist instanceof String ? (String) rawLocArtist : null;
                                accepted = ScopeConfig.isConfidentEnglishSongAlias(
                                        aliasTitle, aliasArtist, aliasAlbum, localizedTitle, localizedArtist
                                );
                                overrideResult = true;
                            } else if (ScopeConfig.isJapaneseLanguage(lang)
                                    && ScopeConfig.isSuspiciousJapaneseLatinFallback(
                                            lang,
                                            AmppReflect.getStringFieldFast(aliasTitleField, alias),
                                            localizedTitle)) {
                                accepted = false;
                                overrideResult = true;
                            } else if (cfg.allowJapanese
                                    && ScopeConfig.isJapaneseLanguage(lang)
                                    && ScopeConfig.isConfidentJapaneseArtistRestoreAlias(
                                            AmppReflect.getStringFieldFast(aliasTitleField, alias),
                                            AmppReflect.getStringFieldFast(aliasArtistField, alias),
                                            localizedTitle,
                                            chain.getArg(2) instanceof String ? (String) chain.getArg(2) : null)) {
                                accepted = true;
                                overrideResult = true;
                            } else if (cfg.romajiOnly
                                    && localizedTitle != null
                                    && ScopeConfig.containsHan(localizedTitle)
                                    && !ScopeConfig.containsKana(localizedTitle)
                                    && !ScopeConfig.containsHangul(localizedTitle)) {
                                if (ScopeConfig.isJapaneseLanguage(lang)) {
                                    if (!cfg.allowJapanese || !cfg.restoreJapaneseHanTitles) {
                                        accepted = false;
                                        overrideResult = true;
                                    }
                                } else if (!ScopeConfig.isEnglishLanguage(lang)) {
                                    accepted = false;
                                    overrideResult = true;
                                }
                            }
                        }
                    } catch (Throwable err) {
                        context.log("isConfidentOriginalSongAlias filter error", err);
                    }
                    if (overrideResult) {
                        return Boolean.valueOf(accepted);
                    }
                    return chain.proceed();
                })) {
                    langHookCount++;
                    corePolicyHookCount++;
                }
            }
        } else {
            context.log("Target not found: " + CLS_CATALOG_RESOLVER_COMPANION, null);
        }

        // Hook 4: shouldProbeCjkOriginalMetadata(4-arg) - Romaji-only title check
        Class<?> policyCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ORIGINAL_POLICY);
        if (policyCls != null) {
            for (Method m : AmppReflect.findMethods(policyCls, "shouldProbeCjkOriginalMetadata", 4)) {
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    boolean skipProbe = false;
                    try {
                        ScopeConfig cfg = configRef.get();
                        if (cfg.romajiOnly) {
                            Object arg0 = chain.getArg(0);
                            Object arg1 = chain.getArg(1);
                            String mediaId = arg0 instanceof String ? ((String) arg0).trim() : null;
                            String title = arg1 instanceof String ? (String) arg1 : null;
                            if (title != null && ScopeConfig.containsCjkKanaOrHangul(title)) {
                                Object arg2 = chain.getArg(2);
                                Object arg3 = chain.getArg(3);
                                String artist = arg2 instanceof String ? (String) arg2 : null;
                                String genre = arg3 instanceof String ? (String) arg3 : null;
                                boolean isAlbumWestern = mediaId != null
                                        && !mediaId.isEmpty()
                                        && westernAlbumTrackIds.contains(mediaId);
                                BridgeHandles bridge = bridgeHandles;
                                String knownArtistLang = bridge != null
                                        ? bridge.lookupKnownOriginalLanguage(null, artist)
                                        : null;
                                boolean inJapaneseAlbumSet = mediaId != null
                                        && !mediaId.isEmpty()
                                        && japaneseAlbumTrackIds.contains(mediaId);
                                boolean isJapaneseContext = inJapaneseAlbumSet
                                        || ScopeConfig.isJapaneseLanguage(knownArtistLang);
                                boolean isKnownNonJaNonEnArtist = !inJapaneseAlbumSet
                                        && !isBlank(knownArtistLang)
                                        && !ScopeConfig.isJapaneseLanguage(knownArtistLang)
                                        && !ScopeConfig.isEnglishLanguage(knownArtistLang);
                                boolean allowJapaneseHan = !isKnownNonJaNonEnArtist
                                        && cfg.shouldProbeJapaneseHanCandidate(
                                                title, artist, genre, isJapaneseContext);
                                boolean allowEnglishHan = !allowJapaneseHan && !isJapaneseContext
                                        && cfg.shouldProbeEnglishCandidate(title, artist, genre, isAlbumWestern);
                                if (!allowJapaneseHan && !allowEnglishHan) {
                                    skipProbe = true;
                                }
                            }
                        }
                    } catch (Throwable err) {
                        context.log("shouldProbeCjkOriginalMetadata filter error", err);
                    }
                    if (skipProbe) {
                        return Boolean.FALSE;
                    }
                    return chain.proceed();
                })) {
                    langHookCount++;
                    corePolicyHookCount++;
                }
            }
        } else {
            context.log("Target not found: " + CLS_ORIGINAL_POLICY, null);
        }

        // Prevent a single Western-distributed release (e.g. DG/London Symphony) from overwriting
        // a known non-English artist's region (e.g. Joe Hisaishi / 久石譲 -> ja-JP) with en-US.
        Class<?> resCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_COORDINATOR);
        if (resCoordCls != null) {
            for (Method m : AmppReflect.findMethods(resCoordCls, "rememberOriginalLanguageForArtist", 2)) {
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    boolean blockWrite = false;
                    try {
                        Object arg0 = chain.getArg(0);
                        Object arg1 = chain.getArg(1);
                        String mediaId = arg0 instanceof String ? (String) arg0 : null;
                        String lang = arg1 instanceof String ? (String) arg1 : null;
                        if (ScopeConfig.isEnglishLanguage(lang) && !isBlank(mediaId)) {
                            BridgeHandles handles = bridgeHandles;
                            String[] rawMeta = resolveRawMetaForMediaId(handles, mediaId);
                            String rawArtist = rawMeta != null && rawMeta.length > 1 ? rawMeta[1] : null;
                            if (ScopeConfig.containsKana(rawArtist) || ScopeConfig.containsHangul(rawArtist)
                                    || resolveKnownNonEnglishLanguageForMedia(handles, mediaId, rawArtist, null) != null) {
                                blockedCount.incrementAndGet();
                                blockWrite = true;
                            }
                        }
                    } catch (Throwable err) {
                        context.log("rememberOriginalLanguageForArtist filter error", err);
                    }
                    if (blockWrite) {
                        return null;
                    }
                    return chain.proceed();
                })) {
                    langHookCount++;
                }
            }
        }
    }

    private void markJapaneseTrackId(String mediaId) {
        if (isBlank(mediaId)) {
            return;
        }
        if (japaneseAlbumTrackIds.size() > MAX_WESTERN_ALBUM_TRACK_IDS) {
            japaneseAlbumTrackIds.clear();
        }
        japaneseAlbumTrackIds.add(mediaId.trim());
    }

    private static boolean hasJapaneseGenre(Collection<String> genres) {
        if (genres == null || genres.isEmpty()) {
            return false;
        }
        for (String g : genres) {
            if (ScopeConfig.isJapaneseGenre(g)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasChineseOrKoreanGenre(Collection<String> genres) {
        if (genres == null || genres.isEmpty()) {
            return false;
        }
        for (String g : genres) {
            if (ScopeConfig.isChineseOrKoreanGenre(g)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCjkOrAsianGenre(String genre, Object catalogGenresObj) {
        if (ScopeConfig.isCjkOrAsianGenre(genre)) {
            return true;
        }
        if (catalogGenresObj instanceof Collection<?>) {
            for (Object item : (Collection<?>) catalogGenresObj) {
                if (item != null && ScopeConfig.isCjkOrAsianGenre(item.toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // 2. Self-closing One-time HleMetadataSurfaceBridge Capture
    // -------------------------------------------------------------------------

    private void installSelfClosingBridgeCapture(ClassLoader amppLoader) {
        Class<?> libHooksCls = AmppReflect.loadClassOrNull(amppLoader, CLS_LIBRARY_SURFACE_HOOKS);
        if (libHooksCls != null) {
            Method regEntity = AmppReflect.findMethod(libHooksCls, "registerEntity", 6);
            if (regEntity != null) {
                PluginRegistration reg = context.getHooks().observe(regEntity, PluginHooks.PRIORITY_DEFAULT, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        tryCaptureBridge(call.getReceiver(), true);
                    }
                });
                libCaptureReg.set(reg);
                registrations.add(reg);
                cacheHookCount++;
            }
        }

        Class<?> resCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_COORDINATOR);
        if (resCoordCls != null) {
            Method scheduleMethod = AmppReflect.findMethod(resCoordCls, "schedule", 3);
            if (scheduleMethod != null) {
                PluginRegistration reg = context.getHooks().observe(scheduleMethod, PluginHooks.PRIORITY_DEFAULT, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        tryCaptureBridge(call.getReceiver(), false);
                    }
                });
                schedCaptureReg.set(reg);
                registrations.add(reg);
                cacheHookCount++;
            }
        }

        Class<?> regCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_REG_COORDINATOR);
        if (regCoordCls != null) {
            Method regPlaybackMethod = AmppReflect.findMethod(regCoordCls, "registerPlaybackItem", 4);
            if (regPlaybackMethod != null) {
                PluginRegistration reg = context.getHooks().observe(regPlaybackMethod, PluginHooks.PRIORITY_DEFAULT, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        try {
                            if (bridgeCaptured) {
                                closeCaptureRegistrations();
                                return;
                            }
                            Object receiver = call.getReceiver();
                            if (receiver == null) {
                                return;
                            }
                            Object resCoord = AmppReflect.getFieldFast(regCoordResolutionCoordField, receiver);
                            if (resCoord != null) {
                                tryCaptureBridge(resCoord, false);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                regCaptureReg.set(reg);
                registrations.add(reg);
                cacheHookCount++;
            }
        }
    }

    private void tryCaptureBridge(Object receiver, boolean fromLibraryHooks) {
        if (bridgeCaptured || receiver == null) {
            closeCaptureRegistrations();
            return;
        }
        if (bridgeCaptureAttempts.incrementAndGet() > MAX_BRIDGE_CAPTURE_ATTEMPTS) {
            closeCaptureRegistrations();
            return;
        }
        Object host = AmppReflect.getFieldFast(
                fromLibraryHooks ? libraryHooksHostField : resolutionCoordHostField,
                receiver
        );
        if (host != null) {
            captureBridgeFromHost(host);
        }
        if (bridgeCaptured) {
            closeCaptureRegistrations();
        }
    }

    private void closeCaptureRegistrations() {
        PluginRegistration r1 = libCaptureReg.getAndSet(null);
        if (r1 != null) {
            try {
                r1.close();
            } catch (Throwable ignored) {
            }
        }
        PluginRegistration r2 = schedCaptureReg.getAndSet(null);
        if (r2 != null) {
            try {
                r2.close();
            } catch (Throwable ignored) {
            }
        }
        PluginRegistration r3 = regCaptureReg.getAndSet(null);
        if (r3 != null) {
            try {
                r3.close();
            } catch (Throwable ignored) {
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Apple Music 7.1.0-1635 collection2 Album Page Auto-Correction
    // -------------------------------------------------------------------------

    private void installCollection2AlbumHooks(ClassLoader amppLoader, ClassLoader hostLoader) {
        Class<?> baseVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COLLECTION2_BASE_VM);
        Class<?> mediaEntityCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ENTITY);
        if (baseVmCls != null && mediaEntityCls != null) {
            for (Method m : AmppReflect.findMethods(baseVmCls, "setData", 1)) {
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 1 && mediaEntityCls.isAssignableFrom(params[0])) {
                    if (registerObserve(m, new PluginObserver() {
                        @Override
                        public void after(PluginObservation call) {
                            try {
                                if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                    return;
                                }
                                final Object vm = call.getReceiver();
                                Object[] args = call.getArguments();
                                final Object entity = (args != null && args.length > 0) ? args[0] : null;
                                if (vm == null || entity == null) {
                                    return;
                                }
                                Object tracksObj = extractTracksArray(entity);
                                Object firstTrack = (tracksObj instanceof Object[] && ((Object[]) tracksObj).length > 0)
                                        ? ((Object[]) tracksObj)[0]
                                        : null;
                                Collection2AlbumSession existing = collection2SessionsByVm.get(vm);
                                if (existing != null && isSameCollection2Snapshot(
                                        existing.albumEntityRef.get(),
                                        entity,
                                        existing.tracksArrayRef.get(),
                                        tracksObj,
                                        existing.firstTrackRef.get(),
                                        firstTrack
                                )) {
                                    return;
                                }
                                final BridgeHandles handles = bridgeHandles;
                                if (handles == null) {
                                    if (loggedNoBridgeWarning.add("no-bridge")) {
                                        context.log("collection2 setData before bridge ready", null);
                                    }
                                    return;
                                }
                                // Lock-free fast-path: apply already-cached original titles synchronously before
                                // handleAlbumResponse emits the merged catalog Album to LiveData.
                                final Map<Object, String[]> preCapturedRaw = new IdentityHashMap<>();
                                final boolean preAppliedAny = preApplyCachedAliasesSync(
                                        handles, configRef.get(), entity, tracksObj, existing, preCapturedRaw
                                );
                                // Post off the heavy async registration/scheduling work so navigation stays 60fps
                                handles.mainHandler.post(() -> {
                                    try {
                                        onCollection2SetDataAsync(handles, vm, entity, preCapturedRaw, preAppliedAny);
                                    } catch (Throwable err) {
                                        context.log("collection2 async setData error", err);
                                    }
                                });
                            } catch (Throwable err) {
                                context.log("collection2 setData observe error", err);
                            }
                        }
                    })) {
                        albumHookCount++;
                    }
                }
            }

            Method onCleared = AmppReflect.findMethodInHierarchy(baseVmCls, "onCleared", 0);
            if (onCleared != null && registerObserve(onCleared, new PluginObserver() {
                @Override
                public void before(PluginObservation call) {
                    try {
                        Object vm = call.getReceiver();
                        if (vm != null) {
                            onCollection2Cleared(vm);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            })) {
                albumHookCount++;
            }
        } else {
            context.log(
                    "collection2 targets missing: baseVm=" + (baseVmCls != null)
                            + ", mediaEntity=" + (mediaEntityCls != null),
                    null
            );
        }

        // Intercept on AppleMetadataOverrideApplicationCoordinator.apply(8)
        // Short-circuits suspicious ja-JP pure-Latin English fallback aliases before AM++ stores or applies them.
        Class<?> appCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_APP_COORDINATOR);
        if (appCoordCls != null) {
            for (Method m : AmppReflect.findMethods(appCoordCls, "apply", 8)) {
                if (registerIntercept(m, PluginHooks.PRIORITY_HIGH, chain -> {
                    String mediaId = null;
                    Object alias = null;
                    boolean originalMetadata = false;
                    boolean blockFallback = false;
                    try {
                        if (!bridgeCaptured) {
                            Object receiver = chain.getThisObject();
                            if (receiver != null) {
                                Object coord = AmppReflect.getFieldFast(appCoordResolutionCoordField, receiver);
                                if (coord != null) {
                                    tryCaptureBridge(coord, false);
                                } else {
                                    Object libHooks = AmppReflect.getFieldFast(appCoordLibraryHooksField, receiver);
                                    if (libHooks != null) {
                                        tryCaptureBridge(libHooks, true);
                                    }
                                }
                            }
                        }
                        Object arg0 = chain.getArg(0);
                        Object arg1 = chain.getArg(1);
                        Object arg4 = chain.getArg(4);
                        Object arg6 = chain.getArg(6);
                        mediaId = arg0 instanceof String ? (String) arg0 : null;
                        alias = arg1;
                        originalMetadata = Boolean.TRUE.equals(arg4);
                        boolean artistOnly = Boolean.TRUE.equals(arg6);
                        if (originalMetadata && !artistOnly && mediaId != null && alias != null) {
                            BridgeHandles handles = bridgeHandles;
                            String[] rawMeta = resolveRawMetaForMediaId(handles, mediaId);
                            String rawTitle = rawMeta != null ? rawMeta[0] : null;
                            String rawArtist = rawMeta != null && rawMeta.length > 1 ? rawMeta[1] : null;
                            if (isConflictingAliasForContext(handles, mediaId, alias, rawTitle, rawArtist, null)) {
                                evictPollutedAliasForId(handles, mediaId, alias, rawTitle, false);
                                String lang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
                                String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
                                String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
                                String effectiveTitle = !isBlank(aliasTitle) ? aliasTitle : aliasAlbum;
                                context.log("Blocked conflicting original alias: id=" + mediaId
                                        + ", lang=" + lang + ", title=" + effectiveTitle
                                        + ", raw=" + rawTitle + "/" + rawArtist, null);
                                blockedCount.incrementAndGet();
                                blockFallback = true;
                            }
                        }
                    } catch (Throwable err) {
                        context.log("apply intercept pre-check error", err);
                    }
                    if (blockFallback) {
                        return null;
                    }
                    Object res = chain.proceed();
                    try {
                        ScopeConfig currentCfg = configRef.get();
                        if ((currentCfg.optimizeAlbumPage || currentCfg.optimizeLibrarySongs)
                                && mediaId != null
                                && alias != null
                                && originalMetadata
                                && isAliasObjectAllowedFast(currentCfg, alias)) {
                            onOriginalOverrideApplied(mediaId, alias);
                        }
                    } catch (Throwable err) {
                        context.log("apply intercept post error", err);
                    }
                    return res;
                })) {
                    albumHookCount++;
                }
            }
        }
    }

    private boolean preApplyCachedAliasesSync(
            BridgeHandles handles,
            ScopeConfig cfg,
            Object albumEntity,
            Object tracksObj,
            Collection2AlbumSession prevSession,
            Map<Object, String[]> preCapturedRaw
    ) {
        if (handles == null || cfg == null || albumEntity == null
                || !(tracksObj instanceof Object[]) || mediaEntityGetAttributesMethod == null) {
            return false;
        }
        Object[] tracks = (Object[]) tracksObj;
        if (tracks.length == 0 || tracks.length > MAX_SYNC_PREAPPLY_TRACKS) {
            return false;
        }
        boolean anyApplied = false;
        try {
            Object albumAttrs = invokeSafe(mediaEntityGetAttributesMethod, albumEntity);
            String[] albumSnap = handles.attributeSnapshot(albumAttrs);
            String albumName = albumSnap != null && !isBlank(albumSnap[0])
                    ? albumSnap[0]
                    : invokeString(attributesGetNameMethod, albumAttrs);
            String albumArtist = albumSnap != null && !isBlank(albumSnap[1])
                    ? albumSnap[1]
                    : invokeString(attributesGetArtistNameMethod, albumAttrs);
            if (preCapturedRaw != null) {
                preCapturedRaw.put(albumEntity, new String[]{albumName, albumArtist, albumName});
            }

            String albumMediaId = resolveEntityMediaId(handles, albumEntity);
            Set<String> albumAltIds = collectAlternateEntityMediaIds(handles, albumEntity, albumMediaId);
            if (prevSession != null && prevSession.albumMediaId != null
                    && !prevSession.albumMediaId.equals(albumMediaId)) {
                albumAltIds.add(prevSession.albumMediaId);
            }
            boolean sameAlbumForCarry = prevSession != null && isSameAlbumForSlotCarry(
                    prevSession.albumMediaId,
                    prevSession.rawAlbumName,
                    albumMediaId,
                    albumAltIds,
                    albumName
            );
            if (albumMediaId != null) {
                Object albumAlias = lookupCachedAlbumAlias(handles, cfg, albumMediaId, albumAltIds, false);
                if (albumAlias != null
                        && isAllowedForWesternGuard(albumAlias, albumName, albumArtist)
                        && !isConflictingAliasForContext(handles, albumMediaId, albumAlias, albumName, albumArtist, null)) {
                    if (!handles.hasOriginalMetadata(albumMediaId)) {
                        handles.rememberOriginalMetadata(albumMediaId, albumAlias, true);
                    }
                    if (applyAliasToEntityAttributes(albumEntity, albumAlias, true)) {
                        anyApplied = true;
                    }
                }
            }

            for (Object track : tracks) {
                if (track == null) {
                    continue;
                }
                Object trackAttrs = invokeSafe(mediaEntityGetAttributesMethod, track);
                String[] trackSnap = handles.attributeSnapshot(trackAttrs);
                String rawTitle = trackSnap != null && !isBlank(trackSnap[0])
                        ? trackSnap[0]
                        : invokeString(attributesGetNameMethod, trackAttrs);
                String rawArtist = trackSnap != null && !isBlank(trackSnap[1])
                        ? trackSnap[1]
                        : invokeString(attributesGetArtistNameMethod, trackAttrs);
                String rawAlbum = trackSnap != null && !isBlank(trackSnap[2])
                        ? trackSnap[2]
                        : invokeString(attributesGetAlbumNameMethod, trackAttrs);
                if (preCapturedRaw != null) {
                    preCapturedRaw.put(track, new String[]{rawTitle, rawArtist, rawAlbum});
                }

                String trackId = resolveEntityMediaId(handles, track);
                if (trackId == null) {
                    continue;
                }
                String slotKey = extractTrackSlotKey(trackAttrs);
                Set<String> altIds = collectAlternateEntityMediaIds(handles, track, trackId);
                Object songAlias = lookupCachedSongAlias(
                        handles, cfg, trackId, altIds, prevSession, slotKey, rawTitle, false, sameAlbumForCarry
                );
                if (songAlias != null) {
                    if (!handles.hasOriginalMetadata(trackId)) {
                        handles.rememberOriginalMetadata(trackId, songAlias, true);
                    }
                    if (applyAliasToEntityAttributes(track, songAlias, false)) {
                        anyApplied = true;
                    }
                }
            }
            if (preApplyCachedViewAliasesSync(handles, cfg, albumEntity, albumArtist, albumMediaId, albumAltIds, preCapturedRaw)) {
                anyApplied = true;
            }
        } catch (Throwable err) {
            context.log("preApplyCachedAliasesSync error", err);
        }
        return anyApplied;
    }

    private boolean preApplyCachedViewAliasesSync(
            BridgeHandles handles,
            ScopeConfig cfg,
            Object albumEntity,
            String rawAlbumArtist,
            String albumMediaId,
            Set<String> albumAltIds,
            Map<Object, String[]> preCapturedRaw
    ) {
        if (mediaEntityGetViewsMethod == null || relationshipGetEntitiesMethod == null || albumEntity == null) {
            return false;
        }
        Object viewsObj = invokeSafe(mediaEntityGetViewsMethod, albumEntity);
        if (!(viewsObj instanceof Map<?, ?>)) {
            return false;
        }
        Map<?, ?> views = (Map<?, ?>) viewsObj;
        boolean anyApplied = false;
        int visited = 0;

        String correctedAlbumArtist = null;
        if (albumMediaId != null) {
            Object albumAlias = lookupCachedAlbumAlias(handles, cfg, albumMediaId, albumAltIds, false);
            if (albumAlias != null) {
                correctedAlbumArtist = AmppReflect.getStringFieldFast(aliasArtistField, albumAlias);
            }
        }
        if (isBlank(correctedAlbumArtist) && !isBlank(rawAlbumArtist)) {
            Object artistAlias = handles.lookupSharedOriginalArtistAlias(null, rawAlbumArtist);
            if (artistAlias != null && isAliasObjectAllowedFast(cfg, artistAlias)) {
                String candidate = AmppReflect.getStringFieldFast(aliasArtistField, artistAlias);
                if (isBlank(candidate)) {
                    candidate = AmppReflect.getStringFieldFast(aliasTitleField, artistAlias);
                }
                correctedAlbumArtist = candidate;
            }
        }

        for (String viewKey : ALBUM_VIEW_KEYS) {
            Object rel = views.get(viewKey);
            if (rel == null) {
                continue;
            }
            if ("more-by-artist".equals(viewKey)
                    && !isBlank(correctedAlbumArtist)
                    && relationshipGetTitleMethod != null
                    && relationshipSetTitleMethod != null) {
                String rawSectionTitle = invokeString(relationshipGetTitleMethod, rel);
                String updatedTitle = replaceArtistInSectionTitle(rawSectionTitle, rawAlbumArtist, correctedAlbumArtist);
                if (updatedTitle != null && !updatedTitle.equals(rawSectionTitle)) {
                    invokeSafe(relationshipSetTitleMethod, rel, updatedTitle);
                    anyApplied = true;
                }
            }
            Object entitiesObj = invokeSafe(relationshipGetEntitiesMethod, rel);
            if (!(entitiesObj instanceof Object[])) {
                continue;
            }
            for (Object viewEntity : (Object[]) entitiesObj) {
                if (viewEntity == null || visited >= MAX_ALBUM_VIEW_ENTITIES) {
                    continue;
                }
                visited++;
                Object attrs = invokeSafe(mediaEntityGetAttributesMethod, viewEntity);
                if (attrs == null) {
                    continue;
                }
                String[] snap = handles.attributeSnapshot(attrs);
                String rawName = snap != null && !isBlank(snap[0])
                        ? snap[0]
                        : invokeString(attributesGetNameMethod, attrs);
                String rawArtist = snap != null && !isBlank(snap[1])
                        ? snap[1]
                        : invokeString(attributesGetArtistNameMethod, attrs);
                if (preCapturedRaw != null && !preCapturedRaw.containsKey(viewEntity)) {
                    preCapturedRaw.put(viewEntity, new String[]{rawName, rawArtist, rawName});
                }
                String viewId = resolveEntityMediaId(handles, viewEntity);
                if (viewId == null) {
                    continue;
                }
                boolean isAlbumEntity = isAlbumMediaEntity(viewEntity);
                Set<String> altIds = collectAlternateEntityMediaIds(handles, viewEntity, viewId);
                Object cachedAlias = isAlbumEntity
                        ? lookupCachedAlbumAlias(handles, cfg, viewId, altIds, false)
                        : lookupCachedSongAlias(handles, cfg, viewId, altIds, null, null, rawName, false, false);
                if (cachedAlias == null || !isAliasObjectAllowedFast(cfg, cachedAlias)) {
                    continue;
                }
                if (!isAllowedForWesternGuard(cachedAlias, rawName, rawArtist)) {
                    continue;
                }
                if (applyAliasToEntityAttributes(viewEntity, cachedAlias, isAlbumEntity)) {
                    anyApplied = true;
                }
            }
        }
        return anyApplied;
    }

    private boolean isAlbumMediaEntity(Object entity) {
        String type = invokeString(mediaEntityGetTypeMethod, entity);
        if (isBlank(type)) {
            return true;
        }
        String lower = type.toLowerCase(Locale.ROOT);
        return lower.contains("album");
    }

    private boolean isAllowedForWesternGuard(Object alias, String rawTitle, String rawArtist) {
        if (alias == null) {
            return true;
        }
        String lang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
        if (ScopeConfig.isJapaneseLanguage(lang)) {
            String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
            String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
            String effectiveTitle = !isBlank(aliasTitle) ? aliasTitle : aliasAlbum;
            return !ScopeConfig.isSuspiciousJapaneseLatinFallback(lang, effectiveTitle, rawTitle);
        }
        if (!ScopeConfig.isEnglishLanguage(lang)) {
            return true;
        }
        if (ScopeConfig.containsKana(rawTitle) || ScopeConfig.containsHangul(rawTitle)
                || ScopeConfig.containsKana(rawArtist) || ScopeConfig.containsHangul(rawArtist)) {
            return false;
        }
        BridgeHandles handles = bridgeHandles;
        if (handles != null && resolveKnownNonEnglishLanguageForMedia(handles, null, rawArtist, alias) != null) {
            return false;
        }
        if (ScopeConfig.containsHan(rawTitle) || ScopeConfig.containsHan(rawArtist)) {
            String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
            String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
            String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
            String effectiveTitle = !isBlank(aliasTitle) ? aliasTitle : aliasAlbum;
            return ScopeConfig.isWesternRestorationAlias(effectiveTitle, aliasArtist, rawTitle, rawArtist);
        }
        return true;
    }

    private boolean isSuspiciousJapaneseLatinAlias(Object alias, String rawTitle) {
        if (alias == null || isBlank(rawTitle)) {
            return false;
        }
        String lang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
        if (!ScopeConfig.isJapaneseLanguage(lang)) {
            return false;
        }
        String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
        String effectiveTitle = !isBlank(aliasTitle) ? aliasTitle : aliasAlbum;
        return ScopeConfig.isSuspiciousJapaneseLatinFallback(lang, effectiveTitle, rawTitle);
    }

    private String resolveKnownNonEnglishLanguageForMedia(
            BridgeHandles handles,
            String mediaId,
            String rawArtist,
            Object alias
    ) {
        if (!isBlank(mediaId)) {
            WeakReference<Collection2AlbumSession> c2Ref = collection2SessionByMediaId.get(mediaId);
            if (c2Ref != null) {
                Collection2AlbumSession c2 = c2Ref.get();
                if (c2 != null && !c2.cancelled && c2.hasJapaneseTrackMark) {
                    return "ja-JP";
                }
            }
            WeakReference<ArtistProfileSession> artistRef = artistProfileSessionByMediaId.get(mediaId);
            if (artistRef != null) {
                ArtistProfileSession artist = artistRef.get();
                if (artist != null
                        && artist.ownerRef.get() != null
                        && !isBlank(artist.resolvedArtistLang)
                        && !ScopeConfig.isEnglishLanguage(artist.resolvedArtistLang)) {
                    return artist.resolvedArtistLang.trim();
                }
            }
            if (handles != null) {
                Collection<String> assocArtistIds = handles.associatedArtistIds(mediaId);
                for (String artistId : assocArtistIds) {
                    String artistLang = handles.lookupKnownOriginalLanguage(artistId, null);
                    if (!isBlank(artistLang) && !ScopeConfig.isEnglishLanguage(artistLang)) {
                        return artistLang.trim();
                    }
                }
            }
        }
        if (handles != null && !isBlank(rawArtist)) {
            String byRawArtist = handles.lookupKnownOriginalLanguage(null, rawArtist);
            if (!isBlank(byRawArtist) && !ScopeConfig.isEnglishLanguage(byRawArtist)) {
                return byRawArtist.trim();
            }
        }
        if (handles != null && alias != null) {
            String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
            if (!isBlank(aliasArtist)) {
                String byAliasArtist = handles.lookupKnownOriginalLanguage(null, aliasArtist);
                if (!isBlank(byAliasArtist) && !ScopeConfig.isEnglishLanguage(byAliasArtist)) {
                    return byAliasArtist.trim();
                }
            }
        }
        return null;
    }

    private boolean isConflictingAliasForContext(
            BridgeHandles handles,
            String mediaId,
            Object alias,
            String rawTitle,
            String rawArtist,
            String explicitExpectedLang
    ) {
        if (alias == null) {
            return false;
        }
        if (isSuspiciousJapaneseLatinAlias(alias, rawTitle)) {
            return true;
        }
        String aliasLang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
        if (ScopeConfig.isEnglishLanguage(aliasLang)) {
            if (ScopeConfig.isConflictingEnglishAliasForKnownLanguage(aliasLang, explicitExpectedLang)) {
                return true;
            }
            String knownNonEn = resolveKnownNonEnglishLanguageForMedia(handles, mediaId, rawArtist, alias);
            return ScopeConfig.isConflictingEnglishAliasForKnownLanguage(aliasLang, knownNonEn);
        }
        return false;
    }

    private void evictPollutedAlbumForIds(
            BridgeHandles handles,
            String albumMediaId,
            Collection<String> altIds,
            Object rejectedAlias,
            String rawAlbumName
    ) {
        if (handles == null) {
            return;
        }
        evictPollutedAliasForId(handles, albumMediaId, rejectedAlias, rawAlbumName, true);
        if (altIds != null) {
            for (String altId : altIds) {
                evictPollutedAliasForId(handles, altId, rejectedAlias, rawAlbumName, true);
            }
        }
    }

    private void evictPollutedAliasForId(
            BridgeHandles handles,
            String mediaId,
            Object rejectedAlias,
            String rawTitle,
            boolean albumOnly
    ) {
        if (handles == null || isBlank(mediaId)) {
            return;
        }
        Object existingOrig = handles.originalMetadata(mediaId);
        if (existingOrig != null && (existingOrig == rejectedAlias
                || aliasSignature(existingOrig).equals(aliasSignature(rejectedAlias))
                || isSuspiciousJapaneseLatinAlias(existingOrig, rawTitle)
                || isConflictingAliasForContext(handles, mediaId, existingOrig, rawTitle, null, null))) {
            handles.removeOriginalMetadata(mediaId);
            existingOrig = null;
        }
        String rejectedSig = rejectedAlias != null ? aliasSignature(rejectedAlias) : null;
        Object cachedAlbum = handles.cachedOriginalEntityInMemory("ALBUM", mediaId);
        boolean albumPolluted = albumOnly || (cachedAlbum != null
                && ((rejectedSig != null && rejectedSig.equals(aliasSignature(cachedAlbum)))
                    || isSuspiciousJapaneseLatinAlias(cachedAlbum, rawTitle)
                    || isConflictingAliasForContext(handles, mediaId, cachedAlbum, rawTitle, null, null)));
        if (albumPolluted) {
            if (existingOrig != null
                    && aliasHasAlbumTitle(existingOrig)
                    && !isSuspiciousJapaneseLatinAlias(existingOrig, rawTitle)
                    && !isConflictingAliasForContext(handles, mediaId, existingOrig, rawTitle, null, null)) {
                handles.putPersistentOriginalEntity("ALBUM", mediaId, existingOrig);
            } else {
                handles.evictPersistentOriginalEntity("ALBUM", mediaId);
            }
        }
        if (!albumOnly) {
            Object cachedVerified = handles.cachedOriginalEntityInMemory("VERIFIED_SONG", mediaId);
            if (cachedVerified != null
                    && ((rejectedSig != null && rejectedSig.equals(aliasSignature(cachedVerified)))
                        || isSuspiciousJapaneseLatinAlias(cachedVerified, rawTitle)
                        || isConflictingAliasForContext(handles, mediaId, cachedVerified, rawTitle, null, null))) {
                handles.evictPersistentOriginalEntity("VERIFIED_SONG", mediaId);
            }
            Object cachedSong = handles.cachedOriginalEntityInMemory("ENTITY_SONG", mediaId);
            if (cachedSong != null
                    && ((rejectedSig != null && rejectedSig.equals(aliasSignature(cachedSong)))
                        || isSuspiciousJapaneseLatinAlias(cachedSong, rawTitle)
                        || isConflictingAliasForContext(handles, mediaId, cachedSong, rawTitle, null, null))) {
                handles.evictPersistentOriginalEntity("ENTITY_SONG", mediaId);
            }
        }
    }

    private String resolveRawTitleForMediaId(BridgeHandles handles, String mediaId) {
        String[] meta = resolveRawMetaForMediaId(handles, mediaId);
        return meta != null ? meta[0] : null;
    }

    private String[] resolveRawMetaForMediaId(BridgeHandles handles, String mediaId) {
        if (isBlank(mediaId)) {
            return null;
        }
        WeakReference<Collection2AlbumSession> c2Ref = collection2SessionByMediaId.get(mediaId);
        if (c2Ref != null) {
            Collection2AlbumSession c2 = c2Ref.get();
            if (c2 != null && !c2.cancelled) {
                String canonicalId = c2.aliasIdToPrimaryTrackId.get(mediaId);
                String targetId = canonicalId != null ? canonicalId : mediaId;
                if (targetId.equals(c2.albumMediaId) && (!isBlank(c2.rawAlbumName) || !isBlank(c2.rawAlbumArtist))) {
                    return new String[]{c2.rawAlbumName, c2.rawAlbumArtist};
                }
                String[] rawTrack = c2.rawTrackMetaById.get(targetId);
                if (rawTrack != null && (!isBlank(rawTrack[0]) || (rawTrack.length > 1 && !isBlank(rawTrack[1])))) {
                    return new String[]{rawTrack[0], rawTrack.length > 1 ? rawTrack[1] : null};
                }
                ViewItemMeta viewMeta = c2.viewItemMetaById.get(targetId);
                if (viewMeta != null && (!isBlank(viewMeta.rawTitle) || !isBlank(viewMeta.rawArtist))) {
                    return new String[]{viewMeta.rawTitle, viewMeta.rawArtist};
                }
            }
        }
        WeakReference<LibraryDetailsSession> libRef = librarySessionByMediaId.get(mediaId);
        if (libRef != null) {
            LibraryDetailsSession lib = libRef.get();
            if (lib != null && !lib.destroyed) {
                String[] raw = lib.rawMetaByMediaId.get(mediaId);
                if (raw != null && raw.length > 0 && (!isBlank(raw[0]) || (raw.length > 1 && !isBlank(raw[1])))) {
                    return new String[]{raw[0], raw.length > 1 ? raw[1] : null};
                }
            }
        }
        WeakReference<LibraryEpoxySession> epoxyRef = libraryEpoxySessionByMediaId.get(mediaId);
        if (epoxyRef != null) {
            LibraryEpoxySession epoxy = epoxyRef.get();
            if (epoxy != null && epoxy.controllerRef.get() != null) {
                String[] raw = epoxy.rawMetaById.get(mediaId);
                if (raw != null && raw.length > 0 && (!isBlank(raw[0]) || (raw.length > 1 && !isBlank(raw[1])))) {
                    return new String[]{raw[0], raw.length > 1 ? raw[1] : null};
                }
            }
        }
        WeakReference<ArtistProfileSession> artistRef = artistProfileSessionByMediaId.get(mediaId);
        if (artistRef != null) {
            ArtistProfileSession artist = artistRef.get();
            if (artist != null && artist.ownerRef.get() != null) {
                String[] raw = artist.rawMetaById.get(mediaId);
                if (raw != null && raw.length > 0 && (!isBlank(raw[0]) || (raw.length > 1 && !isBlank(raw[1])))) {
                    return new String[]{raw[0], raw.length > 1 ? raw[1] : null};
                }
            }
        }
        if (handles != null) {
            String[] account = handles.accountMetadata(mediaId);
            if (account != null && account.length > 0 && (!isBlank(account[0]) || (account.length > 1 && !isBlank(account[1])))) {
                return new String[]{account[0], account.length > 1 ? account[1] : null};
            }
        }
        return null;
    }

    private void onCollection2SetDataAsync(
            BridgeHandles handles,
            Object vm,
            Object albumEntity,
            Map<Object, String[]> preCapturedRaw,
            boolean preAppliedAny
    ) {
        if (mediaEntityGetRelationshipsMethod == null) {
            return;
        }
        if (vmGetDataMethod != null) {
            Object liveEntity = invokeSafe(vmGetDataMethod, vm);
            if (liveEntity != null && liveEntity != albumEntity) {
                return;
            }
        }
        Object tracksObj = extractTracksArray(albumEntity);
        if (!(tracksObj instanceof Object[])) {
            return;
        }
        Object[] tracks = (Object[]) tracksObj;
        if (tracks.length == 0) {
            return;
        }
        Object firstTrack = tracks[0];
        Collection2AlbumSession existing = collection2SessionsByVm.get(vm);
        if (existing != null && isSameCollection2Snapshot(
                existing.albumEntityRef.get(),
                albumEntity,
                existing.tracksArrayRef.get(),
                tracksObj,
                existing.firstTrackRef.get(),
                firstTrack
        )) {
            return;
        }
        if (existing != null) {
            cancelCollection2Session(handles, existing);
        }

        ScopeConfig cfg = configRef.get();
        String albumMediaId = resolveEntityMediaId(handles, albumEntity);
        Set<String> albumAltIds = collectAlternateEntityMediaIds(handles, albumEntity, albumMediaId);
        if (existing != null && existing.albumMediaId != null && !existing.albumMediaId.equals(albumMediaId)) {
            albumAltIds.add(existing.albumMediaId);
        }
        Object albumAttrs = invokeSafe(mediaEntityGetAttributesMethod, albumEntity);
        String[] albumPre = preCapturedRaw != null ? preCapturedRaw.get(albumEntity) : null;
        String[] albumSnap = handles.attributeSnapshot(albumAttrs);
        String albumName = firstNonBlank(albumPre != null ? albumPre[0] : null,
                albumSnap != null ? albumSnap[0] : null,
                invokeString(attributesGetNameMethod, albumAttrs));
        String albumArtist = firstNonBlank(albumPre != null ? albumPre[1] : null,
                albumSnap != null ? albumSnap[1] : null,
                invokeString(attributesGetArtistNameMethod, albumAttrs));
        boolean sameAlbumForCarry = existing != null && isSameAlbumForSlotCarry(
                existing.albumMediaId,
                existing.rawAlbumName,
                albumMediaId,
                albumAltIds,
                albumName
        );

        List<String> genres = new ArrayList<>();
        List<String> isrcs = new ArrayList<>();
        collectAttributesGenres(albumAttrs, genres);

        Map<String, WeakReference<Object>> trackMap = new LinkedHashMap<>();
        Map<String, String[]> rawTrackMetaById = new ConcurrentHashMap<>();
        Map<String, String> aliasIdToPrimary = new ConcurrentHashMap<>();
        Map<String, String> trackSlotByPrimary = new ConcurrentHashMap<>();
        Map<String, TrackSlotCarry> trackSlots = new ConcurrentHashMap<>();
        Set<String> registeredLookupIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
        List<String> trackIds = new ArrayList<>(tracks.length);
        List<String> allIds = new ArrayList<>(tracks.length + 1);
        Map<String, String> signatures = new ConcurrentHashMap<>();
        boolean anyPreCachedApplied = false;
        boolean albumDirectApplied = false;
        Object fallbackTrackAlias = null;

        int sampledMetaCount = 0;
        for (Object track : tracks) {
            if (track == null || sampledMetaCount >= 8) {
                continue;
            }
            Object trackAttrs = invokeSafe(mediaEntityGetAttributesMethod, track);
            if (trackAttrs == null) {
                continue;
            }
            sampledMetaCount++;
            collectAttributesGenres(trackAttrs, genres);
            if (attributesGetIsrcMethod != null) {
                Object isrcObj = invokeSafe(attributesGetIsrcMethod, trackAttrs);
                if (isrcObj instanceof String && !isBlank((String) isrcObj)) {
                    isrcs.add(((String) isrcObj).trim());
                }
            }
        }
        String earlyExpectedLang = cfg.inferOriginalLanguage(genres, isrcs);
        if (isBlank(earlyExpectedLang)) {
            earlyExpectedLang = resolveKnownNonEnglishLanguageForMedia(handles, albumMediaId, albumArtist, null);
        }

        if (albumMediaId != null) {
            if (!albumAltIds.isEmpty()) {
                handles.mergeLookupIds(albumMediaId, albumAltIds);
                for (String altId : albumAltIds) {
                    aliasIdToPrimary.put(altId, albumMediaId);
                    registeredLookupIds.add(altId);
                }
            }
            Object albumAlias = lookupCachedAlbumAlias(handles, cfg, albumMediaId, albumAltIds, true);
            if (albumAlias != null && (!isAllowedForWesternGuard(albumAlias, albumName, albumArtist)
                    || isConflictingAliasForContext(handles, albumMediaId, albumAlias, albumName, albumArtist, earlyExpectedLang))) {
                evictPollutedAlbumForIds(handles, albumMediaId, albumAltIds, albumAlias, albumName);
                if (albumAttrs != null) {
                    if (!isBlank(albumName) && attributesSetNameMethod != null) {
                        Object curN = invokeSafe(attributesGetNameMethod, albumAttrs);
                        if (!albumName.equals(curN)) {
                            invokeSafe(attributesSetNameMethod, albumAttrs, albumName);
                        }
                    }
                    if (!isBlank(albumArtist) && attributesSetArtistNameMethod != null) {
                        Object curA = invokeSafe(attributesGetArtistNameMethod, albumAttrs);
                        if (!albumArtist.equals(curA)) {
                            invokeSafe(attributesSetArtistNameMethod, albumAttrs, albumArtist);
                        }
                    }
                }
                albumAlias = null;
            }
            handles.registerLibraryEntity(albumMediaId, albumEntity, handles.kindAlbum, albumAttrs, false, true);
            allIds.add(albumMediaId);
            if (albumAlias != null) {
                if (aliasHasAlbumTitle(albumAlias) && !handles.hasOriginalMetadata(albumMediaId)) {
                    handles.rememberOriginalMetadata(albumMediaId, albumAlias, true);
                }
                recordAliasInSearchIndex(albumMediaId, albumName, albumArtist, albumName, albumAlias);
                if (aliasHasAlbumTitle(albumAlias)) {
                    albumDirectApplied = true;
                }
                if (applyAliasToEntityAttributes(albumEntity, albumAlias, true)
                        || (existing != null && aliasHasAlbumTitle(albumAlias))) {
                    anyPreCachedApplied = true;
                }
                signatures.put(albumMediaId, aliasSignature(albumAlias));
            }
        }

        boolean albumHasKana = ScopeConfig.containsKana(albumName)
                || ScopeConfig.containsKana(albumArtist);
        boolean albumKnownJa = ScopeConfig.isJapaneseLanguage(
                handles.lookupKnownOriginalLanguage(null, albumArtist));

        List<String> markedJapaneseTrackIds = null;
        for (Object track : tracks) {
            if (track == null) {
                continue;
            }
            Object trackAttrs = invokeSafe(mediaEntityGetAttributesMethod, track);
            String trackIsrc = null;
            if (trackAttrs != null && attributesGetIsrcMethod != null) {
                Object isrcObj = invokeSafe(attributesGetIsrcMethod, trackAttrs);
                if (isrcObj instanceof String && !isBlank((String) isrcObj)) {
                    trackIsrc = ((String) isrcObj).trim();
                }
            }
            String trackId = resolveEntityMediaId(handles, track);
            if (trackId == null) {
                continue;
            }
            String[] trackPre = preCapturedRaw != null ? preCapturedRaw.get(track) : null;
            String[] trackSnap = handles.attributeSnapshot(trackAttrs);
            String rawTrackTitle = firstNonBlank(trackPre != null ? trackPre[0] : null,
                    trackSnap != null ? trackSnap[0] : null,
                    invokeString(attributesGetNameMethod, trackAttrs));
            String rawTrackArtist = firstNonBlank(trackPre != null ? trackPre[1] : null,
                    trackSnap != null ? trackSnap[1] : null,
                    invokeString(attributesGetArtistNameMethod, trackAttrs));
            String rawTrackAlbum = firstNonBlank(trackPre != null ? trackPre[2] : null,
                    trackSnap != null ? trackSnap[2] : null,
                    invokeString(attributesGetAlbumNameMethod, trackAttrs));
            if (!isBlank(rawTrackAlbum) || !isBlank(albumName)) {
                rawTrackMetaById.put(trackId, new String[]{
                        rawTrackTitle,
                        rawTrackArtist,
                        !isBlank(rawTrackAlbum) ? rawTrackAlbum : albumName
                });
            } else {
                rawTrackMetaById.put(trackId, new String[]{rawTrackTitle, rawTrackArtist, null});
            }

            String slotKey = extractTrackSlotKey(trackAttrs);
            Set<String> altIds = collectAlternateEntityMediaIds(handles, track, trackId);
            if (sameAlbumForCarry && existing != null && slotKey != null) {
                TrackSlotCarry prevSlot = existing.trackSlots.get(slotKey);
                if (prevSlot != null && prevSlot.primaryId != null && !prevSlot.primaryId.equals(trackId)) {
                    String prevAliasTitle = prevSlot.resolvedAlias != null
                            ? AmppReflect.getStringFieldFast(aliasTitleField, prevSlot.resolvedAlias)
                            : null;
                    if (altIds.contains(prevSlot.primaryId)
                            || shouldReuseTrackSlotAlias(prevSlot.rawTitle, rawTrackTitle, prevAliasTitle)
                            || (!LibrarySearchIndex.normalizeSearchText(prevSlot.rawTitle).isEmpty()
                                && LibrarySearchIndex.normalizeSearchText(prevSlot.rawTitle)
                                    .equals(LibrarySearchIndex.normalizeSearchText(rawTrackTitle)))) {
                        altIds.add(prevSlot.primaryId);
                    }
                }
            }
            if (!altIds.isEmpty()) {
                handles.mergeLookupIds(trackId, altIds);
            }

            handles.registerLibraryEntity(trackId, track, handles.kindSong, trackAttrs, false, true);
            WeakReference<Object> trackWeakRef = new WeakReference<>(track);
            trackMap.put(trackId, trackWeakRef);
            for (String altId : altIds) {
                aliasIdToPrimary.putIfAbsent(altId, trackId);
                trackMap.putIfAbsent(altId, trackWeakRef);
                registeredLookupIds.add(altId);
            }
            trackIds.add(trackId);
            allIds.add(trackId);

            Object fullSongAlias = lookupCachedSongAlias(
                    handles, cfg, trackId, altIds, existing, slotKey, rawTrackTitle, true, sameAlbumForCarry
            );
            Object trackAlias = fullSongAlias;
            if (fullSongAlias != null) {
                if (!handles.hasOriginalMetadata(trackId)) {
                    handles.rememberOriginalMetadata(trackId, fullSongAlias, true);
                }
                handles.applyAliasToEntityRefs(trackId, fullSongAlias);
            } else {
                Object eff = handles.effectiveAlias(trackId);
                if (eff != null && isAliasObjectAllowedFast(cfg, eff)) {
                    trackAlias = eff;
                }
                boolean trackIsJapaneseContext = albumHasKana
                        || albumKnownJa
                        || ScopeConfig.isJapaneseIsrc(trackIsrc)
                        || hasJapaneseGenre(genres)
                        || ScopeConfig.containsKana(rawTrackArtist);
                boolean trackIsChineseOrKoreanGenre = !trackIsJapaneseContext
                        && hasChineseOrKoreanGenre(genres);
                boolean candidateJapanese = !trackIsChineseOrKoreanGenre
                        && cfg.shouldProbeJapaneseHanCandidate(
                                rawTrackTitle, rawTrackArtist, null, trackIsJapaneseContext);
                boolean candidateWestern = cfg.allowEnglish
                        && !trackIsJapaneseContext
                        && !hasCjkOrAsianGenre(null, genres)
                        && !ScopeConfig.containsKana(rawTrackTitle)
                        && !ScopeConfig.containsHangul(rawTrackTitle)
                        && !ScopeConfig.containsKana(rawTrackArtist)
                        && !ScopeConfig.containsHangul(rawTrackArtist)
                        && (ScopeConfig.containsHan(rawTrackTitle)
                            || ScopeConfig.containsHan(rawTrackArtist)
                            || ScopeConfig.containsHan(albumName)
                            || ScopeConfig.containsHan(albumArtist));
                if (candidateJapanese && trackIsJapaneseContext) {
                    if (markedJapaneseTrackIds == null) {
                        markedJapaneseTrackIds = new ArrayList<>();
                    }
                    markedJapaneseTrackIds.add(trackId);
                }
                if (cfg.shouldCorrectTitle(rawTrackTitle) || candidateWestern || candidateJapanese) {
                    String[] accMeta = handles.accountMetadata(trackId);
                    String accTitle = accMeta != null ? accMeta[0] : null;
                    String accArtist = accMeta != null ? accMeta[1] : null;
                    boolean repairedAccount = false;
                    if (shouldRepairAccountTitle(cfg, accTitle, rawTrackTitle, candidateWestern)) {
                        String cleanArtist = !isBlank(rawTrackArtist) ? rawTrackArtist : accArtist;
                        repairedAccount = handles.replaceAccountMetadata(trackId, rawTrackTitle, cleanArtist);
                    }
                    handles.markCatalogContent(trackId);
                    if (!handles.hasOriginalMetadata(trackId)
                            && (repairedAccount || handles.isOriginalResolved(trackId) || existing != null)) {
                        handles.resetOriginalResolutionState(trackId);
                    }
                }
            }

            String aliasTitle = trackAlias != null ? AmppReflect.getStringFieldFast(aliasTitleField, trackAlias) : null;
            String cleanAccountTitle = findCleanAccountTitle(handles, trackId, altIds, aliasTitle);
            String slotRawTitle = selectCleanRawTitle(rawTrackTitle, aliasTitle, cleanAccountTitle);
            if (!isBlank(slotRawTitle)) {
                rawTrackMetaById.put(trackId, new String[]{
                        slotRawTitle,
                        rawTrackArtist,
                        !isBlank(rawTrackAlbum) ? rawTrackAlbum : albumName
                });
            }

            if (trackAlias != null) {
                String[] rawTrack = rawTrackMetaById.get(trackId);
                recordAliasInSearchIndex(
                        trackId,
                        rawTrack != null ? rawTrack[0] : null,
                        rawTrack != null ? rawTrack[1] : null,
                        rawTrack != null ? rawTrack[2] : null,
                        trackAlias
                );
                if (fallbackTrackAlias == null
                        && !isBlank(AmppReflect.getStringFieldFast(aliasAlbumField, trackAlias))) {
                    fallbackTrackAlias = trackAlias;
                }
                boolean mutated = applyAliasToEntityAttributes(track, trackAlias, false);
                signatures.put(trackId, aliasSignature(trackAlias));
                if (mutated || (existing != null && aliasHasSongTitle(trackAlias))) {
                    anyPreCachedApplied = true;
                }
            }

            if (slotKey != null) {
                trackSlotByPrimary.put(trackId, slotKey);
                trackSlots.put(slotKey, new TrackSlotCarry(
                        trackId,
                        slotRawTitle,
                        aliasHasSongTitle(trackAlias) ? trackAlias : null
                ));
            }
        }

        if (!albumDirectApplied && fallbackTrackAlias != null
                && applyTrackAliasToAlbumEntity(albumEntity, fallbackTrackAlias, cfg)) {
            if (albumMediaId != null) {
                persistTrackDerivedAlbumAliasIfNeeded(
                        handles,
                        cfg,
                        albumMediaId,
                        albumEntity,
                        albumName,
                        albumArtist,
                        fallbackTrackAlias
                );
                String fallbackAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, fallbackTrackAlias);
                String fallbackArtist = AmppReflect.getStringFieldFast(aliasArtistField, fallbackTrackAlias);
                searchIndex.record(albumMediaId, albumName, albumArtist, albumName, fallbackAlbum, fallbackArtist, fallbackAlbum);
            }
            anyPreCachedApplied = true;
        }

        if (allIds.isEmpty()) {
            return;
        }

        if (existing != null) {
            removeSessionIds(existing);
        }

        String inferredAlbumLang = cfg.inferOriginalLanguage(genres, isrcs);
        if (inferredAlbumLang == null && fallbackTrackAlias != null) {
            String trackLang = AmppReflect.getStringFieldFast(aliasLanguageField, fallbackTrackAlias);
            if (!isBlank(trackLang) && cfg.isLanguageAllowed(trackLang)) {
                inferredAlbumLang = trackLang.trim();
            }
        }
        if (inferredAlbumLang == null) {
            inferredAlbumLang = cfg.inferAlbumOriginalLanguage(genres, albumName, albumArtist);
        }
        if (inferredAlbumLang == null) {
            String knownArtistLang = handles.lookupKnownOriginalLanguage(null, albumArtist);
            if (!isBlank(knownArtistLang) && cfg.isLanguageAllowed(knownArtistLang)) {
                inferredAlbumLang = knownArtistLang.trim();
            }
        }
        boolean japaneseAlbumCandidate = cfg.allowJapanese
                && cfg.restoreJapaneseHanTitles
                && !ScopeConfig.containsHangul(albumName)
                && !ScopeConfig.containsHangul(albumArtist)
                && (ScopeConfig.isJapaneseLanguage(inferredAlbumLang) || albumHasKana || albumKnownJa);
        if (japaneseAlbumCandidate && !trackIds.isEmpty()) {
            if (japaneseAlbumTrackIds.size() > MAX_WESTERN_ALBUM_TRACK_IDS) {
                japaneseAlbumTrackIds.clear();
            }
            japaneseAlbumTrackIds.addAll(trackIds);
            for (String tid : trackIds) {
                String[] rawMeta = rawTrackMetaById.get(tid);
                String rawTitle = rawMeta != null ? rawMeta[0] : null;
                String rawArtist = rawMeta != null ? rawMeta[1] : null;
                if (cfg.shouldProbeJapaneseHanCandidate(rawTitle, rawArtist, null, true)
                        && !handles.hasOriginalMetadata(tid)
                        && handles.isOriginalResolved(tid)) {
                    handles.resetOriginalResolutionState(tid);
                }
            }
        } else if (markedJapaneseTrackIds != null && !markedJapaneseTrackIds.isEmpty()) {
            if (japaneseAlbumTrackIds.size() > MAX_WESTERN_ALBUM_TRACK_IDS) {
                japaneseAlbumTrackIds.clear();
            }
            japaneseAlbumTrackIds.addAll(markedJapaneseTrackIds);
        }
        boolean hasJapaneseTrackMark = japaneseAlbumCandidate
                || (markedJapaneseTrackIds != null && !markedJapaneseTrackIds.isEmpty());
        boolean westernAlbumCandidate = cfg.allowEnglish
                && !japaneseAlbumCandidate
                && !ScopeConfig.isJapaneseLanguage(inferredAlbumLang)
                && !hasCjkOrAsianGenre(null, genres)
                && !ScopeConfig.containsKana(albumName)
                && !ScopeConfig.containsHangul(albumName)
                && !ScopeConfig.containsKana(albumArtist)
                && !ScopeConfig.containsHangul(albumArtist)
                && (ScopeConfig.containsHan(albumName)
                    || ScopeConfig.containsHan(albumArtist)
                    || "en-US".equals(inferredAlbumLang));
        if (westernAlbumCandidate && !trackIds.isEmpty()) {
            if (westernAlbumTrackIds.size() > MAX_WESTERN_ALBUM_TRACK_IDS) {
                westernAlbumTrackIds.clear();
            }
            westernAlbumTrackIds.addAll(trackIds);
        }

        Collection2AlbumSession session = new Collection2AlbumSession(
                vm,
                albumEntity,
                tracksObj,
                firstTrack,
                albumMediaId,
                albumName,
                albumArtist,
                trackMap,
                rawTrackMetaById,
                aliasIdToPrimary,
                trackSlotByPrimary,
                trackSlots,
                registeredLookupIds,
                signatures,
                albumDirectApplied,
                westernAlbumCandidate,
                hasJapaneseTrackMark
        );
        collection2SessionsByVm.put(vm, session);
        WeakReference<Collection2AlbumSession> sessionRef = new WeakReference<>(session);
        for (String id : allIds) {
            collection2SessionByMediaId.put(id, sessionRef);
        }
        for (String lookupId : registeredLookupIds) {
            collection2SessionByMediaId.putIfAbsent(lookupId, sessionRef);
        }

        albumTriggerCount.incrementAndGet();

        handles.markVisible(allIds);
        handles.enrichLibraryEntitiesForResolution(allIds);
        if (!trackIds.isEmpty()) {
            handles.schedule(trackIds, handles.priorityActivePage, handles.modeOriginalFirst);
        }
        if (albumMediaId != null) {
            if (!albumDirectApplied
                    && inferredAlbumLang != null
                    && shouldTriggerDirectAlbumFetch(cfg, albumName, albumArtist, inferredAlbumLang)) {
                session.headerTriggered.set(true);
                handles.rememberOriginalLanguageForArtist(albumMediaId, inferredAlbumLang);
                handles.resetOriginalResolutionState(albumMediaId);
                albumTriggerCount.incrementAndGet();
                if (!handles.resolveOriginalEntityForInApp(albumMediaId, inferredAlbumLang, false, handles.priorityVisible)) {
                    handles.ensureOverride(albumMediaId, false, handles.priorityVisible, handles.modeOriginalFirst);
                }
            } else {
                handles.schedule(Collections.singletonList(albumMediaId), handles.priorityActivePage, handles.modeOriginalFirst);
            }
        }
        if (processCollection2AlbumViews(
                handles,
                cfg,
                albumEntity,
                session,
                inferredAlbumLang,
                albumArtist,
                preCapturedRaw,
                sessionRef
        )) {
            anyPreCachedApplied = true;
        }
        if (anyPreCachedApplied || preAppliedAny) {
            scheduleCollection2Refresh(handles, session, 120L);
        }
    }

    private boolean processCollection2AlbumViews(
            BridgeHandles handles,
            ScopeConfig cfg,
            Object albumEntity,
            Collection2AlbumSession session,
            String inferredAlbumLang,
            String rawAlbumArtist,
            Map<Object, String[]> preCapturedRaw,
            WeakReference<Collection2AlbumSession> sessionRef
    ) {
        if (mediaEntityGetViewsMethod == null || relationshipGetEntitiesMethod == null || albumEntity == null) {
            return false;
        }
        Object viewsObj = invokeSafe(mediaEntityGetViewsMethod, albumEntity);
        if (!(viewsObj instanceof Map<?, ?>)) {
            return false;
        }
        Map<?, ?> views = (Map<?, ?>) viewsObj;
        boolean anyChanged = false;
        int visited = 0;

        List<String> pendingViewVisibleIds = new ArrayList<>();
        List<String> videoIdsToSchedule = new ArrayList<>();

        String correctedArtist = currentAlbumArtistName(albumEntity);
        if (!isBlank(correctedArtist) && !correctedArtist.equals(rawAlbumArtist)) {
            if (updateMoreByArtistTitleIfNeeded(albumEntity, session, correctedArtist)) {
                anyChanged = true;
            }
        }

        String albumKnownLang = !isBlank(inferredAlbumLang)
                ? inferredAlbumLang
                : handles.lookupKnownOriginalLanguage(null, rawAlbumArtist);
        if (!isBlank(albumKnownLang) && !cfg.isLanguageAllowed(albumKnownLang)) {
            albumKnownLang = null;
        }

        for (String viewKey : ALBUM_VIEW_KEYS) {
            Object rel = views.get(viewKey);
            if (rel == null) {
                continue;
            }
            if ("more-by-artist".equals(viewKey) && session.rawMoreByArtistTitle == null && relationshipGetTitleMethod != null) {
                session.rawMoreByArtistTitle = invokeString(relationshipGetTitleMethod, rel);
            }
            boolean sameArtistView = SAME_ARTIST_VIEW_KEYS.contains(viewKey);
            Object entitiesObj = invokeSafe(relationshipGetEntitiesMethod, rel);
            if (!(entitiesObj instanceof Object[])) {
                continue;
            }
            for (Object viewEntity : (Object[]) entitiesObj) {
                if (viewEntity == null || visited >= MAX_ALBUM_VIEW_ENTITIES) {
                    continue;
                }
                visited++;
                Object viewAttrs = invokeSafe(mediaEntityGetAttributesMethod, viewEntity);
                if (viewAttrs == null) {
                    continue;
                }
                String viewId = resolveEntityMediaId(handles, viewEntity);
                if (viewId == null) {
                    continue;
                }
                boolean isAlbumEntity = isAlbumMediaEntity(viewEntity);
                String[] pre = preCapturedRaw != null ? preCapturedRaw.get(viewEntity) : null;
                String[] snap = handles.attributeSnapshot(viewAttrs);
                String rawTitle = firstNonBlank(pre != null ? pre[0] : null,
                        snap != null ? snap[0] : null,
                        invokeString(attributesGetNameMethod, viewAttrs));
                String rawArtist = firstNonBlank(pre != null ? pre[1] : null,
                        snap != null ? snap[1] : null,
                        invokeString(attributesGetArtistNameMethod, viewAttrs));
                List<String> viewGenres = new ArrayList<>();
                collectAttributesGenres(viewAttrs, viewGenres);

                Set<String> altIds = collectAlternateEntityMediaIds(handles, viewEntity, viewId);
                if (!altIds.isEmpty()) {
                    handles.mergeLookupIds(viewId, altIds);
                    for (String altId : altIds) {
                        session.aliasIdToPrimaryTrackId.putIfAbsent(altId, viewId);
                        session.registeredLookupIds.add(altId);
                        collection2SessionByMediaId.putIfAbsent(altId, sessionRef);
                    }
                }
                handles.registerLibraryEntity(
                        viewId,
                        viewEntity,
                        isAlbumEntity ? handles.kindAlbum : handles.kindSong,
                        viewAttrs,
                        false,
                        true
                );
                session.viewEntitiesById.computeIfAbsent(viewId, k -> Collections.synchronizedList(new ArrayList<>()))
                        .add(new WeakReference<>(viewEntity));
                if (!viewId.equals(session.albumMediaId) && !session.trackEntitiesById.containsKey(viewId)) {
                    collection2SessionByMediaId.put(viewId, sessionRef);
                }
                ViewItemMeta meta = session.viewItemMetaById.get(viewId);
                if (meta == null) {
                    meta = new ViewItemMeta(viewKey, rawTitle, rawArtist, viewGenres, sameArtistView, isAlbumEntity);
                    session.viewItemMetaById.put(viewId, meta);
                }
                if (!session.rawTrackMetaById.containsKey(viewId)) {
                    session.rawTrackMetaById.put(viewId, new String[]{rawTitle, rawArtist, isAlbumEntity ? rawTitle : null});
                }

                Object cachedAlias = isAlbumEntity
                        ? lookupCachedAlbumAlias(handles, cfg, viewId, altIds, true)
                        : lookupCachedSongAlias(handles, cfg, viewId, altIds, null, null, rawTitle, true, false);
                if (cachedAlias != null
                        && isAliasObjectAllowedFast(cfg, cachedAlias)
                        && isAllowedForWesternGuard(cachedAlias, rawTitle, rawArtist)) {
                    if (isAlbumEntity && aliasHasAlbumTitle(cachedAlias) && !handles.hasOriginalMetadata(viewId)) {
                        handles.rememberOriginalMetadata(viewId, cachedAlias, true);
                    } else if (!isAlbumEntity && aliasHasSongTitle(cachedAlias) && !handles.hasOriginalMetadata(viewId)) {
                        handles.rememberOriginalMetadata(viewId, cachedAlias, true);
                    }
                    recordAliasInSearchIndex(viewId, rawTitle, rawArtist, isAlbumEntity ? rawTitle : null, cachedAlias);
                    if (applyAliasToEntityAttributes(viewEntity, cachedAlias, isAlbumEntity)) {
                        session.sortedViewsDirty.set(true);
                        anyChanged = true;
                    }
                    session.lastAppliedSignatureById.put(viewId, aliasSignature(cachedAlias));
                }

                if (!handles.hasOriginalMetadata(viewId)) {
                    pendingViewVisibleIds.add(viewId);
                    if (!isAlbumEntity) {
                        videoIdsToSchedule.add(viewId);
                    } else if (sameArtistView) {
                        if (!isBlank(albumKnownLang)
                                && shouldTriggerDirectAlbumFetch(cfg, rawTitle, rawArtist, albumKnownLang)) {
                            triggerViewAlbumFetch(handles, session, viewId, meta, albumKnownLang);
                        } else {
                            session.pendingSameArtistViewIds.add(viewId);
                        }
                    } else {
                        String recLang = handles.lookupKnownOriginalLanguage(null, rawArtist);
                        if (!isBlank(recLang) && !cfg.isLanguageAllowed(recLang)) {
                            recLang = null;
                        }
                        if (isBlank(recLang)) {
                            recLang = cfg.inferAlbumOriginalLanguage(viewGenres, rawTitle, rawArtist);
                        }
                        if (!isBlank(recLang)
                                && shouldTriggerDirectAlbumFetch(cfg, rawTitle, rawArtist, recLang)) {
                            triggerViewAlbumFetch(handles, session, viewId, meta, recLang);
                        }
                    }
                }
            }
        }

        if (!pendingViewVisibleIds.isEmpty()) {
            handles.markVisible(pendingViewVisibleIds);
            handles.enrichLibraryEntitiesForResolution(pendingViewVisibleIds);
        }
        if (!videoIdsToSchedule.isEmpty()) {
            handles.schedule(videoIdsToSchedule, handles.priorityActivePage, handles.modeOriginalFirst);
        }
        if (anyChanged) {
            session.sortedViewsDirty.set(true);
        }
        return anyChanged;
    }

    private void triggerViewAlbumFetch(
            BridgeHandles handles,
            Collection2AlbumSession session,
            String viewId,
            ViewItemMeta meta,
            String language
    ) {
        if (handles == null || session == null || viewId == null || isBlank(language)) {
            return;
        }
        if (meta != null && !meta.directTriggered.compareAndSet(false, true)) {
            return;
        }
        if (handles.hasOriginalMetadata(viewId)) {
            return;
        }
        handles.rememberOriginalLanguageForArtist(viewId, language);
        handles.resetOriginalResolutionState(viewId);
        albumTriggerCount.incrementAndGet();
        if (!handles.resolveOriginalEntityForInApp(
                viewId, handles.localizedEntityAlbum, language, false, handles.priorityActivePage)) {
            handles.ensureOverride(viewId, false, handles.priorityActivePage, handles.modeOriginalFirst);
        }
    }

    private String currentAlbumArtistName(Object albumEntity) {
        if (albumEntity == null || mediaEntityGetAttributesMethod == null || attributesGetArtistNameMethod == null) {
            return null;
        }
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, albumEntity);
        return invokeString(attributesGetArtistNameMethod, attrs);
    }

    private boolean updateMoreByArtistTitleIfNeeded(
            Object albumEntity,
            Collection2AlbumSession session,
            String correctedArtist
    ) {
        if (albumEntity == null
                || session == null
                || isBlank(correctedArtist)
                || isBlank(session.rawAlbumArtist)
                || mediaEntityGetViewsMethod == null
                || relationshipGetTitleMethod == null
                || relationshipSetTitleMethod == null) {
            return false;
        }
        if (correctedArtist.trim().equals(session.lastAppliedMoreByArtistTitle)) {
            return false;
        }
        Object viewsObj = invokeSafe(mediaEntityGetViewsMethod, albumEntity);
        if (!(viewsObj instanceof Map<?, ?>)) {
            return false;
        }
        Object rel = ((Map<?, ?>) viewsObj).get("more-by-artist");
        if (rel == null) {
            return false;
        }
        String curTitle = invokeString(relationshipGetTitleMethod, rel);
        String baseTitle = !isBlank(session.rawMoreByArtistTitle) ? session.rawMoreByArtistTitle : curTitle;
        if (isBlank(baseTitle)) {
            return false;
        }
        String updated = replaceArtistInSectionTitle(baseTitle, session.rawAlbumArtist, correctedArtist.trim());
        if (updated == null || updated.equals(curTitle)) {
            return false;
        }
        invokeSafe(relationshipSetTitleMethod, rel, updated);
        session.lastAppliedMoreByArtistTitle = correctedArtist.trim();
        session.sortedViewsDirty.set(true);
        return true;
    }

    static String replaceArtistInSectionTitle(String sectionTitle, String rawArtist, String correctedArtist) {
        if (isBlank(sectionTitle) || isBlank(rawArtist) || isBlank(correctedArtist)) {
            return sectionTitle;
        }
        String raw = rawArtist.trim();
        String corrected = correctedArtist.trim();
        if (raw.equals(corrected)) {
            return sectionTitle;
        }
        if (sectionTitle.contains(corrected)) {
            return sectionTitle;
        }
        if (!sectionTitle.contains(raw)) {
            return sectionTitle;
        }
        return sectionTitle.replace(raw, corrected);
    }

    private void onCollection2Cleared(Object vm) {
        Collection2AlbumSession session = collection2SessionsByVm.remove(vm);
        if (session != null) {
            cancelCollection2Session(bridgeHandles, session);
            removeSessionIds(session);
        }
    }

    private void cancelCollection2Session(BridgeHandles handles, Collection2AlbumSession session) {
        if (session == null) {
            return;
        }
        session.cancelled = true;
        session.refreshScheduled.set(false);
        Runnable pending = session.pendingRefreshRunnable;
        session.pendingRefreshRunnable = null;
        if (pending != null) {
            Handler handler = (handles != null && handles.mainHandler != null)
                    ? handles.mainHandler
                    : fallbackMainHandler;
            handler.removeCallbacks(pending);
        }
    }

    private void removeSessionIds(Collection2AlbumSession session) {
        if (session.albumMediaId != null) {
            WeakReference<Collection2AlbumSession> current = collection2SessionByMediaId.get(session.albumMediaId);
            if (current != null && current.get() == session) {
                collection2SessionByMediaId.remove(session.albumMediaId, current);
            }
        }
        for (String trackId : session.trackEntitiesById.keySet()) {
            WeakReference<Collection2AlbumSession> current = collection2SessionByMediaId.get(trackId);
            if (current != null && current.get() == session) {
                collection2SessionByMediaId.remove(trackId, current);
            }
        }
        for (String viewId : session.viewEntitiesById.keySet()) {
            WeakReference<Collection2AlbumSession> current = collection2SessionByMediaId.get(viewId);
            if (current != null && current.get() == session) {
                collection2SessionByMediaId.remove(viewId, current);
            }
        }
        for (String lookupId : session.registeredLookupIds) {
            WeakReference<Collection2AlbumSession> current = collection2SessionByMediaId.get(lookupId);
            if (current != null && current.get() == session) {
                collection2SessionByMediaId.remove(lookupId, current);
            }
        }
        if (session.hasWesternTrackMark) {
            westernAlbumTrackIds.removeAll(session.trackEntitiesById.keySet());
        }
        if (session.hasJapaneseTrackMark) {
            japaneseAlbumTrackIds.removeAll(session.trackEntitiesById.keySet());
        }
    }

    private void collectAttributesGenres(Object attrs, List<String> out) {
        if (attrs == null || out == null) {
            return;
        }
        if (attributesGetGenreNamesMethod != null) {
            Object raw = invokeSafe(attributesGetGenreNamesMethod, attrs);
            if (raw instanceof String[]) {
                for (String s : (String[]) raw) {
                    if (!isBlank(s)) {
                        out.add(s.trim());
                    }
                }
            } else if (raw instanceof Collection<?>) {
                for (Object item : (Collection<?>) raw) {
                    if (item instanceof String && !isBlank((String) item)) {
                        out.add(((String) item).trim());
                    }
                }
            }
        }
        if (attributesGetGenreNameMethod != null) {
            Object raw = invokeSafe(attributesGetGenreNameMethod, attrs);
            if (raw instanceof String && !isBlank((String) raw)) {
                out.add(((String) raw).trim());
            }
        }
    }

    static boolean shouldTriggerDirectAlbumFetch(
            ScopeConfig cfg,
            String albumName,
            String albumArtist,
            String language
    ) {
        if (cfg == null || isBlank(language) || !cfg.isLanguageAllowed(language)) {
            return false;
        }
        if (ScopeConfig.isEnglishLanguage(language)) {
            if (ScopeConfig.containsKana(albumName)
                    || ScopeConfig.containsHangul(albumName)
                    || ScopeConfig.containsKana(albumArtist)
                    || ScopeConfig.containsHangul(albumArtist)) {
                return false;
            }
            return ScopeConfig.containsHan(albumName) || ScopeConfig.containsHan(albumArtist);
        }
        if (ScopeConfig.isJapaneseLanguage(language) && cfg.restoreJapaneseHanTitles) {
            if (ScopeConfig.containsHangul(albumName) || ScopeConfig.containsHangul(albumArtist)) {
                return false;
            }
            if (!cfg.romajiOnly) {
                return true;
            }
            return (!isBlank(albumName) && !ScopeConfig.containsKana(albumName))
                    || (!isBlank(albumArtist) && !ScopeConfig.containsKana(albumArtist));
        }
        if (!cfg.romajiOnly) {
            return true;
        }
        return (!isBlank(albumName) && !ScopeConfig.containsCjkKanaOrHangul(albumName))
                || (!isBlank(albumArtist) && !ScopeConfig.containsCjkKanaOrHangul(albumArtist));
    }

    static String buildTrackSlotKey(Integer discNumber, Integer trackNumber) {
        if (trackNumber == null || trackNumber.intValue() <= 0) {
            return null;
        }
        int disc = (discNumber != null && discNumber.intValue() > 0) ? discNumber.intValue() : 1;
        return disc + ":" + trackNumber.intValue();
    }

    static boolean shouldReuseTrackSlotAlias(String prevRawTitle, String curRawTitle, String aliasTitle) {
        if (isBlank(aliasTitle)) {
            return false;
        }
        String normPrev = LibrarySearchIndex.normalizeSearchText(prevRawTitle);
        String normCur = LibrarySearchIndex.normalizeSearchText(curRawTitle);
        if (normPrev.isEmpty() || normCur.isEmpty()) {
            return false;
        }
        if (normPrev.equals(normCur)) {
            return true;
        }
        String normAlias = LibrarySearchIndex.normalizeSearchText(aliasTitle);
        if (!normAlias.isEmpty() && normPrev.equals(normAlias)) {
            if (!ScopeConfig.containsCjkKanaOrHangul(curRawTitle) && ScopeConfig.containsCjkKanaOrHangul(aliasTitle)) {
                return true;
            }
            if (ScopeConfig.isWesternRestorationAlias(aliasTitle, null, curRawTitle, null)) {
                return true;
            }
        }
        return false;
    }

    static boolean shouldRepairAccountTitle(
            ScopeConfig cfg,
            String accountTitle,
            String curRawTitle,
            boolean westernAlbumCandidate
    ) {
        if (isBlank(curRawTitle)) {
            return false;
        }
        if (isBlank(accountTitle)) {
            return true;
        }
        String normAcc = LibrarySearchIndex.normalizeSearchText(accountTitle);
        String normCur = LibrarySearchIndex.normalizeSearchText(curRawTitle);
        if (normAcc.equals(normCur)) {
            return false;
        }
        if (!ScopeConfig.containsCjkKanaOrHangul(curRawTitle) && ScopeConfig.containsCjkKanaOrHangul(accountTitle)) {
            return true;
        }
        return cfg != null
                && cfg.allowEnglish
                && westernAlbumCandidate
                && ScopeConfig.containsHan(curRawTitle)
                && !ScopeConfig.containsKana(curRawTitle)
                && !ScopeConfig.containsHangul(curRawTitle)
                && !ScopeConfig.containsCjkKanaOrHangul(accountTitle);
    }

    static String selectCleanRawTitle(String observedTitle, String aliasTitle, String accountTitle) {
        if (!isBlank(observedTitle) && !isBlank(aliasTitle) && !isBlank(accountTitle)) {
            String normObs = LibrarySearchIndex.normalizeSearchText(observedTitle);
            String normAlias = LibrarySearchIndex.normalizeSearchText(aliasTitle);
            String normAcc = LibrarySearchIndex.normalizeSearchText(accountTitle);
            if (!normObs.isEmpty()
                    && normObs.equals(normAlias)
                    && !normAcc.isEmpty()
                    && !normAcc.equals(normAlias)) {
                return accountTitle;
            }
        }
        if (isBlank(observedTitle) && !isBlank(accountTitle)) {
            return accountTitle;
        }
        return observedTitle;
    }

    static boolean isSameAlbumForSlotCarry(
            String prevAlbumId,
            String prevAlbumName,
            String curAlbumId,
            Collection<String> curAlbumAltIds,
            String curAlbumName
    ) {
        if (prevAlbumId != null && prevAlbumId.equals(curAlbumId)) {
            return true;
        }
        if (prevAlbumId != null && curAlbumAltIds != null && curAlbumAltIds.contains(prevAlbumId)) {
            return true;
        }
        String normPrev = LibrarySearchIndex.normalizeSearchText(prevAlbumName);
        String normCur = LibrarySearchIndex.normalizeSearchText(curAlbumName);
        return !normPrev.isEmpty() && !normCur.isEmpty() && normPrev.equals(normCur);
    }

    private static String firstNonBlank(String a, String b, String c) {
        if (!isBlank(a)) {
            return a;
        }
        if (!isBlank(b)) {
            return b;
        }
        return c;
    }

    private static String findCleanAccountTitle(
            BridgeHandles handles,
            String trackId,
            Collection<String> altIds,
            String aliasTitle
    ) {
        if (handles == null) {
            return null;
        }
        String normAlias = LibrarySearchIndex.normalizeSearchText(aliasTitle);
        String[] primaryAcc = handles.accountMetadata(trackId);
        if (primaryAcc != null && !isBlank(primaryAcc[0])) {
            String norm = LibrarySearchIndex.normalizeSearchText(primaryAcc[0]);
            if (normAlias.isEmpty() || !norm.equals(normAlias)) {
                return primaryAcc[0];
            }
        }
        if (altIds != null) {
            for (String altId : altIds) {
                String[] altAcc = handles.accountMetadata(altId);
                if (altAcc != null && !isBlank(altAcc[0])) {
                    String norm = LibrarySearchIndex.normalizeSearchText(altAcc[0]);
                    if (normAlias.isEmpty() || !norm.equals(normAlias)) {
                        return altAcc[0];
                    }
                }
            }
        }
        return null;
    }

    static boolean isSameCollection2Snapshot(
            Object prevAlbum,
            Object curAlbum,
            Object prevTracks,
            Object curTracks,
            Object prevFirstTrack,
            Object curFirstTrack
    ) {
        return prevAlbum != null
                && prevAlbum == curAlbum
                && prevTracks == curTracks
                && prevFirstTrack == curFirstTrack;
    }

    private boolean aliasHasSongTitle(Object alias) {
        return alias != null && !isBlank(AmppReflect.getStringFieldFast(aliasTitleField, alias));
    }

    private boolean aliasHasAlbumTitle(Object alias) {
        if (alias == null) {
            return false;
        }
        return !isBlank(AmppReflect.getStringFieldFast(aliasAlbumField, alias))
                || !isBlank(AmppReflect.getStringFieldFast(aliasTitleField, alias));
    }

    private String extractTrackSlotKey(Object trackAttrs) {
        if (trackAttrs == null) {
            return null;
        }
        Object discObj = invokeSafe(attributesGetDiscNumberMethod, trackAttrs);
        Object trackObj = invokeSafe(attributesGetTrackNumberMethod, trackAttrs);
        Integer disc = discObj instanceof Integer ? (Integer) discObj : null;
        Integer track = trackObj instanceof Integer ? (Integer) trackObj : null;
        return buildTrackSlotKey(disc, track);
    }

    private Set<String> collectAlternateEntityMediaIds(
            BridgeHandles handles,
            Object entity,
            String primaryId
    ) {
        Set<String> out = new LinkedHashSet<>();
        if (entity == null) {
            return out;
        }
        collectMetaAndLibIds(entity, primaryId, out);
        if (handles != null) {
            addPositiveId(out, handles.libraryEntityMediaId(entity), primaryId);
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            addPositiveId(out, handles.attributeBindingMediaId(attrs), primaryId);
        }
        if (mediaEntityCatalogIdMethod != null) {
            Object catId = invokeSafe(mediaEntityCatalogIdMethod, entity);
            if (catId instanceof String) {
                addPositiveId(out, (String) catId, primaryId);
            }
        }
        Object rawId = invokeSafe(mediaEntityGetIdMethod, entity);
        if (rawId instanceof String) {
            addPositiveId(out, (String) rawId, primaryId);
        }
        Object relMapObj = invokeSafe(mediaEntityGetRelationshipsMethod, entity);
        if (relMapObj instanceof Map<?, ?> && relationshipGetEntitiesMethod != null) {
            Object catalogRel = ((Map<?, ?>) relMapObj).get("catalog");
            if (catalogRel != null) {
                Object catalogEntities = invokeSafe(relationshipGetEntitiesMethod, catalogRel);
                if (catalogEntities instanceof Object[]) {
                    for (Object catalogEntity : (Object[]) catalogEntities) {
                        if (catalogEntity == null) {
                            continue;
                        }
                        if (handles != null) {
                            addPositiveId(out, resolveDirectEntityMediaId(handles, catalogEntity), primaryId);
                        }
                        collectMetaAndLibIds(catalogEntity, primaryId, out);
                    }
                }
            }
        }
        return out;
    }

    private void collectMetaAndLibIds(Object entity, String primaryId, Set<String> out) {
        if (entity == null) {
            return;
        }
        if (mediaEntityGetMetaMethod != null) {
            Object meta = invokeSafe(mediaEntityGetMetaMethod, entity);
            if (meta != null) {
                if (metaGetFormerIdsMethod != null) {
                    addPositiveIdArray(out, invokeSafe(metaGetFormerIdsMethod, meta), primaryId);
                }
                if (metaGetCatalogIdsMethod != null) {
                    addPositiveIdArray(out, invokeSafe(metaGetCatalogIdsMethod, meta), primaryId);
                }
            }
        }
        if (mediaEntityGetLibraryAttributesMethod != null) {
            Object libAttrs = invokeSafe(mediaEntityGetLibraryAttributesMethod, entity);
            if (libAttrs != null) {
                if (libAttrsGetCloudIdMethod != null
                        && libAttrsGetCloudIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object cloudId = invokeSafe(libAttrsGetCloudIdMethod, libAttrs);
                    if (cloudId instanceof String) {
                        addPositiveId(out, (String) cloudId, primaryId);
                    }
                }
                if (albumLibAttrsGetStoreIdMethod != null
                        && albumLibAttrsGetStoreIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object storeId = invokeSafe(albumLibAttrsGetStoreIdMethod, libAttrs);
                    if (storeId instanceof String) {
                        addPositiveId(out, (String) storeId, primaryId);
                    }
                }
                if (itemLibAttrsGetAssetAdamIdMethod != null
                        && itemLibAttrsGetAssetAdamIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object adamObj = invokeSafe(itemLibAttrsGetAssetAdamIdMethod, libAttrs);
                    if (adamObj instanceof Long && ((Long) adamObj).longValue() > 0L) {
                        addPositiveId(out, String.valueOf(adamObj), primaryId);
                    }
                }
                if (itemLibAttrsGetPlaybackIdMethod != null
                        && itemLibAttrsGetPlaybackIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object pbObj = invokeSafe(itemLibAttrsGetPlaybackIdMethod, libAttrs);
                    if (pbObj instanceof String) {
                        addPositiveId(out, (String) pbObj, primaryId);
                    }
                }
            }
        }
    }

    private static void addPositiveIdArray(Set<String> out, Object value, String excludeId) {
        if (value instanceof String[]) {
            for (String item : (String[]) value) {
                addPositiveId(out, item, excludeId);
            }
        } else if (value instanceof Collection<?>) {
            for (Object item : (Collection<?>) value) {
                if (item instanceof String) {
                    addPositiveId(out, (String) item, excludeId);
                }
            }
        }
    }

    private static void addPositiveId(Set<String> out, String candidate, String excludeId) {
        if (!isPositiveDigits(candidate)) {
            return;
        }
        String trimmed = candidate.trim();
        if (!trimmed.equals(excludeId)) {
            out.add(trimmed);
        }
    }

    private Object lookupCachedSongAlias(
            BridgeHandles handles,
            ScopeConfig cfg,
            String primaryId,
            Collection<String> altIds,
            Collection2AlbumSession prevSession,
            String slotKey,
            String rawTrackTitle,
            boolean allowEffectiveLookup,
            boolean allowSlotCarry
    ) {
        if (handles == null || primaryId == null) {
            return null;
        }
        Object primaryOrig = handles.originalMetadata(primaryId);
        if (aliasHasSongTitle(primaryOrig) && isAliasObjectAllowedFast(cfg, primaryOrig)) {
            return primaryOrig;
        }
        Object primaryMem = handles.cachedOriginalSongInMemory(primaryId);
        if (aliasHasSongTitle(primaryMem) && isAliasObjectAllowedFast(cfg, primaryMem)) {
            return primaryMem;
        }
        if (allowEffectiveLookup) {
            Object primaryEff = handles.effectiveAlias(primaryId);
            if (aliasHasSongTitle(primaryEff) && isAliasObjectAllowedFast(cfg, primaryEff)) {
                return primaryEff;
            }
        }
        if (altIds != null) {
            for (String altId : altIds) {
                Object altOrig = handles.originalMetadata(altId);
                if (aliasHasSongTitle(altOrig) && isAliasObjectAllowedFast(cfg, altOrig)) {
                    return altOrig;
                }
                Object altMem = handles.cachedOriginalSongInMemory(altId);
                if (aliasHasSongTitle(altMem) && isAliasObjectAllowedFast(cfg, altMem)) {
                    return altMem;
                }
                if (allowEffectiveLookup) {
                    Object altEff = handles.effectiveAlias(altId);
                    if (aliasHasSongTitle(altEff) && isAliasObjectAllowedFast(cfg, altEff)) {
                        return altEff;
                    }
                }
            }
        }
        if (allowSlotCarry && prevSession != null && slotKey != null) {
            TrackSlotCarry prevSlot = prevSession.trackSlots.get(slotKey);
            if (prevSlot != null) {
                if (prevSlot.primaryId != null && !prevSlot.primaryId.equals(primaryId)) {
                    Object prevCandidate = handles.originalMetadata(prevSlot.primaryId);
                    if (!aliasHasSongTitle(prevCandidate) || !isAliasObjectAllowedFast(cfg, prevCandidate)) {
                        prevCandidate = handles.cachedOriginalSongInMemory(prevSlot.primaryId);
                    }
                    if (!aliasHasSongTitle(prevCandidate) || !isAliasObjectAllowedFast(cfg, prevCandidate)) {
                        prevCandidate = null;
                    }
                    if (prevCandidate == null && allowEffectiveLookup) {
                        Object prevEff = handles.effectiveAlias(prevSlot.primaryId);
                        if (aliasHasSongTitle(prevEff) && isAliasObjectAllowedFast(cfg, prevEff)) {
                            prevCandidate = prevEff;
                        }
                    }
                    if (prevCandidate != null) {
                        String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, prevCandidate);
                        if ((altIds != null && altIds.contains(prevSlot.primaryId))
                                || shouldReuseTrackSlotAlias(prevSlot.rawTitle, rawTrackTitle, aliasTitle)) {
                            return prevCandidate;
                        }
                    }
                }
                Object prevResolved = prevSlot.resolvedAlias;
                if (aliasHasSongTitle(prevResolved) && isAliasObjectAllowedFast(cfg, prevResolved)) {
                    String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, prevResolved);
                    if (shouldReuseTrackSlotAlias(prevSlot.rawTitle, rawTrackTitle, aliasTitle)) {
                        return prevResolved;
                    }
                }
            }
        }
        return null;
    }

    private Object lookupCachedAlbumAlias(
            BridgeHandles handles,
            ScopeConfig cfg,
            String primaryId,
            Collection<String> altIds,
            boolean allowEffectiveLookup
    ) {
        if (handles == null || primaryId == null) {
            return null;
        }
        Object fallbackArtistOnly = null;
        Object primaryOrig = handles.originalMetadata(primaryId);
        if (primaryOrig != null && isAliasObjectAllowedFast(cfg, primaryOrig)) {
            if (aliasHasAlbumTitle(primaryOrig)) {
                return primaryOrig;
            }
            fallbackArtistOnly = primaryOrig;
        }
        if (allowEffectiveLookup) {
            Object primaryEff = handles.effectiveAlias(primaryId);
            if (primaryEff != null && isAliasObjectAllowedFast(cfg, primaryEff)) {
                if (aliasHasAlbumTitle(primaryEff)) {
                    return primaryEff;
                }
                if (fallbackArtistOnly == null) {
                    fallbackArtistOnly = primaryEff;
                }
            }
        }
        if (altIds != null) {
            for (String altId : altIds) {
                Object altOrig = handles.originalMetadata(altId);
                if (altOrig != null && isAliasObjectAllowedFast(cfg, altOrig)) {
                    if (aliasHasAlbumTitle(altOrig)) {
                        return altOrig;
                    }
                    if (fallbackArtistOnly == null) {
                        fallbackArtistOnly = altOrig;
                    }
                }
                if (allowEffectiveLookup) {
                    Object altEff = handles.effectiveAlias(altId);
                    if (altEff != null && isAliasObjectAllowedFast(cfg, altEff) && aliasHasAlbumTitle(altEff)) {
                        return altEff;
                    }
                }
            }
        }
        Object memAlbum = handles.cachedOriginalEntityInMemory(handles.localizedEntityAlbum, primaryId, altIds);
        if (memAlbum != null && isAliasObjectAllowedFast(cfg, memAlbum)) {
            if (aliasHasAlbumTitle(memAlbum)) {
                return memAlbum;
            }
            if (fallbackArtistOnly == null) {
                fallbackArtistOnly = memAlbum;
            }
        }
        return fallbackArtistOnly;
    }

    private Object extractTracksArray(Object albumEntity) {
        Object relMapObj = invokeSafe(mediaEntityGetRelationshipsMethod, albumEntity);
        if (!(relMapObj instanceof Map<?, ?>)) {
            return null;
        }
        Object tracksRel = ((Map<?, ?>) relMapObj).get("tracks");
        if (tracksRel == null || relationshipGetEntitiesMethod == null) {
            return null;
        }
        return invokeSafe(relationshipGetEntitiesMethod, tracksRel);
    }

    private String resolveEntityMediaId(BridgeHandles handles, Object entity) {
        if (entity == null) {
            return null;
        }
        String directId = resolveDirectEntityMediaId(handles, entity);
        if (directId != null) {
            return directId;
        }
        Object relMapObj = invokeSafe(mediaEntityGetRelationshipsMethod, entity);
        if (relMapObj instanceof Map<?, ?> && relationshipGetEntitiesMethod != null) {
            Object catalogRel = ((Map<?, ?>) relMapObj).get("catalog");
            if (catalogRel != null) {
                Object catalogEntities = invokeSafe(relationshipGetEntitiesMethod, catalogRel);
                if (catalogEntities instanceof Object[]) {
                    for (Object catalogEntity : (Object[]) catalogEntities) {
                        String catalogId = resolveDirectEntityMediaId(handles, catalogEntity);
                        if (catalogId != null) {
                            return catalogId;
                        }
                    }
                }
            }
        }
        return null;
    }

    private String resolveDirectEntityMediaId(BridgeHandles handles, Object entity) {
        if (entity == null) {
            return null;
        }
        String persistentStr = null;
        if (mediaEntityGetPersistentIdMethod != null) {
            Object pObj = invokeSafe(mediaEntityGetPersistentIdMethod, entity);
            if (pObj instanceof Long && ((Long) pObj).longValue() > 0L) {
                persistentStr = String.valueOf(pObj);
            }
        }
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        String id = handles != null ? handles.entityCatalogId(entity, attrs) : null;
        if (isCatalogIdCandidate(id, persistentStr)) {
            return id.trim();
        }
        if (mediaEntityCatalogIdMethod != null) {
            Object catId = invokeSafe(mediaEntityCatalogIdMethod, entity);
            if (catId instanceof String && isCatalogIdCandidate((String) catId, persistentStr)) {
                return ((String) catId).trim();
            }
        }
        Object rawId = invokeSafe(mediaEntityGetIdMethod, entity);
        if (rawId instanceof String && isCatalogIdCandidate((String) rawId, persistentStr)) {
            return ((String) rawId).trim();
        }
        if (handles != null) {
            String libId = handles.libraryEntityMediaId(entity);
            if (isCatalogIdCandidate(libId, persistentStr)) {
                return libId.trim();
            }
            String attrBindingId = handles.attributeBindingMediaId(attrs);
            if (isCatalogIdCandidate(attrBindingId, persistentStr)) {
                return attrBindingId.trim();
            }
        }
        if (mediaEntityGetLibraryAttributesMethod != null) {
            Object libAttrs = invokeSafe(mediaEntityGetLibraryAttributesMethod, entity);
            if (libAttrs != null) {
                if (libAttrsGetCloudIdMethod != null
                        && libAttrsGetCloudIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object cloudId = invokeSafe(libAttrsGetCloudIdMethod, libAttrs);
                    if (cloudId instanceof String && isCatalogIdCandidate((String) cloudId, persistentStr)) {
                        return ((String) cloudId).trim();
                    }
                }
                if (albumLibAttrsGetStoreIdMethod != null
                        && albumLibAttrsGetStoreIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object storeId = invokeSafe(albumLibAttrsGetStoreIdMethod, libAttrs);
                    if (storeId instanceof String && isCatalogIdCandidate((String) storeId, persistentStr)) {
                        return ((String) storeId).trim();
                    }
                }
                if (itemLibAttrsGetAssetAdamIdMethod != null
                        && itemLibAttrsGetAssetAdamIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object adamObj = invokeSafe(itemLibAttrsGetAssetAdamIdMethod, libAttrs);
                    if (adamObj instanceof Long && ((Long) adamObj).longValue() > 0L) {
                        String adamStr = String.valueOf(adamObj);
                        if (!adamStr.equals(persistentStr)) {
                            return adamStr;
                        }
                    }
                }
                if (itemLibAttrsGetPlaybackIdMethod != null
                        && itemLibAttrsGetPlaybackIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object pbObj = invokeSafe(itemLibAttrsGetPlaybackIdMethod, libAttrs);
                    if (pbObj instanceof String && isCatalogIdCandidate((String) pbObj, persistentStr)) {
                        return ((String) pbObj).trim();
                    }
                }
            }
        }
        return null;
    }

    private void onOriginalOverrideApplied(String mediaId, Object alias) {
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            return;
        }
        String[] accountRaw = handles.accountMetadata(mediaId);
        if (accountRaw != null) {
            recordAliasInSearchIndex(mediaId, accountRaw[0], accountRaw[1], null, alias);
        }
        ScopeConfig cfg = configRef.get();
        if (cfg.optimizeAlbumPage) {
            onCollection2OriginalOverrideApplied(handles, mediaId, alias);
            onArtistProfileOverrideApplied(handles, cfg, mediaId, alias);
        }
        if (cfg.optimizeLibrarySongs) {
            onLibraryOriginalOverrideApplied(handles, cfg, mediaId, alias);
            onLibraryEpoxyOverrideApplied(handles, cfg, mediaId, alias);
        }
    }

    private void onCollection2OriginalOverrideApplied(BridgeHandles handles, String mediaId, Object alias) {
        WeakReference<Collection2AlbumSession> sessionRef = collection2SessionByMediaId.get(mediaId);
        if (sessionRef == null) {
            return;
        }
        Collection2AlbumSession session = sessionRef.get();
        if (session == null || session.cancelled) {
            return;
        }
        Object vm = session.viewModelRef.get();
        if (vm == null || collection2SessionsByVm.get(vm) != session) {
            return;
        }

        String canonicalId = session.aliasIdToPrimaryTrackId.get(mediaId);
        String targetId = canonicalId != null ? canonicalId : mediaId;
        boolean isAlbum = targetId.equals(session.albumMediaId);
        List<WeakReference<Object>> viewEntityRefs = session.viewEntitiesById.get(targetId);
        boolean isViewItem = viewEntityRefs != null && !viewEntityRefs.isEmpty();
        boolean isTrackItem = session.trackEntitiesById.containsKey(targetId);

        String expectedSessionLang = session.hasJapaneseTrackMark ? "ja-JP" : null;
        if (isAlbum) {
            if (!isAllowedForWesternGuard(alias, session.rawAlbumName, session.rawAlbumArtist)
                    || isConflictingAliasForContext(handles, targetId, alias, session.rawAlbumName, session.rawAlbumArtist, expectedSessionLang)) {
                evictPollutedAlbumForIds(handles, targetId, null, alias, session.rawAlbumName);
                return;
            }
        } else if (isTrackItem) {
            String[] rawTrack = session.rawTrackMetaById.get(targetId);
            if (rawTrack != null && (!isAllowedForWesternGuard(alias, rawTrack[0], rawTrack[1])
                    || isConflictingAliasForContext(handles, targetId, alias, rawTrack[0], rawTrack[1], expectedSessionLang))) {
                return;
            }
        } else if (isViewItem) {
            ViewItemMeta meta = session.viewItemMetaById.get(targetId);
            if (meta != null && (!isAllowedForWesternGuard(alias, meta.rawTitle, meta.rawArtist)
                    || isConflictingAliasForContext(handles, targetId, alias, meta.rawTitle, meta.rawArtist, null))) {
                return;
            }
        }

        if (canonicalId != null && !canonicalId.equals(mediaId)) {
            ViewItemMeta viewMeta = session.viewItemMetaById.get(targetId);
            boolean expectAlbumTitle = isAlbum || (viewMeta != null && viewMeta.isAlbumEntity);
            if ((!expectAlbumTitle && aliasHasSongTitle(alias)) || (expectAlbumTitle && aliasHasAlbumTitle(alias))) {
                if (!handles.hasOriginalMetadata(targetId)) {
                    handles.rememberOriginalMetadata(targetId, alias, true);
                }
            }
        }

        ScopeConfig cfg = configRef.get();
        if (isAlbum) {
            recordAliasInSearchIndex(targetId, session.rawAlbumName, session.rawAlbumArtist, session.rawAlbumName, alias);
            if (aliasHasAlbumTitle(alias)) {
                session.albumDirectAliasApplied.set(true);
            }
            String correctedArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
            if (!isBlank(correctedArtist)) {
                Object liveAlbum = vmGetDataMethod != null ? invokeSafe(vmGetDataMethod, vm) : null;
                if (liveAlbum == null) {
                    liveAlbum = session.albumEntityRef.get();
                }
                if (updateMoreByArtistTitleIfNeeded(liveAlbum, session, correctedArtist)) {
                    scheduleCollection2Refresh(handles, session, REFRESH_DEBOUNCE_MS);
                }
            }
        } else if (isTrackItem || !isViewItem) {
            String[] rawTrack = session.rawTrackMetaById.get(targetId);
            if (rawTrack != null) {
                recordAliasInSearchIndex(targetId, rawTrack[0], rawTrack[1], rawTrack[2], alias);
            }
            if (aliasHasSongTitle(alias)) {
                String slotKey = session.trackSlotByPrimaryId.get(targetId);
                if (slotKey != null) {
                    TrackSlotCarry slot = session.trackSlots.get(slotKey);
                    if (slot != null) {
                        slot.resolvedAlias = alias;
                    }
                }
            }
        }

        String sig = aliasSignature(alias);
        String prevSig = session.lastAppliedSignatureById.get(targetId);
        if (!sig.equals(prevSig)) {
            boolean appliedAny = false;
            if (isAlbum) {
                Object entity = session.albumEntityRef.get();
                if (entity != null) {
                    applyAliasToEntityAttributes(entity, alias, true);
                    appliedAny = true;
                }
            } else if (isTrackItem) {
                WeakReference<Object> trackRef = session.trackEntitiesById.get(targetId);
                Object entity = trackRef != null ? trackRef.get() : null;
                if (entity != null) {
                    applyAliasToEntityAttributes(entity, alias, false);
                    appliedAny = true;
                }
            }
            if (isViewItem) {
                ViewItemMeta meta = session.viewItemMetaById.get(targetId);
                boolean viewIsAlbum = meta == null || meta.isAlbumEntity;
                String rawViewTitle = meta != null ? meta.rawTitle : null;
                String rawViewArtist = meta != null ? meta.rawArtist : null;
                if (isAllowedForWesternGuard(alias, rawViewTitle, rawViewArtist)) {
                    recordAliasInSearchIndex(targetId, rawViewTitle, rawViewArtist, viewIsAlbum ? rawViewTitle : null, alias);
                    synchronized (viewEntityRefs) {
                        for (WeakReference<Object> ref : viewEntityRefs) {
                            Object viewEntity = ref != null ? ref.get() : null;
                            if (viewEntity != null && applyAliasToEntityAttributes(viewEntity, alias, viewIsAlbum)) {
                                appliedAny = true;
                            }
                        }
                    }
                    if (appliedAny) {
                        session.sortedViewsDirty.set(true);
                    }
                }
            }
            if (appliedAny || isAlbum || isTrackItem) {
                handles.applyAliasToEntityRefs(targetId, alias);
                if (!targetId.equals(mediaId)) {
                    handles.applyAliasToEntityRefs(mediaId, alias);
                }
                session.lastAppliedSignatureById.put(targetId, sig);
                albumTriggerCount.incrementAndGet();
                scheduleCollection2Refresh(handles, session, REFRESH_DEBOUNCE_MS);
            }
        }

        if (!isAlbum && isTrackItem) {
            if (!session.albumDirectAliasApplied.get()) {
                Object albumEntity = session.albumEntityRef.get();
                if (albumEntity != null && applyTrackAliasToAlbumEntity(albumEntity, alias, cfg)) {
                    persistTrackDerivedAlbumAliasIfNeeded(
                            handles,
                            cfg,
                            session.albumMediaId,
                            albumEntity,
                            session.rawAlbumName,
                            session.rawAlbumArtist,
                            alias
                    );
                    String correctedArtist = currentAlbumArtistName(albumEntity);
                    if (!isBlank(correctedArtist)) {
                        updateMoreByArtistTitleIfNeeded(albumEntity, session, correctedArtist);
                    }
                    albumTriggerCount.incrementAndGet();
                    scheduleCollection2Refresh(handles, session, REFRESH_DEBOUNCE_MS);
                }
            }
            triggerAlbumHeaderResolution(handles, session, alias);
        }
    }

    private void triggerAlbumHeaderResolution(BridgeHandles handles, Collection2AlbumSession session, Object trackAlias) {
        String language = AmppReflect.getStringFieldFast(aliasLanguageField, trackAlias);
        ScopeConfig cfg = configRef.get();
        if (!isBlank(language) && cfg.isLanguageAllowed(language) && !session.pendingSameArtistViewIds.isEmpty()) {
            List<String> drained = new ArrayList<>();
            Iterator<String> it = session.pendingSameArtistViewIds.iterator();
            while (it.hasNext()) {
                String id = it.next();
                it.remove();
                if (id != null) {
                    drained.add(id);
                }
            }
            for (String viewId : drained) {
                ViewItemMeta meta = session.viewItemMetaById.get(viewId);
                String rawTitle = meta != null ? meta.rawTitle : null;
                String rawArtist = meta != null ? meta.rawArtist : null;
                if (shouldTriggerDirectAlbumFetch(cfg, rawTitle, rawArtist, language)) {
                    triggerViewAlbumFetch(handles, session, viewId, meta, language);
                }
            }
        }
        if (session.albumMediaId == null || !session.headerTriggered.compareAndSet(false, true)) {
            return;
        }
        if (handles.hasOriginalMetadata(session.albumMediaId)) {
            return;
        }
        if (!isBlank(language)) {
            handles.rememberOriginalLanguageForArtist(session.albumMediaId, language);
        }
        handles.resetOriginalResolutionState(session.albumMediaId);
        albumTriggerCount.incrementAndGet();
        if (isBlank(language)
                || !handles.resolveOriginalEntityForInApp(session.albumMediaId, language, false, handles.priorityVisible)) {
            handles.ensureOverride(session.albumMediaId, false, handles.priorityVisible, handles.modeOriginalFirst);
        }
    }

    // -------------------------------------------------------------------------
    // 4. Apple Music 7.1.0-1635 Library Details / Recently Added / Library Tab
    // -------------------------------------------------------------------------

    private void installLibraryDetailsHooks(ClassLoader hostLoader) {
        String[] fragNames = new String[]{
                CLS_LIBRARY_DETAILS_PAGE_FRAGMENT,
                CLS_LIBRARY_RECENTLY_ADDED_FRAGMENT,
                CLS_LIBRARY_FRAGMENT
        };
        for (String name : fragNames) {
            Class<?> fragCls = AmppReflect.loadClassOrNull(hostLoader, name);
            if (fragCls == null) {
                context.log("Library fragment not found: " + name, null);
                continue;
            }
            installLibraryFragmentHooks(fragCls);
        }

        Class<?> recyclerCls = AmppReflect.loadClassOrNull(hostLoader, CLS_RECYCLER_VIEW);
        if (recyclerCls != null) {
            Method setScrollStateMethod = AmppReflect.findMethodInHierarchy(recyclerCls, "setScrollState", 1);
            if (setScrollStateMethod != null
                    && setScrollStateMethod.getParameterTypes().length == 1
                    && setScrollStateMethod.getParameterTypes()[0] == int.class
                    && registerObserve(setScrollStateMethod, new PluginObserver() {
                @Override
                public void after(PluginObservation call) {
                    try {
                        if (call.getThrowable() != null) {
                            return;
                        }
                        Object receiver = call.getReceiver();
                        if (!(receiver instanceof ViewGroup)) {
                            return;
                        }
                        LibraryDetailsSession session = librarySessionsByRecyclerView.get(receiver);
                        if (session == null || session.destroyed) {
                            return;
                        }
                        Object[] args = call.getArguments();
                        int state = (args != null && args.length > 0 && args[0] instanceof Integer)
                                ? ((Integer) args[0]).intValue()
                                : -1;
                        session.scrollState = state;
                        if (state == 0) {
                            ArtistSortState sortState = findArtistSortStateForSession(session);
                            if (sortState != null && sortState.resortPending.compareAndSet(true, false)) {
                                scheduleArtistResort(session, sortState, ARTIST_RESORT_IDLE_DELAY_MS);
                            }
                        }
                        if (!configRef.get().optimizeLibrarySongs || session.isRebinding) {
                            return;
                        }
                        requestLibraryScan(session, state != 0);
                    } catch (Throwable ignored) {
                    }
                }
            })) {
                libraryHookCount++;
            }
        }
    }

    private void installLibraryFragmentHooks(Class<?> fragCls) {
        Method onResumeMethod = AmppReflect.findMethodInHierarchy(fragCls, "onResume", 0);
        if (onResumeMethod != null && registerObserve(onResumeMethod, new PluginObserver() {
            @Override
            public void after(PluginObservation call) {
                try {
                    if (call.getThrowable() != null || !configRef.get().optimizeLibrarySongs) {
                        return;
                    }
                    final Object fragment = call.getReceiver();
                    if (fragment == null) {
                        return;
                    }
                    getMainHandler().postDelayed(() -> {
                        try {
                            if (configRef.get().optimizeLibrarySongs) {
                                attachAndTriggerLibraryScan(fragment);
                            }
                        } catch (Throwable err) {
                            context.log("library onResume scan error", err);
                        }
                    }, LIBRARY_REBIND_DEBOUNCE_MS);
                } catch (Throwable err) {
                    context.log("library onResume observe error", err);
                }
            }
        })) {
            libraryHookCount++;
        }

        Method onDestroyViewMethod = AmppReflect.findMethodInHierarchy(fragCls, "onDestroyView", 0);
        if (onDestroyViewMethod != null && registerObserve(onDestroyViewMethod, new PluginObserver() {
            @Override
            public void before(PluginObservation call) {
                try {
                    Object fragment = call.getReceiver();
                    if (fragment != null) {
                        detachLibrarySession(fragment);
                    }
                } catch (Throwable ignored) {
                }
            }
        })) {
            libraryHookCount++;
        }
    }

    private ViewGroup resolveRecyclerViewFromFragment(Object fragment) {
        if (fragment == null) {
            return null;
        }
        Class<?> fragCls = fragment.getClass();
        Object accessor = recyclerAccessorByFragClass.get(fragCls);
        if (accessor == null) {
            Method getter = AmppReflect.findMethodInHierarchy(fragCls, "getRecyclerView", 0);
            if (getter != null && ViewGroup.class.isAssignableFrom(getter.getReturnType())) {
                accessor = getter;
            } else {
                Field field = findRecyclerFieldOnFragment(fragCls, recyclerViewCls);
                accessor = field != null ? field : Boolean.FALSE;
            }
            recyclerAccessorByFragClass.putIfAbsent(fragCls, accessor);
        }
        Object rvObj = null;
        if (accessor instanceof Method) {
            rvObj = invokeSafe((Method) accessor, fragment);
        } else if (accessor instanceof Field) {
            rvObj = AmppReflect.getFieldFast((Field) accessor, fragment);
        }
        return rvObj instanceof ViewGroup ? (ViewGroup) rvObj : null;
    }

    private Handler getMainHandler() {
        BridgeHandles handles = bridgeHandles;
        if (handles != null && handles.mainHandler != null) {
            return handles.mainHandler;
        }
        return fallbackMainHandler;
    }

    private void attachAndTriggerLibraryScan(Object fragment) {
        if (fragment == null) {
            return;
        }
        ViewGroup recyclerView = resolveRecyclerViewFromFragment(fragment);
        if (recyclerView == null) {
            return;
        }

        LibraryDetailsSession existing = librarySessionsByFragment.get(fragment);
        if (existing != null && !existing.destroyed && existing.recyclerViewRef.get() == recyclerView) {
            requestLibraryScan(existing, false);
            return;
        }
        if (existing != null) {
            detachLibrarySession(fragment);
        }

        final LibraryDetailsSession session = new LibraryDetailsSession(fragment, recyclerView);
        session.scanRunnable = () -> {
            session.scanScheduled.set(false);
            session.firstDeferredScanAtMs = 0L;
            try {
                scanVisibleLibraryRows(session);
            } catch (Throwable err) {
                context.log("library scanVisibleLibraryRows error", err);
            }
        };
        session.rebindRunnable = () -> {
            session.rebindScheduled.set(false);
            try {
                BridgeHandles h = bridgeHandles;
                if (h != null) {
                    flushLibraryRebinds(h, session);
                }
            } catch (Throwable err) {
                context.log("library flushLibraryRebinds error", err);
            }
        };
        session.layoutListener = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            try {
                if (!session.destroyed && !session.isRebinding && configRef.get().optimizeLibrarySongs) {
                    requestLibraryScan(session, false);
                }
            } catch (Throwable ignored) {
            }
        };
        session.scrollChangeListener = (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            try {
                if (!session.destroyed && !session.isRebinding && configRef.get().optimizeLibrarySongs) {
                    requestLibraryScan(session, true);
                }
            } catch (Throwable ignored) {
            }
        };

        librarySessionsByFragment.put(fragment, session);
        librarySessionsByRecyclerView.put(recyclerView, session);

        try {
            recyclerView.addOnLayoutChangeListener(session.layoutListener);
        } catch (Throwable ignored) {
        }
        try {
            recyclerView.setOnScrollChangeListener(session.scrollChangeListener);
        } catch (Throwable ignored) {
        }

        requestLibraryScan(session, false);
    }

    private void detachLibrarySession(Object fragment) {
        LibraryDetailsSession session = librarySessionsByFragment.remove(fragment);
        if (session == null) {
            return;
        }
        detachSessionInternal(session);
        for (String mediaId : session.itemsByMediaId.keySet()) {
            WeakReference<LibraryDetailsSession> cur = librarySessionByMediaId.get(mediaId);
            if (cur != null && cur.get() == session) {
                librarySessionByMediaId.remove(mediaId, cur);
            }
        }
    }

    private void detachSessionInternal(LibraryDetailsSession session) {
        session.destroyed = true;
        Handler h = getMainHandler();
        if (session.scanRunnable != null) {
            h.removeCallbacks(session.scanRunnable);
        }
        if (session.rebindRunnable != null) {
            h.removeCallbacks(session.rebindRunnable);
        }
        ViewGroup rv = session.recyclerViewRef.get();
        if (rv != null) {
            synchronized (librarySessionsByRecyclerView) {
                if (librarySessionsByRecyclerView.get(rv) == session) {
                    librarySessionsByRecyclerView.remove(rv);
                }
            }
            if (session.layoutListener != null) {
                try {
                    rv.removeOnLayoutChangeListener(session.layoutListener);
                } catch (Throwable ignored) {
                }
            }
            if (session.scrollChangeListener != null) {
                try {
                    rv.setOnScrollChangeListener(null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void requestLibraryScan(LibraryDetailsSession session, boolean fromScroll) {
        if (session.destroyed || session.scanRunnable == null) {
            return;
        }
        Handler h = getMainHandler();
        if (!fromScroll) {
            if (session.scanScheduled.compareAndSet(false, true)) {
                session.firstDeferredScanAtMs = System.currentTimeMillis();
                h.postDelayed(session.scanRunnable, LIBRARY_SCAN_DEBOUNCE_MS);
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (session.scanScheduled.get()
                && session.firstDeferredScanAtMs > 0L
                && now - session.firstDeferredScanAtMs >= LIBRARY_SCAN_MAX_WAIT_MS) {
            return;
        }
        if (session.scanScheduled.compareAndSet(false, true)) {
            session.firstDeferredScanAtMs = now;
        } else {
            h.removeCallbacks(session.scanRunnable);
        }
        h.postDelayed(session.scanRunnable, LIBRARY_SCAN_DEBOUNCE_MS);
    }

    private void scanVisibleLibraryRows(final LibraryDetailsSession session) {
        if (session.destroyed || !configRef.get().optimizeLibrarySongs) {
            return;
        }
        ViewGroup rv = session.recyclerViewRef.get();
        if (rv == null || !rv.isAttachedToWindow()) {
            return;
        }
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            if (session.bridgeRetryCount < MAX_LIBRARY_BRIDGE_RETRIES) {
                session.bridgeRetryCount++;
                getMainHandler().postDelayed(() -> {
                    try {
                        if (!session.destroyed && configRef.get().optimizeLibrarySongs) {
                            requestLibraryScan(session, false);
                        }
                    } catch (Throwable ignored) {
                    }
                }, 400L);
            } else if (loggedNoBridgeWarning.add("lib-no-bridge")) {
                context.log("Library scan skipped: bridgeHandles not ready", null);
            }
            return;
        }

        int childCount = rv.getChildCount();
        if (childCount == 0) {
            if (session.emptyChildrenRetryCount < MAX_LIBRARY_EMPTY_RETRIES) {
                session.emptyChildrenRetryCount++;
                getMainHandler().postDelayed(() -> {
                    try {
                        if (!session.destroyed && configRef.get().optimizeLibrarySongs) {
                            requestLibraryScan(session, false);
                        }
                    } catch (Throwable ignored) {
                    }
                }, 450L);
            }
            return;
        }
        session.emptyChildrenRetryCount = 0;

        ScopeConfig cfg = configRef.get();
        int count = Math.min(childCount, MAX_LIBRARY_VISIBLE_CHILDREN);
        long nowMs = System.currentTimeMillis();
        List<Object> bindingsToRebind = new ArrayList<>();
        List<String> pendingVisibleIds = new ArrayList<>();
        Set<String> idsToResolve = new LinkedHashSet<>();
        WeakReference<LibraryDetailsSession> sessionRef = new WeakReference<>(session);

        for (int i = 0; i < count; i++) {
            View child = rv.getChildAt(i);
            Object binding = getViewDataBinding(child);
            Object item = extractCollectionItemFromBinding(binding);
            if (item == null || !isSupportedLibraryItem(item)) {
                continue;
            }
            String mediaId = resolveContentItemCatalogMediaId(handles, item);
            if (mediaId == null) {
                continue;
            }

            session.itemsByMediaId.put(mediaId, new WeakReference<>(item));
            librarySessionByMediaId.put(mediaId, sessionRef);

            String[] rawItemMeta = session.rawMetaByMediaId.get(mediaId);
            if (rawItemMeta == null) {
                rawItemMeta = captureLibraryItemRawMeta(handles, item, mediaId);
                if (rawItemMeta != null) {
                    session.rawMetaByMediaId.put(mediaId, rawItemMeta);
                }
            }

            if (!mediaId.equals(session.registeredItems.get(item))) {
                handles.registerPlaybackItem(mediaId, item, false, true);
                session.registeredItems.put(item, mediaId);
            }

            Object alias = handles.effectiveAlias(mediaId);
            boolean isArtistItem = modelArtistItemCls != null && modelArtistItemCls.isInstance(item);
            boolean isAlbumItem = isAlbumLibraryItem(item);
            String rawTitle = rawItemMeta != null ? rawItemMeta[0] : null;
            String rawArtist = rawItemMeta != null && rawItemMeta.length > 1 ? rawItemMeta[1] : null;
            if (alias == null && isArtistItem) {
                alias = handles.lookupSharedOriginalArtistAlias(mediaId, !isBlank(rawArtist) ? rawArtist : rawTitle);
            }
            if (alias != null
                    && isAliasObjectAllowedFast(cfg, alias)
                    && isAllowedForWesternGuard(alias, rawTitle, rawArtist)) {
                if (rawItemMeta != null) {
                    recordAliasInSearchIndex(mediaId, rawItemMeta[0], rawItemMeta[1], rawItemMeta[2], alias);
                }
                String sig = aliasSignature(alias);
                String scopedSig = mediaId + ":" + sig;
                boolean itemNeedsApply = !scopedSig.equals(session.lastAppliedSignatureByItem.get(item));
                boolean bindingNeedsRebind = !scopedSig.equals(session.lastAppliedSignatureByBinding.get(binding));
                if (itemNeedsApply) {
                    applyAliasToLibraryItem(handles, item, alias);
                    session.lastAppliedSignatureByItem.put(item, scopedSig);
                    session.lastAppliedSignatureByMediaId.put(mediaId, sig);
                    if (isArtistItem && cfg.optimizeArtistSorting) {
                        notifyArtistAliasUpdated(session, mediaId, rawArtist, rawTitle, alias);
                    }
                }
                if (itemNeedsApply || bindingNeedsRebind) {
                    session.lastAppliedSignatureByBinding.put(binding, scopedSig);
                    session.lastAppliedSignatureByMediaId.put(mediaId, sig);
                    bindingsToRebind.add(binding);
                }
            }

            // Always schedule original song/album/artist resolution independently of partial
            // artist-only/localized aliases until confirmed original metadata exists.
            if (!handles.hasOriginalMetadata(mediaId)) {
                pendingVisibleIds.add(mediaId);
                if (!isAlbumItem && !isArtistItem) {
                    boolean isJaCtx = ScopeConfig.isJapaneseLanguage(
                            handles.lookupKnownOriginalLanguage(null, rawArtist));
                    if (isJaCtx && cfg.shouldProbeJapaneseHanCandidate(rawTitle, rawArtist, null, true)) {
                        markJapaneseTrackId(mediaId);
                    }
                }
                if (isAlbumItem && session.directAlbumResolveIds.add(mediaId)) {
                    Object memAlbum = handles.cachedOriginalEntityInMemory(
                            handles.localizedEntityAlbum, mediaId, null);
                    if (memAlbum != null
                            && isAliasObjectAllowedFast(cfg, memAlbum)
                            && isAllowedForWesternGuard(memAlbum, rawTitle, rawArtist)) {
                        handles.rememberOriginalMetadata(mediaId, memAlbum, true);
                        applyAliasToLibraryItem(handles, item, memAlbum);
                        String sig = aliasSignature(memAlbum);
                        String scopedSig = mediaId + ":" + sig;
                        session.lastAppliedSignatureByItem.put(item, scopedSig);
                        session.lastAppliedSignatureByBinding.put(binding, scopedSig);
                        session.lastAppliedSignatureByMediaId.put(mediaId, sig);
                        bindingsToRebind.add(binding);
                        if (rawItemMeta != null) {
                            recordAliasInSearchIndex(mediaId, rawItemMeta[0], rawItemMeta[1], rawItemMeta[2], memAlbum);
                        }
                    } else {
                        String genreName = invokeString(albumItemGetGenreNameMethod, item);
                        String targetLang = handles.lookupKnownOriginalLanguage(null, rawArtist);
                        if (!isBlank(targetLang) && !cfg.isLanguageAllowed(targetLang)) {
                            targetLang = null;
                        }
                        if (isBlank(targetLang)) {
                            List<String> genres = !isBlank(genreName)
                                    ? Collections.singletonList(genreName.trim())
                                    : null;
                            targetLang = cfg.inferAlbumOriginalLanguage(genres, rawTitle, rawArtist);
                        }
                        if (!isBlank(targetLang)
                                && shouldTriggerDirectAlbumFetch(cfg, rawTitle, rawArtist, targetLang)) {
                            handles.rememberOriginalLanguageForArtist(mediaId, targetLang);
                            handles.resetOriginalResolutionState(mediaId);
                            handles.resolveOriginalEntityForInApp(
                                    mediaId, handles.localizedEntityAlbum, targetLang, false, handles.priorityVisible
                            );
                            libraryTriggerCount.incrementAndGet();
                        } else {
                            // Always probe SQLite cache on cold start so previously resolved generic-genre
                            // albums still restore after app restart without issuing extra network queries.
                            handles.resetOriginalResolutionState(mediaId);
                            if (handles.resolveCachedOriginalEntity(
                                    mediaId, handles.localizedEntityAlbum, false, handles.priorityVisible)) {
                                libraryTriggerCount.incrementAndGet();
                            } else {
                                session.directAlbumResolveIds.remove(mediaId);
                            }
                        }
                    }
                }
                if (idsToResolve.size() < MAX_LIBRARY_BATCH_IDS) {
                    Integer prevAttemptsObj = session.scheduleAttempts.get(mediaId);
                    int prevAttempts = prevAttemptsObj != null ? prevAttemptsObj.intValue() : 0;
                    Long lastAtObj = session.lastScheduledAtMs.get(mediaId);
                    long lastAtMs = lastAtObj != null ? lastAtObj.longValue() : 0L;
                    if (shouldScheduleLibraryAttempt(prevAttempts, lastAtMs, nowMs)) {
                        boolean allowSchedule = (prevAttempts == 0) || handles.shouldRequestOverride(mediaId);
                        if (allowSchedule) {
                            session.scheduleAttempts.put(mediaId, prevAttempts + 1);
                            session.lastScheduledAtMs.put(mediaId, nowMs);
                            idsToResolve.add(mediaId);
                        }
                    }
                }
            }
        }

        if (!bindingsToRebind.isEmpty()) {
            boolean anyDirectRebound = false;
            session.isRebinding = true;
            try {
                for (Object b : bindingsToRebind) {
                    if (rebindViewDataBinding(b)) {
                        anyDirectRebound = true;
                    }
                }
            } finally {
                session.isRebinding = false;
            }
            if (!anyDirectRebound) {
                fallbackNotifyLibraryFragment(session, rv);
            }
            libraryTriggerCount.addAndGet(bindingsToRebind.size());
        }

        if (!idsToResolve.isEmpty()) {
            List<String> batch = new ArrayList<>(idsToResolve);
            handles.markVisible(pendingVisibleIds.isEmpty() ? batch : pendingVisibleIds);
            session.lastVisibleKeepAliveAtMs = nowMs;
            handles.schedule(batch, handles.priorityVisible, handles.modeOriginalFirst);
            libraryTriggerCount.incrementAndGet();
        } else if (!pendingVisibleIds.isEmpty()
                && nowMs - session.lastVisibleKeepAliveAtMs >= LIBRARY_VISIBLE_KEEPALIVE_MS) {
            session.lastVisibleKeepAliveAtMs = nowMs;
            handles.markVisible(pendingVisibleIds);
        }
    }

    private void onLibraryOriginalOverrideApplied(
            BridgeHandles handles,
            ScopeConfig cfg,
            String mediaId,
            Object alias
    ) {
        WeakReference<LibraryDetailsSession> ref = librarySessionByMediaId.get(mediaId);
        if (ref == null) {
            return;
        }
        LibraryDetailsSession session = ref.get();
        if (session == null || session.destroyed) {
            return;
        }
        Object effective = handles.effectiveAlias(mediaId);
        Object targetAlias = (effective != null && isAliasObjectAllowedFast(cfg, effective)) ? effective : alias;
        String[] rawItemMeta = session.rawMetaByMediaId.get(mediaId);
        if (rawItemMeta == null) {
            rawItemMeta = handles.accountMetadata(mediaId);
        }
        String rawTitle = rawItemMeta != null ? rawItemMeta[0] : null;
        String rawArtist = rawItemMeta != null && rawItemMeta.length > 1 ? rawItemMeta[1] : null;
        if (targetAlias != null
                && isAliasObjectAllowedFast(cfg, targetAlias)
                && isAllowedForWesternGuard(targetAlias, rawTitle, rawArtist)) {
            if (rawItemMeta != null) {
                recordAliasInSearchIndex(
                        mediaId,
                        rawItemMeta[0],
                        rawItemMeta[1],
                        rawItemMeta.length > 2 ? rawItemMeta[2] : null,
                        targetAlias
                );
            }
            if (cfg.optimizeArtistSorting) {
                notifyArtistAliasUpdated(session, mediaId, rawArtist, rawTitle, targetAlias);
            }
            String sig = aliasSignature(targetAlias);
            if (!sig.equals(session.lastAppliedSignatureByMediaId.get(mediaId))) {
                session.pendingRebindMediaIds.add(mediaId);
                scheduleLibraryRebind(handles, session, LIBRARY_REBIND_DEBOUNCE_MS);
            }
        }
    }

    private void scheduleLibraryRebind(
            BridgeHandles handles,
            LibraryDetailsSession session,
            long delayMs
    ) {
        if (session.destroyed || session.rebindRunnable == null) {
            return;
        }
        if (session.rebindScheduled.compareAndSet(false, true)) {
            Handler h = (handles != null && handles.mainHandler != null) ? handles.mainHandler : fallbackMainHandler;
            h.postDelayed(session.rebindRunnable, delayMs);
        }
    }

    private void flushLibraryRebinds(BridgeHandles handles, LibraryDetailsSession session) {
        if (session.destroyed || !configRef.get().optimizeLibrarySongs) {
            session.pendingRebindMediaIds.clear();
            return;
        }
        Set<String> drained = new LinkedHashSet<>();
        Iterator<String> it = session.pendingRebindMediaIds.iterator();
        while (it.hasNext()) {
            String id = it.next();
            it.remove();
            if (id != null) {
                drained.add(id);
            }
        }
        if (drained.isEmpty()) {
            return;
        }

        ScopeConfig cfg = configRef.get();
        for (String id : drained) {
            WeakReference<Object> itemRef = session.itemsByMediaId.get(id);
            Object cachedItem = itemRef != null ? itemRef.get() : null;
            if (cachedItem != null) {
                String[] rawItemMeta = session.rawMetaByMediaId.get(id);
                String rawTitle = rawItemMeta != null ? rawItemMeta[0] : null;
                String rawArtist = rawItemMeta != null && rawItemMeta.length > 1 ? rawItemMeta[1] : null;
                Object eff = handles.effectiveAlias(id);
                if (eff != null
                        && isAliasObjectAllowedFast(cfg, eff)
                        && isAllowedForWesternGuard(eff, rawTitle, rawArtist)) {
                    applyAliasToLibraryItem(handles, cachedItem, eff);
                    String sig = aliasSignature(eff);
                    session.lastAppliedSignatureByItem.put(cachedItem, id + ":" + sig);
                    session.lastAppliedSignatureByMediaId.put(id, sig);
                }
            }
        }

        ViewGroup rv = session.recyclerViewRef.get();
        if (rv == null || !rv.isAttachedToWindow()) {
            return;
        }

        int count = Math.min(rv.getChildCount(), MAX_LIBRARY_VISIBLE_CHILDREN);
        int rebound = 0;
        boolean directUnavailable = (vdbInvalidateAllMethod == null || vdbExecutePendingMethod == null);
        List<String> stillPendingVisibleIds = new ArrayList<>();
        session.isRebinding = true;
        try {
            for (int i = 0; i < count; i++) {
                View child = rv.getChildAt(i);
                Object binding = getViewDataBinding(child);
                Object item = extractCollectionItemFromBinding(binding);
                if (item == null || !isSupportedLibraryItem(item)) {
                    continue;
                }
                String mediaId = resolveContentItemCatalogMediaId(handles, item);
                if (mediaId == null) {
                    continue;
                }
                if (!handles.hasOriginalMetadata(mediaId)) {
                    stillPendingVisibleIds.add(mediaId);
                }
                String[] rawItemMeta = session.rawMetaByMediaId.get(mediaId);
                String rawTitle = rawItemMeta != null ? rawItemMeta[0] : null;
                String rawArtist = rawItemMeta != null && rawItemMeta.length > 1 ? rawItemMeta[1] : null;
                Object eff = handles.effectiveAlias(mediaId);
                if (eff == null && modelArtistItemCls != null && modelArtistItemCls.isInstance(item)) {
                    eff = handles.lookupSharedOriginalArtistAlias(mediaId, !isBlank(rawArtist) ? rawArtist : rawTitle);
                }
                if (eff == null
                        || !isAliasObjectAllowedFast(cfg, eff)
                        || !isAllowedForWesternGuard(eff, rawTitle, rawArtist)) {
                    continue;
                }
                String sig = aliasSignature(eff);
                String scopedSig = mediaId + ":" + sig;
                if (drained.contains(mediaId)
                        || !scopedSig.equals(session.lastAppliedSignatureByItem.get(item))
                        || !scopedSig.equals(session.lastAppliedSignatureByBinding.get(binding))) {
                    applyAliasToLibraryItem(handles, item, eff);
                    session.lastAppliedSignatureByItem.put(item, scopedSig);
                    session.lastAppliedSignatureByBinding.put(binding, scopedSig);
                    session.lastAppliedSignatureByMediaId.put(mediaId, sig);
                    if (rebindViewDataBinding(binding)) {
                        rebound++;
                    } else if (directUnavailable) {
                        rebound++;
                    }
                }
            }
        } finally {
            session.isRebinding = false;
        }

        if (directUnavailable && !drained.isEmpty()) {
            fallbackNotifyLibraryFragment(session, rv);
        }
        if (rebound > 0) {
            libraryTriggerCount.addAndGet(rebound);
        }
        if (!stillPendingVisibleIds.isEmpty()) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - session.lastVisibleKeepAliveAtMs >= LIBRARY_VISIBLE_KEEPALIVE_MS) {
                session.lastVisibleKeepAliveAtMs = nowMs;
                handles.markVisible(stillPendingVisibleIds);
            }
        }
    }

    private void fallbackNotifyLibraryFragment(LibraryDetailsSession session, ViewGroup rv) {
        Object fragment = session != null ? session.fragmentRef.get() : null;
        if (fragment != null
                && libDetailsFragCls != null
                && libDetailsFragCls.isInstance(fragment)
                && libFragRefreshAdapterMethod != null) {
            invokeSafe(libFragRefreshAdapterMethod, fragment, Integer.valueOf(-1));
            return;
        }
        notifyAdapterDataSetChanged(rv);
    }

    private void notifyAdapterDataSetChanged(ViewGroup rv) {
        if (rv == null || recyclerGetAdapterMethod == null) {
            return;
        }
        Object adapter = invokeSafe(recyclerGetAdapterMethod, rv);
        if (adapter == null) {
            return;
        }
        if (adapterNotifyDataSetChangedMethod != null) {
            invokeSafe(adapterNotifyDataSetChangedMethod, adapter);
            return;
        }
        if (adapterObservableField != null && observableNotifyChangedMethod != null) {
            Object observable = AmppReflect.getFieldFast(adapterObservableField, adapter);
            if (observable != null) {
                invokeSafe(observableNotifyChangedMethod, observable);
            }
        }
    }

    private Object getViewDataBinding(View child) {
        if (child == null || vdbGetBindingMethod == null) {
            return null;
        }
        return invokeStaticSafe(vdbGetBindingMethod, child);
    }

    private Object extractCollectionItemFromBinding(Object binding) {
        if (binding == null || collectionItemViewCls == null) {
            return null;
        }
        Object direct = extractDirectCollectionItemField(binding);
        if (direct != null) {
            return direct;
        }
        if (viewDataBindingCls == null) {
            return null;
        }
        // Handle composite layouts (e.g. medium_list_c3_item_0) wrapping a nested ViewDataBinding.
        Field[] candidates = getBindingCandidateFields(binding.getClass());
        for (Field f : candidates) {
            if (f.getType() != Object.class && !viewDataBindingCls.isAssignableFrom(f.getType())) {
                continue;
            }
            Object nested = AmppReflect.getFieldFast(f, binding);
            if (nested != null && nested != binding && viewDataBindingCls.isInstance(nested)) {
                Object nestedItem = extractDirectCollectionItemField(nested);
                if (nestedItem != null) {
                    return nestedItem;
                }
            }
        }
        return null;
    }

    private Object extractDirectCollectionItemField(Object binding) {
        if (binding == null || collectionItemViewCls == null) {
            return null;
        }
        Field[] candidates = getBindingCandidateFields(binding.getClass());
        for (Field f : candidates) {
            Object val = AmppReflect.getFieldFast(f, binding);
            if (val != null && collectionItemViewCls.isInstance(val)) {
                return val;
            }
        }
        return null;
    }

    private Field[] getBindingCandidateFields(Class<?> bindingClass) {
        Field[] cached = bindingCandidateFieldsCache.get(bindingClass);
        if (cached != null) {
            return cached;
        }
        Field[] found = findCollectionItemCandidateFields(bindingClass);
        Field[] value = (found.length > 0) ? found : EMPTY_FIELDS;
        Field[] prev = bindingCandidateFieldsCache.putIfAbsent(bindingClass, value);
        return (prev != null) ? prev : value;
    }

    private Field[] findCollectionItemCandidateFields(Class<?> bindingClass) {
        List<Field> typedFields = new ArrayList<>();
        List<Field> genericFields = new ArrayList<>();
        Class<?> current = bindingClass;
        while (current != null && current != viewDataBindingCls && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Class<?> type = f.getType();
                if (collectionItemViewCls.isAssignableFrom(type)) {
                    f.setAccessible(true);
                    typedFields.add(f);
                } else if (type == Object.class
                        || (viewDataBindingCls != null && viewDataBindingCls.isAssignableFrom(type))) {
                    // R8 erases generated ViewDataBinding item fields to Object or wraps nested ViewDataBindings.
                    f.setAccessible(true);
                    genericFields.add(f);
                }
            }
            current = current.getSuperclass();
        }
        if (typedFields.isEmpty() && genericFields.isEmpty()) {
            return EMPTY_FIELDS;
        }
        List<Field> combined = new ArrayList<>(typedFields.size() + genericFields.size());
        combined.addAll(typedFields);
        combined.addAll(genericFields);
        return combined.toArray(new Field[0]);
    }

    private boolean isAlbumLibraryItem(Object item) {
        if (item == null) {
            return false;
        }
        return (modelAlbumCls != null && modelAlbumCls.isInstance(item))
                || (modelAlbumCollectionItemCls != null && modelAlbumCollectionItemCls.isInstance(item));
    }

    private boolean isSupportedLibraryItem(Object item) {
        if (item == null) {
            return false;
        }
        if (modelSongCls != null && modelSongCls.isInstance(item)) {
            return true;
        }
        if (modelMusicVideoCls != null && modelMusicVideoCls.isInstance(item)) {
            return true;
        }
        if (isAlbumLibraryItem(item)) {
            return true;
        }
        return modelArtistItemCls != null && modelArtistItemCls.isInstance(item);
    }

    static boolean shouldScheduleLibraryAttempt(int prevAttempts, long lastAtMs, long nowMs) {
        if (prevAttempts <= 0) {
            return true;
        }
        if (prevAttempts >= MAX_LIBRARY_SCHEDULE_ATTEMPTS) {
            return false;
        }
        return lastAtMs <= 0L || (nowMs - lastAtMs) >= LIBRARY_RESCHEDULE_COOLDOWN_MS;
    }

    static String selectCatalogMediaIdCandidate(
            String subStoreId,
            String rawId,
            long assetAdamId,
            long reportingAdamId,
            long persistentId,
            String hostMediaId
    ) {
        return selectCatalogMediaIdCandidate(
                subStoreId, rawId, null, assetAdamId, reportingAdamId, persistentId, hostMediaId
        );
    }

    static String selectCatalogMediaIdCandidate(
            String subStoreId,
            String rawId,
            String cloudId,
            long assetAdamId,
            long reportingAdamId,
            long persistentId,
            String hostMediaId
    ) {
        String persistentStr = persistentId > 0L ? String.valueOf(persistentId) : null;
        if (isCatalogIdCandidate(subStoreId, persistentStr)) {
            return subStoreId.trim();
        }
        if (assetAdamId > 0L) {
            String s = String.valueOf(assetAdamId);
            if (!s.equals(persistentStr)) {
                return s;
            }
        }
        if (reportingAdamId > 0L) {
            String s = String.valueOf(reportingAdamId);
            if (!s.equals(persistentStr)) {
                return s;
            }
        }
        if (isCatalogIdCandidate(rawId, persistentStr)) {
            return rawId.trim();
        }
        if (isCatalogIdCandidate(cloudId, persistentStr)) {
            return cloudId.trim();
        }
        if (isCatalogIdCandidate(hostMediaId, persistentStr)) {
            return hostMediaId.trim();
        }
        return null;
    }

    private static boolean isCatalogIdCandidate(String candidate, String persistentStr) {
        if (!isPositiveDigits(candidate)) {
            return false;
        }
        String trimmed = candidate.trim();
        return persistentStr == null || !trimmed.equals(persistentStr);
    }

    private String resolveContentItemCatalogMediaId(BridgeHandles handles, Object item) {
        Object subStoreObj = invokeSafe(itemGetSubscriptionStoreIdMethod, item);
        String subStoreId = subStoreObj instanceof String ? (String) subStoreObj : null;
        Object rawIdObj = invokeSafe(itemGetIdMethod, item);
        String rawId = rawIdObj instanceof String ? (String) rawIdObj : null;
        String cloudId = null;
        if (albumItemGetCloudIdMethod != null && albumItemGetCloudIdMethod.getDeclaringClass().isInstance(item)) {
            cloudId = invokeString(albumItemGetCloudIdMethod, item);
        } else if (artistItemGetCloudIdMethod != null && artistItemGetCloudIdMethod.getDeclaringClass().isInstance(item)) {
            cloudId = invokeString(artistItemGetCloudIdMethod, item);
        }
        Object assetObj = invokeSafe(itemGetAssetAdamIdMethod, item);
        long assetAdamId = assetObj instanceof Long ? ((Long) assetObj).longValue() : 0L;
        Object reportingObj = invokeSafe(itemGetReportingAdamIdMethod, item);
        long reportingAdamId = reportingObj instanceof Long ? ((Long) reportingObj).longValue() : 0L;
        Object persistentObj = invokeSafe(itemGetPersistentIdMethod, item);
        long persistentId = persistentObj instanceof Long ? ((Long) persistentObj).longValue() : 0L;

        String direct = selectCatalogMediaIdCandidate(
                subStoreId, rawId, cloudId, assetAdamId, reportingAdamId, persistentId, null
        );
        if (direct != null) {
            return direct;
        }
        String hostMediaId = handles != null ? handles.contentItemMediaId(item) : null;
        return selectCatalogMediaIdCandidate(
                subStoreId, rawId, cloudId, assetAdamId, reportingAdamId, persistentId, hostMediaId
        );
    }

    private void applyAliasToLibraryItem(BridgeHandles handles, Object item, Object alias) {
        if (item == null || alias == null) {
            return;
        }
        String title = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        String album = AmppReflect.getStringFieldFast(aliasAlbumField, alias);

        if (handles != null && handles.applierApplyPlaybackItemMethod != null) {
            handles.applyAliasToPlaybackItem(item, alias, false);
        }

        if (modelArtistItemCls != null && modelArtistItemCls.isInstance(item)) {
            String targetArtistTitle = !isBlank(artist) ? artist : title;
            if (!isBlank(targetArtistTitle)) {
                invokeSafe(itemSetTitleMethod, item, targetArtistTitle);
            }
            if (!isBlank(artist)) {
                invokeSafe(itemSetArtistNameMethod, item, artist);
            }
        } else if (isAlbumLibraryItem(item)) {
            String targetAlbumTitle = !isBlank(album) ? album : title;
            if (!isBlank(targetAlbumTitle)) {
                invokeSafe(itemSetTitleMethod, item, targetAlbumTitle);
            }
            if (!isBlank(artist)) {
                invokeSafe(itemSetArtistNameMethod, item, artist);
            }
            if (!isBlank(album)) {
                invokeSafe(itemSetCollectionNameMethod, item, album);
            }
        } else {
            if (!isBlank(title)) {
                invokeSafe(itemSetTitleMethod, item, title);
            }
            if (!isBlank(artist)) {
                invokeSafe(itemSetArtistNameMethod, item, artist);
            }
            if (!isBlank(album)) {
                invokeSafe(itemSetCollectionNameMethod, item, album);
            }
        }

        if (modelSongCls != null && modelSongCls.isInstance(item) && !isBlank(artist)) {
            String curSub = AmppReflect.getStringFieldFast(songSubTitleField, item);
            if (curSub != null && !isBlank(curSub) && !artist.equals(curSub)) {
                invokeSafe(itemSetSubTitleMethod, item, artist);
            }
        }
        invokeSafe(itemNotifyChangeMethod, item);
    }

    private boolean rebindViewDataBinding(Object binding) {
        if (binding == null || vdbInvalidateAllMethod == null || vdbExecutePendingMethod == null) {
            return false;
        }
        try {
            vdbInvalidateAllMethod.invoke(binding);
            vdbExecutePendingMethod.invoke(binding);
            return true;
        } catch (Throwable err) {
            context.log("rebindViewDataBinding error", err);
            return false;
        }
    }

    private void scheduleCollection2Refresh(
            final BridgeHandles handles,
            final Collection2AlbumSession session,
            long delayMs
    ) {
        if ((vmRefreshStateMethod == null && vmRefreshDataMethod == null && albumVmGetSortedViewsMethod == null)
                || handles.mainHandler == null
                || session.cancelled) {
            return;
        }
        if (!session.refreshScheduled.compareAndSet(false, true)) {
            return;
        }
        final Runnable task = () -> {
            session.refreshScheduled.set(false);
            session.pendingRefreshRunnable = null;
            if (session.cancelled) {
                return;
            }
            Object vm = session.viewModelRef.get();
            if (vm == null || collection2SessionsByVm.get(vm) != session) {
                return;
            }
            // Always prefer vm.getData() so if Emission 2 (catalog-merged Album) arrived while debouncing,
            // we bump the live catalog Album's tracks array rather than an obsolete Emission 1 LibraryAlbum.
            Object albumEntity = vmGetDataMethod != null ? invokeSafe(vmGetDataMethod, vm) : null;
            if (albumEntity == null) {
                albumEntity = session.albumEntityRef.get();
            }
            if (albumEntity != null) {
                bumpTracksArrayReference(albumEntity);
            }
            // Prefer refreshState() (posts selectedItemStateLiveData) so Transformations.switchMap
            // keeps loadDataFromRepo() subscribed and online catalog sections / "Show Complete Album" arrive intact.
            if (vmRefreshStateMethod != null) {
                try {
                    vmRefreshStateMethod.invoke(vm);
                } catch (Throwable err) {
                    context.log("collection2 refreshState invoke error", err);
                }
            } else if (vmRefreshDataMethod != null) {
                try {
                    vmRefreshDataMethod.invoke(vm);
                } catch (Throwable err) {
                    context.log("collection2 refreshData invoke error", err);
                }
            }
            if (vmPublishHeaderMethod != null) {
                try {
                    vmPublishHeaderMethod.invoke(vm);
                } catch (Throwable err) {
                    context.log("collection2 publishHeader invoke error", err);
                }
            }
            if (session.sortedViewsDirty.compareAndSet(true, false)) {
                refreshAlbumSortedViews(vm, albumEntity, session);
            }
        };
        session.pendingRefreshRunnable = task;
        handles.mainHandler.postDelayed(task, delayMs);
    }

    private void refreshAlbumSortedViews(Object vm, Object albumEntity, Collection2AlbumSession session) {
        if (vm == null
                || albumVmGetSortedViewsMethod == null
                || !albumVmGetSortedViewsMethod.getDeclaringClass().isInstance(vm)) {
            return;
        }
        try {
            Object readonlyFlow = invokeSafe(albumVmGetSortedViewsMethod, vm);
            if (readonlyFlow == null) {
                return;
            }
            Object innerFlow = resolveInnerMutableStateFlow(readonlyFlow);
            if (innerFlow == null || mutableFlowSetValueMethod == null) {
                return;
            }
            List<?> rawSections = null;
            if (albumEntity != null
                    && albumVmBuildSortedViewsMethod != null
                    && albumVmBuildSortedViewsMethod.getParameterTypes()[0].isInstance(albumEntity)) {
                Object built = invokeSafe(albumVmBuildSortedViewsMethod, vm, albumEntity);
                if (built instanceof List<?> && !((List<?>) built).isEmpty()) {
                    rawSections = (List<?>) built;
                }
            }
            if (rawSections == null && mutableFlowGetValueMethod != null) {
                Object current = invokeSafe(mutableFlowGetValueMethod, innerFlow);
                if (current instanceof List<?>) {
                    rawSections = (List<?>) current;
                }
            }
            if (rawSections == null || rawSections.isEmpty()) {
                return;
            }
            Set<String> validKeys = collectAlbumViewKeys(albumEntity);
            List<Object> rebuilt = new ArrayList<>(rawSections.size());
            for (Object section : rawSections) {
                if (section == null) {
                    continue;
                }
                Object cloned = rebuildViewSectionObject(section, validKeys);
                rebuilt.add(cloned != null ? cloned : section);
            }
            VersionedSectionList<Object> versioned = new VersionedSectionList<>(
                    session.sortedViewsVersion.incrementAndGet(), rebuilt);
            mutableFlowSetValueMethod.invoke(innerFlow, versioned);
        } catch (Throwable err) {
            context.log("refreshAlbumSortedViews error", err);
        }
    }

    private Object resolveInnerMutableStateFlow(Object readonlyFlow) {
        Field cachedField = sortedViewsInnerFlowField;
        if (cachedField != null && mutableFlowSetValueMethod != null) {
            Object inner = AmppReflect.getFieldFast(cachedField, readonlyFlow);
            if (inner != null && mutableFlowSetValueMethod.getDeclaringClass().isInstance(inner)) {
                return inner;
            }
        }
        return findMutableStateFlowRecursive(readonlyFlow, 0);
    }

    private Object findMutableStateFlowRecursive(Object candidate, int depth) {
        if (candidate == null || depth > 2) {
            return null;
        }
        Class<?> cls = candidate.getClass();
        Method setVal = AmppReflect.findMethodInHierarchy(cls, "setValue", 1);
        Method getVal = AmppReflect.findMethodInHierarchy(cls, "getValue", 0);
        if (setVal != null && getVal != null && setVal.getReturnType() == void.class) {
            mutableFlowSetValueMethod = setVal;
            mutableFlowGetValueMethod = getVal;
            return candidate;
        }
        Class<?> current = cls;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                    continue;
                }
                Object val = AmppReflect.getFieldFast(f, candidate);
                if (val == null || val == candidate) {
                    continue;
                }
                Object found = findMutableStateFlowRecursive(val, depth + 1);
                if (found != null) {
                    if (depth == 0) {
                        sortedViewsInnerFlowField = f;
                    }
                    return found;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private Set<String> collectAlbumViewKeys(Object albumEntity) {
        Set<String> keys = new HashSet<>(ALBUM_VIEW_KEY_SET);
        if (albumEntity != null && mediaEntityGetViewsMethod != null) {
            Object viewsObj = invokeSafe(mediaEntityGetViewsMethod, albumEntity);
            if (viewsObj instanceof Map<?, ?>) {
                for (Object k : ((Map<?, ?>) viewsObj).keySet()) {
                    if (k instanceof String) {
                        keys.add((String) k);
                    }
                }
            }
        }
        return keys;
    }

    private Object rebuildViewSectionObject(Object section, Set<String> validViewKeys) {
        try {
            if (!ensureViewSectionMeta(section, validViewKeys)) {
                return null;
            }
            String key = (String) viewSectionKeyField.get(section);
            String title = (String) viewSectionTitleField.get(section);
            Object entitiesObj = viewSectionEntitiesField.get(section);
            ArrayList<?> entitiesCopy = entitiesObj instanceof Collection<?>
                    ? new ArrayList<>((Collection<?>) entitiesObj)
                    : new ArrayList<>();
            boolean hasNext = viewSectionHasNextField.getBoolean(section);
            return viewSectionCtor.newInstance(key, title, entitiesCopy, Boolean.valueOf(hasNext));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean ensureViewSectionMeta(Object sample, Set<String> validViewKeys) {
        if (viewSectionCtor != null
                && viewSectionKeyField != null
                && viewSectionTitleField != null
                && viewSectionEntitiesField != null
                && viewSectionHasNextField != null
                && viewSectionCtor.getDeclaringClass().isInstance(sample)) {
            return true;
        }
        Class<?> cls = sample.getClass();
        Constructor<?> matchedCtor = null;
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 4
                    && p[0] == String.class
                    && p[1] == String.class
                    && ArrayList.class.isAssignableFrom(p[2])
                    && p[3] == boolean.class) {
                c.setAccessible(true);
                matchedCtor = c;
                break;
            }
        }
        if (matchedCtor == null) {
            return false;
        }
        List<Field> strFields = new ArrayList<>(2);
        Field arrField = null;
        Field boolField = null;
        for (Field f : cls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            f.setAccessible(true);
            if (f.getType() == String.class) {
                strFields.add(f);
            } else if (ArrayList.class.isAssignableFrom(f.getType())) {
                arrField = f;
            } else if (f.getType() == boolean.class) {
                boolField = f;
            }
        }
        if (strFields.size() != 2 || arrField == null || boolField == null) {
            return false;
        }
        Field keyF = null;
        Field titleF = null;
        String v0 = AmppReflect.getStringFieldFast(strFields.get(0), sample);
        String v1 = AmppReflect.getStringFieldFast(strFields.get(1), sample);
        boolean m0 = v0 != null && validViewKeys.contains(v0);
        boolean m1 = v1 != null && validViewKeys.contains(v1);
        if (m0 && !m1) {
            keyF = strFields.get(0);
            titleF = strFields.get(1);
        } else if (m1 && !m0) {
            keyF = strFields.get(1);
            titleF = strFields.get(0);
        } else {
            // Unambiguous fallback: Kotlin data class synthetic order matches ctor params (a, b).
            keyF = strFields.get(0);
            titleF = strFields.get(1);
        }
        viewSectionCtor = matchedCtor;
        viewSectionKeyField = keyF;
        viewSectionTitleField = titleF;
        viewSectionEntitiesField = arrField;
        viewSectionHasNextField = boolField;
        return true;
    }

    private void bumpTracksArrayReference(Object albumEntity) {
        if (mediaEntityGetRelationshipsMethod == null
                || relationshipGetEntitiesMethod == null
                || relationshipSetEntitiesMethod == null) {
            return;
        }
        try {
            Object relMapObj = mediaEntityGetRelationshipsMethod.invoke(albumEntity);
            if (!(relMapObj instanceof Map<?, ?>)) {
                return;
            }
            Object tracksRel = ((Map<?, ?>) relMapObj).get("tracks");
            if (tracksRel == null) {
                return;
            }
            Object tracks = relationshipGetEntitiesMethod.invoke(tracksRel);
            if (tracks instanceof Object[]) {
                Object[] cloned = ((Object[]) tracks).clone();
                relationshipSetEntitiesMethod.invoke(tracksRel, (Object) cloned);
            }
        } catch (Throwable err) {
            context.log("bumpTracksArrayReference error", err);
        }
    }

    private boolean applyAliasToEntityAttributes(Object entity, Object alias, boolean isAlbum) {
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        if (attrs == null) {
            return false;
        }
        String title = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        String album = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
        boolean changed = false;

        String targetName = isAlbum ? (!isBlank(album) ? album : title) : title;
        if (!isBlank(targetName) && attributesSetNameMethod != null) {
            Object curName = invokeSafe(attributesGetNameMethod, attrs);
            if (!targetName.equals(curName)) {
                invokeSafe(attributesSetNameMethod, attrs, targetName);
                changed = true;
            }
        }
        if (!isBlank(artist) && attributesSetArtistNameMethod != null) {
            Object curArtist = invokeSafe(attributesGetArtistNameMethod, attrs);
            if (!artist.equals(curArtist)) {
                invokeSafe(attributesSetArtistNameMethod, attrs, artist);
                changed = true;
            }
        }
        if (!isAlbum && !isBlank(album) && attributesSetAlbumNameMethod != null) {
            invokeSafe(attributesSetAlbumNameMethod, attrs, album);
        }
        return changed;
    }

    private boolean applyTrackAliasToAlbumEntity(Object albumEntity, Object trackAlias, ScopeConfig cfg) {
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, albumEntity);
        if (attrs == null || trackAlias == null) {
            return false;
        }
        String trackAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, trackAlias);
        String trackArtist = AmppReflect.getStringFieldFast(aliasArtistField, trackAlias);
        String language = AmppReflect.getStringFieldFast(aliasLanguageField, trackAlias);
        boolean changed = false;

        if (attributesSetNameMethod != null) {
            Object curNameObj = invokeSafe(attributesGetNameMethod, attrs);
            String curName = curNameObj instanceof String ? (String) curNameObj : null;
            if (shouldApplyTrackAlbumName(curName, trackAlbum, language, cfg)) {
                invokeSafe(attributesSetNameMethod, attrs, trackAlbum.trim());
                changed = true;
            }
        }
        if (attributesSetArtistNameMethod != null) {
            Object curArtistObj = invokeSafe(attributesGetArtistNameMethod, attrs);
            String curArtist = curArtistObj instanceof String ? (String) curArtistObj : null;
            if (shouldApplyTrackAlbumArtist(curArtist, trackArtist, language, cfg)) {
                invokeSafe(attributesSetArtistNameMethod, attrs, trackArtist.trim());
                changed = true;
            }
        }
        return changed;
    }

    static boolean shouldApplyTrackAlbumName(
            String currentAlbumName,
            String trackAlbumName,
            String language,
            ScopeConfig cfg
    ) {
        if (isBlank(trackAlbumName)) {
            return false;
        }
        String next = trackAlbumName.trim();
        String cur = currentAlbumName == null ? "" : currentAlbumName.trim();
        if (next.equals(cur)) {
            return false;
        }
        if (cur.isEmpty()) {
            return true;
        }
        if (cfg != null && cfg.isEnglishLanguage(language)) {
            return ScopeConfig.isWesternRestorationAlias(next, null, cur, null);
        }
        if (ScopeConfig.isSuspiciousJapaneseLatinFallback(language, next, cur)) {
            return false;
        }
        return true;
    }

    static boolean shouldApplyTrackAlbumArtist(
            String currentAlbumArtist,
            String trackArtist,
            String language,
            ScopeConfig cfg
    ) {
        if (isBlank(trackArtist)) {
            return false;
        }
        String next = trackArtist.trim();
        String cur = currentAlbumArtist == null ? "" : currentAlbumArtist.trim();
        if (next.equals(cur)) {
            return false;
        }
        if (cur.isEmpty()) {
            return true;
        }
        String curLower = cur.toLowerCase(Locale.ROOT);
        if ("various artists".equals(curLower) || "群星".equals(cur) || cur.contains("合辑")) {
            return false;
        }
        if (isLikelyCollaborationArtist(next)) {
            return false;
        }
        if (cfg != null && cfg.isEnglishLanguage(language)) {
            return ScopeConfig.isWesternRestorationAlias(null, next, null, cur);
        }
        if (ScopeConfig.isSuspiciousJapaneseLatinFallback(language, next, cur)) {
            return false;
        }
        return true;
    }

    private void persistTrackDerivedAlbumAliasIfNeeded(
            BridgeHandles handles,
            ScopeConfig cfg,
            String albumMediaId,
            Object albumEntity,
            String rawAlbumName,
            String rawAlbumArtist,
            Object trackAlias
    ) {
        if (handles == null || cfg == null || !isPositiveDigits(albumMediaId) || trackAlias == null) {
            return;
        }
        String trackAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, trackAlias);
        String language = AmppReflect.getStringFieldFast(aliasLanguageField, trackAlias);
        if (isBlank(trackAlbum) || isBlank(language) || !cfg.isLanguageAllowed(language)) {
            return;
        }
        if (!shouldApplyTrackAlbumName(rawAlbumName, trackAlbum, language, cfg)) {
            return;
        }
        Object existing = handles.originalMetadata(albumMediaId);
        if (existing != null
                && aliasHasAlbumTitle(existing)
                && isAllowedForWesternGuard(existing, rawAlbumName, rawAlbumArtist)) {
            return;
        }
        String resolvedArtist = null;
        if (!isBlank(rawAlbumArtist)) {
            Object artistAlias = handles.lookupSharedOriginalArtistAlias(null, rawAlbumArtist);
            if (artistAlias != null
                    && isAliasObjectAllowedFast(cfg, artistAlias)
                    && isAllowedForWesternGuard(artistAlias, null, rawAlbumArtist)) {
                String candidate = AmppReflect.getStringFieldFast(aliasArtistField, artistAlias);
                if (isBlank(candidate)) {
                    candidate = AmppReflect.getStringFieldFast(aliasTitleField, artistAlias);
                }
                if (!isBlank(candidate)) {
                    resolvedArtist = candidate.trim();
                }
            }
        }
        if (isBlank(resolvedArtist) && albumEntity != null) {
            String curArtist = currentAlbumArtistName(albumEntity);
            if (!isBlank(curArtist)) {
                resolvedArtist = curArtist.trim();
            }
        }
        String cleanAlbum = trackAlbum.trim();
        String cleanArtist = resolvedArtist == null ? "" : resolvedArtist;
        Object synthesized = handles.createAlias(cleanAlbum, cleanArtist, language.trim(), cleanAlbum);
        if (synthesized == null) {
            return;
        }
        handles.putPersistentOriginalEntity("ALBUM", albumMediaId, synthesized);
        handles.rememberOriginalMetadata(albumMediaId, synthesized, true);
        handles.applyAliasToEntityRefs(albumMediaId, synthesized);
        handles.refreshDataBindings(albumMediaId, synthesized);
        recordAliasInSearchIndex(albumMediaId, rawAlbumName, rawAlbumArtist, rawAlbumName, synthesized);
        context.log("Persisted track-derived album alias: id=" + albumMediaId + ", album=" + cleanAlbum + ", lang=" + language.trim(), null);
    }

    private static boolean isLikelyCollaborationArtist(String artist) {
        if (isBlank(artist)) {
            return false;
        }
        String lower = artist.toLowerCase(Locale.ROOT);
        return lower.contains("feat.")
                || lower.contains("feat ")
                || lower.contains("ft.")
                || lower.contains("ft ")
                || lower.contains(" & ")
                || lower.contains("、")
                || lower.contains("×")
                || lower.contains(" x ")
                || lower.contains(" vs ")
                || lower.contains(" with ");
    }

    private String aliasSignature(Object alias) {
        String title = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        String album = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
        return (title == null ? "" : title) + "|" + (artist == null ? "" : artist) + "|" + (album == null ? "" : album);
    }

    private void captureBridgeFromHost(Object host) {
        if (bridgeCaptured || host == null) {
            return;
        }
        synchronized (bridgeLock) {
            if (bridgeCaptured) {
                return;
            }
            Object bridge = findBridgeInstanceOnHost(host);
            if (bridge == null) {
                return;
            }
            BridgeHandles handles = BridgeHandles.create(bridge, context);
            if (handles != null) {
                purgeLockFreeStoreMaps(handles, configRef.get());
                this.bridgeHandles = handles;
                this.bridgeCaptured = true;
                context.log("Captured HleMetadataSurfaceBridge successfully", null);
                seedSearchIndexFromBridgeAsync(handles, configRef.get());
                final List<LibraryDetailsSession> activeSessions;
                synchronized (librarySessionsByFragment) {
                    activeSessions = new ArrayList<>(librarySessionsByFragment.values());
                }
                if (!activeSessions.isEmpty()) {
                    handles.mainHandler.post(() -> {
                        for (LibraryDetailsSession session : activeSessions) {
                            try {
                                if (!session.destroyed && configRef.get().optimizeLibrarySongs) {
                                    requestLibraryScan(session, false);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }
        }
    }

    private Object findBridgeInstanceOnHost(Object host) {
        Class<?> current = host.getClass();
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object val = f.get(host);
                    if (val != null && CLS_SURFACE_BRIDGE.equals(val.getClass().getName())) {
                        return val;
                    }
                } catch (Throwable ignored) {
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private void purgeLockFreeStoreMaps(BridgeHandles handles, ScopeConfig cfg) {
        if (!cfg.filterCachedAliases) {
            return;
        }
        int purged = 0;
        purged += purgeConcurrentAliasMap(handles.storeOriginalMetadataMap, cfg);
        purged += purgeConcurrentAliasMap(handles.storeOriginalArtistMap, cfg);
        purged += purgeConcurrentAliasMap(handles.storeSharedOriginalArtistMap, cfg);
        purged += purgeConcurrentLanguageMap(handles.storeOriginalLanguageMap, cfg);
        if (purged > 0) {
            blockedCount.addAndGet(purged);
            context.log("Purged " + purged + " pre-warmed store entries", null);
        }
    }

    private int purgeConcurrentAliasMap(ConcurrentHashMap<?, ?> map, ScopeConfig cfg) {
        if (map == null || map.isEmpty()) {
            return 0;
        }
        int removed = 0;
        try {
            Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<?, ?> entry = it.next();
                Object val = entry.getValue();
                if (val != null && !isAliasObjectAllowedFast(cfg, val)) {
                    it.remove();
                    removed++;
                }
            }
        } catch (Throwable ignored) {
        }
        return removed;
    }

    private int purgeConcurrentLanguageMap(ConcurrentHashMap<?, ?> map, ScopeConfig cfg) {
        if (map == null || map.isEmpty()) {
            return 0;
        }
        int removed = 0;
        try {
            Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<?, ?> entry = it.next();
                Object val = entry.getValue();
                if (val instanceof String && !cfg.isLanguageAllowed((String) val)) {
                    it.remove();
                    removed++;
                }
            }
        } catch (Throwable ignored) {
        }
        return removed;
    }

    static Object invokeSafe(Method m, Object target, Object... args) {
        if (m == null) {
            return null;
        }
        if (target == null && !Modifier.isStatic(m.getModifiers())) {
            return null;
        }
        try {
            return m.invoke(target, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeStaticSafe(Method m, Object... args) {
        return invokeSafe(m, null, args);
    }

    private static boolean isDigits(String s) {
        if (s == null) {
            return false;
        }
        String t = s.trim();
        if (t.isEmpty()) {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            if (!Character.isDigit(t.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPositiveDigits(String s) {
        if (!isDigits(s)) {
            return false;
        }
        String t = s.trim();
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) != '0') {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static final class LibraryDetailsSession {
        final WeakReference<Object> fragmentRef;
        final WeakReference<ViewGroup> recyclerViewRef;
        View.OnLayoutChangeListener layoutListener;
        View.OnScrollChangeListener scrollChangeListener;
        Runnable scanRunnable;
        Runnable rebindRunnable;
        final Map<String, WeakReference<Object>> itemsByMediaId = new ConcurrentHashMap<>();
        final Map<String, String[]> rawMetaByMediaId = new ConcurrentHashMap<>();
        final Map<String, Long> lastScheduledAtMs = new ConcurrentHashMap<>();
        final Map<String, Integer> scheduleAttempts = new ConcurrentHashMap<>();
        final Map<Object, String> registeredItems = Collections.synchronizedMap(new WeakHashMap<>());
        final Map<Object, String> lastAppliedSignatureByItem = Collections.synchronizedMap(new WeakHashMap<>());
        final Map<Object, String> lastAppliedSignatureByBinding = Collections.synchronizedMap(new WeakHashMap<>());
        final Map<String, String> lastAppliedSignatureByMediaId = new ConcurrentHashMap<>();
        final Set<String> pendingRebindMediaIds = ConcurrentHashMap.newKeySet();
        final Set<String> directAlbumResolveIds = ConcurrentHashMap.newKeySet();
        final AtomicBoolean scanScheduled = new AtomicBoolean(false);
        final AtomicBoolean rebindScheduled = new AtomicBoolean(false);
        volatile long firstDeferredScanAtMs = 0L;
        volatile long lastVisibleKeepAliveAtMs = 0L;
        volatile int bridgeRetryCount = 0;
        volatile int emptyChildrenRetryCount = 0;
        volatile int scrollState = 0;
        volatile boolean isRebinding = false;
        volatile boolean destroyed = false;

        LibraryDetailsSession(Object fragment, ViewGroup recyclerView) {
            this.fragmentRef = new WeakReference<>(fragment);
            this.recyclerViewRef = new WeakReference<>(recyclerView);
        }
    }

    private static final class TrackSlotCarry {
        final String primaryId;
        final String rawTitle;
        volatile Object resolvedAlias;

        TrackSlotCarry(String primaryId, String rawTitle, Object resolvedAlias) {
            this.primaryId = primaryId;
            this.rawTitle = rawTitle;
            this.resolvedAlias = resolvedAlias;
        }
    }

    private static final class Collection2AlbumSession {
        final WeakReference<Object> viewModelRef;
        final WeakReference<Object> albumEntityRef;
        final WeakReference<Object> tracksArrayRef;
        final WeakReference<Object> firstTrackRef;
        final String albumMediaId;
        final String rawAlbumName;
        final String rawAlbumArtist;
        final Map<String, WeakReference<Object>> trackEntitiesById;
        final Map<String, String[]> rawTrackMetaById;
        final Map<String, String> aliasIdToPrimaryTrackId;
        final Map<String, String> trackSlotByPrimaryId;
        final Map<String, TrackSlotCarry> trackSlots;
        final Set<String> registeredLookupIds;
        final Map<String, String> lastAppliedSignatureById;
        final Map<String, List<WeakReference<Object>>> viewEntitiesById = new ConcurrentHashMap<>();
        final Map<String, ViewItemMeta> viewItemMetaById = new ConcurrentHashMap<>();
        final Set<String> pendingSameArtistViewIds = ConcurrentHashMap.newKeySet();
        final AtomicBoolean sortedViewsDirty = new AtomicBoolean(false);
        final AtomicLong sortedViewsVersion = new AtomicLong(0L);
        final AtomicBoolean refreshScheduled = new AtomicBoolean(false);
        final AtomicBoolean headerTriggered = new AtomicBoolean(false);
        final AtomicBoolean albumDirectAliasApplied;
        final boolean hasWesternTrackMark;
        final boolean hasJapaneseTrackMark;
        volatile String rawMoreByArtistTitle = null;
        volatile String lastAppliedMoreByArtistTitle = null;
        volatile boolean cancelled = false;
        volatile Runnable pendingRefreshRunnable = null;

        Collection2AlbumSession(
                Object viewModel,
                Object albumEntity,
                Object tracksArray,
                Object firstTrack,
                String albumMediaId,
                String rawAlbumName,
                String rawAlbumArtist,
                Map<String, WeakReference<Object>> trackEntitiesById,
                Map<String, String[]> rawTrackMetaById,
                Map<String, String> aliasIdToPrimaryTrackId,
                Map<String, String> trackSlotByPrimaryId,
                Map<String, TrackSlotCarry> trackSlots,
                Set<String> registeredLookupIds,
                Map<String, String> lastAppliedSignatureById,
                boolean albumDirectAliasApplied,
                boolean hasWesternTrackMark,
                boolean hasJapaneseTrackMark
        ) {
            this.viewModelRef = new WeakReference<>(viewModel);
            this.albumEntityRef = new WeakReference<>(albumEntity);
            this.tracksArrayRef = new WeakReference<>(tracksArray);
            this.firstTrackRef = new WeakReference<>(firstTrack);
            this.albumMediaId = albumMediaId;
            this.rawAlbumName = rawAlbumName;
            this.rawAlbumArtist = rawAlbumArtist;
            this.trackEntitiesById = trackEntitiesById;
            this.rawTrackMetaById = rawTrackMetaById;
            this.aliasIdToPrimaryTrackId = aliasIdToPrimaryTrackId;
            this.trackSlotByPrimaryId = trackSlotByPrimaryId;
            this.trackSlots = trackSlots;
            this.registeredLookupIds = registeredLookupIds;
            this.lastAppliedSignatureById = lastAppliedSignatureById;
            this.albumDirectAliasApplied = new AtomicBoolean(albumDirectAliasApplied);
            this.hasWesternTrackMark = hasWesternTrackMark;
            this.hasJapaneseTrackMark = hasJapaneseTrackMark;
        }
    }

    static final class VersionedSectionList<E> extends ArrayList<E> {
        final long version;

        VersionedSectionList(long version, Collection<? extends E> items) {
            super(items);
            this.version = version;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof VersionedSectionList<?>)) {
                return false;
            }
            return this.version == ((VersionedSectionList<?>) o).version;
        }

        @Override
        public int hashCode() {
            return Long.hashCode(version);
        }
    }

    private static final class ViewItemMeta {
        final String viewKey;
        final String rawTitle;
        final String rawArtist;
        final List<String> genres;
        final boolean sameArtistView;
        final boolean isAlbumEntity;
        final AtomicBoolean directTriggered = new AtomicBoolean(false);

        ViewItemMeta(
                String viewKey,
                String rawTitle,
                String rawArtist,
                List<String> genres,
                boolean sameArtistView,
                boolean isAlbumEntity
        ) {
            this.viewKey = viewKey;
            this.rawTitle = rawTitle;
            this.rawArtist = rawArtist;
            this.genres = genres;
            this.sameArtistView = sameArtistView;
            this.isAlbumEntity = isAlbumEntity;
        }
    }

    private static final class ArtistSortState {
        final WeakReference<Object> dbiRef;
        volatile WeakReference<Object> dataSourceRef;
        final int itemCount;
        final String[] rawNames;
        final String[] catalogIds;
        volatile String[] resolvedDisplayNames;
        volatile int[] sortedToNative;
        volatile List<ArtistSectionSorter.SectionSpec> sectionSpecs;
        volatile Vector<Object> sectionsVector;
        final List<ArtistSectionSorter.SectionSpec> nativeSectionsSnapshot;
        volatile boolean active = true;
        volatile boolean sortingEnabled = true;
        final AtomicBoolean resortPending = new AtomicBoolean(false);
        final AtomicBoolean resortScheduled = new AtomicBoolean(false);

        ArtistSortState(
                Object dbi,
                int itemCount,
                String[] rawNames,
                String[] catalogIds,
                String[] resolvedDisplayNames,
                int[] sortedToNative,
                List<ArtistSectionSorter.SectionSpec> sectionSpecs,
                Vector<Object> sectionsVector,
                List<ArtistSectionSorter.SectionSpec> nativeSectionsSnapshot
        ) {
            this.dbiRef = new WeakReference<>(dbi);
            this.itemCount = itemCount;
            this.rawNames = rawNames;
            this.catalogIds = catalogIds;
            this.resolvedDisplayNames = resolvedDisplayNames;
            this.sortedToNative = sortedToNative;
            this.sectionSpecs = sectionSpecs;
            this.sectionsVector = sectionsVector;
            this.nativeSectionsSnapshot = nativeSectionsSnapshot;
        }
    }

    private static final class LibraryEpoxySession {
        final WeakReference<Object> controllerRef;
        final boolean isCompose;
        final Map<String, List<WeakReference<Object>>> entitiesById = new ConcurrentHashMap<>();
        final Map<String, String[]> rawMetaById = new ConcurrentHashMap<>();
        final Map<String, String> entityKindById = new ConcurrentHashMap<>();
        final Map<String, String> primaryIdByAltId = new ConcurrentHashMap<>();
        final Map<String, String> lastAppliedSignatureById = new ConcurrentHashMap<>();
        final Set<String> triggeredResolveIds = ConcurrentHashMap.newKeySet();
        final AtomicBoolean rebuildScheduled = new AtomicBoolean(false);
        final AtomicBoolean summaryLogged = new AtomicBoolean(false);
        volatile Runnable pendingRebuildRunnable = null;
        volatile int bridgeRetryCount = 0;

        LibraryEpoxySession(Object controller, boolean isCompose) {
            this.controllerRef = new WeakReference<>(controller);
            this.isCompose = isCompose;
        }
    }

    // -------------------------------------------------------------------------
    // 4c. Apple Music 7.1.0-1635 library2 LibraryMainContentEpoxyController Grid
    // -------------------------------------------------------------------------

    static String formatOriginalEntityCacheKey(String entityKind, String mediaId) {
        if (isBlank(entityKind) || isBlank(mediaId)) {
            return null;
        }
        String norm = entityKind.trim().toUpperCase(Locale.ROOT);
        String trimmedId = mediaId.trim();
        if ("SONG".equals(norm) || "ENTITY_SONG".equals(norm)) {
            return "V2:ENTITY_SONG:" + trimmedId;
        }
        if ("VERIFIED_SONG".equals(norm)) {
            return "V2:VERIFIED_SONG:" + trimmedId;
        }
        if ("ALBUM".equals(norm) || "ENTITY_ALBUM".equals(norm)) {
            return "V2:ALBUM:" + trimmedId;
        }
        if ("ARTIST".equals(norm) || "ENTITY_ARTIST".equals(norm)) {
            return "V2:ARTIST:" + trimmedId;
        }
        return "V2:" + norm + ":" + trimmedId;
    }

    static String classifyLibraryRecentEntityKind(String entityType) {
        if (isBlank(entityType)) {
            return null;
        }
        String lower = entityType.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("album")) {
            return "ALBUM";
        }
        if (lower.contains("artist")) {
            return "ARTIST";
        }
        if (lower.contains("song") || lower.contains("music-video") || lower.contains("music_video")) {
            return "SONG";
        }
        return null;
    }

    private void installLibraryMainEpoxyHooks(ClassLoader hostLoader) {
        Class<?> ctrlCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_MAIN_EPOXY_CONTROLLER);
        if (ctrlCls == null) {
            context.log("library epoxy: LibraryMainContentEpoxyController not found", null);
            return;
        }
        List<Method> buildMethods = AmppReflect.findMethods(ctrlCls, "buildModels", 5);
        if (buildMethods.isEmpty()) {
            context.log("library epoxy: buildModels(5) not found", null);
            return;
        }
        for (Method buildMethod : buildMethods) {
            if (registerObserve(buildMethod, new PluginObserver() {
                @Override
                public void before(PluginObservation call) {
                    try {
                        if (!configRef.get().optimizeLibrarySongs) {
                            return;
                        }
                        Object controller = call.getReceiver();
                        Object[] args = call.getArguments();
                        if (controller == null || args == null || args.length < 3 || !(args[2] instanceof Iterable<?>)) {
                            return;
                        }
                        BridgeHandles handles = bridgeHandles;
                        if (handles == null) {
                            return;
                        }
                        LibraryEpoxySession session = getOrCreateLibraryEpoxySession(controller, false);
                        preApplyLibraryEpoxyAliasesSync(handles, configRef.get(), session, (Iterable<?>) args[2]);
                    } catch (Throwable err) {
                        context.log("library epoxy buildModels before error", err);
                    }
                }

                @Override
                public void after(PluginObservation call) {
                    try {
                        if (call.getThrowable() != null || !configRef.get().optimizeLibrarySongs) {
                            return;
                        }
                        Object controller = call.getReceiver();
                        Object[] args = call.getArguments();
                        if (controller == null || args == null || args.length < 3 || !(args[2] instanceof Iterable<?>)) {
                            return;
                        }
                        List<Object> snapshot = new ArrayList<>();
                        for (Object entity : (Iterable<?>) args[2]) {
                            if (entity != null) {
                                snapshot.add(entity);
                                if (snapshot.size() >= MAX_LIBRARY_EPOXY_RECENT_ITEMS) {
                                    break;
                                }
                            }
                        }
                        if (snapshot.isEmpty()) {
                            return;
                        }
                        LibraryEpoxySession session = getOrCreateLibraryEpoxySession(controller, false);
                        getMainHandler().post(() -> {
                            try {
                                processLibraryEpoxyRecentItems(session, snapshot);
                            } catch (Throwable err) {
                                context.log("library epoxy process error", err);
                            }
                        });
                    } catch (Throwable err) {
                        context.log("library epoxy buildModels after error", err);
                    }
                }
            })) {
                libraryEpoxyHookCount++;
                libraryHookCount++;
            }
        }
    }

    private void installLibraryComposeHooks(ClassLoader hostLoader) {
        Class<?> fragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_COMPOSE_CONTENT_FRAGMENT);
        if (fragCls == null) {
            context.log("library compose: LibraryComposeContentFragment not found", null);
            return;
        }
        Method getVmMethod = AmppReflect.findMethodInHierarchy(fragCls, "getLibraryViewModel", 0);
        if (getVmMethod == null) {
            Class<?> baseFragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_BASE_ACTIVITY_FRAGMENT);
            if (baseFragCls != null) {
                getVmMethod = AmppReflect.findMethodInHierarchy(baseFragCls, "getLibraryViewModel", 0);
            }
        }
        baseFragGetLibraryVmMethod = getVmMethod;
        Class<?> libVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_VIEW_MODEL);
        if (libVmCls != null) {
            libVmGetRecentItemsLiveResultMethod = AmppReflect.findMethodInHierarchy(
                    libVmCls, "getRecentItemsLiveResult", 0);
        }
        List<Method> pageContentMethods = AmppReflect.findMethods(fragCls, "PageContent", 2);
        if (pageContentMethods.isEmpty()) {
            context.log("library compose: PageContent(2) not found", null);
            return;
        }
        for (Method pageContentMethod : pageContentMethods) {
            if (registerObserve(pageContentMethod, new PluginObserver() {
                @Override
                public void before(PluginObservation call) {
                    try {
                        if (!configRef.get().optimizeLibrarySongs) {
                            return;
                        }
                        Object fragment = call.getReceiver();
                        if (fragment == null) {
                            return;
                        }
                        Iterable<?> recentItems = extractLibraryComposeRecentItems(fragment);
                        if (recentItems == null) {
                            return;
                        }
                        BridgeHandles handles = bridgeHandles;
                        if (handles == null) {
                            return;
                        }
                        LibraryEpoxySession session = getOrCreateLibraryEpoxySession(fragment, true);
                        preApplyLibraryEpoxyAliasesSync(handles, configRef.get(), session, recentItems);
                    } catch (Throwable err) {
                        context.log("library compose PageContent before error", err);
                    }
                }

                @Override
                public void after(PluginObservation call) {
                    try {
                        if (call.getThrowable() != null || !configRef.get().optimizeLibrarySongs) {
                            return;
                        }
                        Object fragment = call.getReceiver();
                        if (fragment == null) {
                            return;
                        }
                        Iterable<?> recentItems = extractLibraryComposeRecentItems(fragment);
                        if (recentItems == null) {
                            return;
                        }
                        List<Object> snapshot = new ArrayList<>();
                        for (Object entity : recentItems) {
                            if (entity != null) {
                                snapshot.add(entity);
                                if (snapshot.size() >= MAX_LIBRARY_EPOXY_RECENT_ITEMS) {
                                    break;
                                }
                            }
                        }
                        if (snapshot.isEmpty()) {
                            return;
                        }
                        LibraryEpoxySession session = getOrCreateLibraryEpoxySession(fragment, true);
                        getMainHandler().post(() -> {
                            try {
                                processLibraryEpoxyRecentItems(session, snapshot);
                            } catch (Throwable err) {
                                context.log("library compose process error", err);
                            }
                        });
                    } catch (Throwable err) {
                        context.log("library compose PageContent after error", err);
                    }
                }
            })) {
                libraryComposeHookCount++;
                libraryHookCount++;
            }
        }
    }

    private Iterable<?> extractLibraryComposeRecentItems(Object fragment) {
        if (fragment == null) {
            return null;
        }
        Method getVm = baseFragGetLibraryVmMethod;
        if (getVm == null) {
            getVm = AmppReflect.findMethodInHierarchy(fragment.getClass(), "getLibraryViewModel", 0);
            baseFragGetLibraryVmMethod = getVm;
        }
        Object vm = invokeSafe(getVm, fragment);
        if (vm == null) {
            return null;
        }
        Method getLiveResult = libVmGetRecentItemsLiveResultMethod;
        if (getLiveResult == null) {
            getLiveResult = AmppReflect.findMethodInHierarchy(vm.getClass(), "getRecentItemsLiveResult", 0);
            libVmGetRecentItemsLiveResultMethod = getLiveResult;
        }
        Object liveData = invokeSafe(getLiveResult, vm);
        if (liveData == null) {
            return null;
        }
        Method getValue = liveDataGetValueMethod;
        if (getValue == null) {
            getValue = AmppReflect.findMethodInHierarchy(liveData.getClass(), "getValue", 0);
            liveDataGetValueMethod = getValue;
        }
        Object val = invokeSafe(getValue, liveData);
        return val instanceof Iterable<?> ? (Iterable<?>) val : null;
    }

    private LibraryEpoxySession getOrCreateLibraryEpoxySession(Object controller, boolean isCompose) {
        synchronized (libraryEpoxySessionsByController) {
            LibraryEpoxySession existing = libraryEpoxySessionsByController.get(controller);
            if (existing != null) {
                return existing;
            }
            LibraryEpoxySession created = new LibraryEpoxySession(controller, isCompose);
            libraryEpoxySessionsByController.put(controller, created);
            return created;
        }
    }

    private void cancelLibraryEpoxySession(Handler handler, LibraryEpoxySession session) {
        if (session == null) {
            return;
        }
        session.rebuildScheduled.set(false);
        Runnable pending = session.pendingRebuildRunnable;
        session.pendingRebuildRunnable = null;
        if (pending != null && handler != null) {
            handler.removeCallbacks(pending);
        }
    }

    private void reprocessLibraryEpoxySessionFromController(LibraryEpoxySession session) {
        if (session == null || !configRef.get().optimizeLibrarySongs) {
            return;
        }
        Object controller = session.controllerRef.get();
        if (controller == null) {
            return;
        }
        Iterable<?> recentItems;
        if (session.isCompose) {
            recentItems = extractLibraryComposeRecentItems(controller);
        } else {
            if (typed5DataFields == null || typed5DataFields.length < 3) {
                return;
            }
            Object data3 = AmppReflect.getFieldFast(typed5DataFields[2], controller);
            recentItems = data3 instanceof Iterable<?> ? (Iterable<?>) data3 : null;
        }
        if (recentItems == null) {
            return;
        }
        List<Object> snapshot = new ArrayList<>();
        for (Object entity : recentItems) {
            if (entity != null) {
                snapshot.add(entity);
                if (snapshot.size() >= MAX_LIBRARY_EPOXY_RECENT_ITEMS) {
                    break;
                }
            }
        }
        if (!snapshot.isEmpty()) {
            processLibraryEpoxyRecentItems(session, snapshot);
        }
    }

    private void preApplyLibraryEpoxyAliasesSync(
            BridgeHandles handles,
            ScopeConfig cfg,
            LibraryEpoxySession session,
            Iterable<?> recentItems
    ) {
        int visited = 0;
        for (Object entity : recentItems) {
            if (entity == null) {
                continue;
            }
            if (++visited > MAX_LIBRARY_EPOXY_RECENT_ITEMS) {
                break;
            }
            String kind = classifyLibraryRecentEntityKind(invokeString(mediaEntityGetTypeMethod, entity));
            if (kind == null) {
                continue;
            }
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            if (attrs == null) {
                continue;
            }
            String mediaId = resolveEntityMediaId(handles, entity);
            if (mediaId == null) {
                continue;
            }
            String[] raw = captureRecentEntityRawMeta(handles, session, mediaId, attrs);
            String rawTitle = raw != null ? raw[0] : null;
            String rawArtist = raw != null ? raw[1] : null;
            Set<String> altIds = collectAlternateEntityMediaIds(handles, entity, mediaId);
            Object alias = lookupInMemoryRecentAlias(handles, cfg, mediaId, altIds, kind, rawTitle, rawArtist);
            if (alias != null) {
                if (applyAliasToRecentEntity(entity, alias, kind)) {
                    session.lastAppliedSignatureById.put(mediaId, aliasSignature(alias));
                }
            }
        }
    }

    private void processLibraryEpoxyRecentItems(LibraryEpoxySession session, List<Object> snapshot) {
        ScopeConfig cfg = configRef.get();
        if (session == null || snapshot == null || snapshot.isEmpty() || !cfg.optimizeLibrarySongs) {
            return;
        }
        Object controller = session.controllerRef.get();
        if (controller == null) {
            return;
        }
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            if (session.bridgeRetryCount < MAX_LIBRARY_EPOXY_BRIDGE_RETRIES) {
                session.bridgeRetryCount++;
                getMainHandler().postDelayed(() -> {
                    try {
                        processLibraryEpoxyRecentItems(session, snapshot);
                    } catch (Throwable ignored) {
                    }
                }, 400L);
            }
            return;
        }
        session.bridgeRetryCount = 0;

        WeakReference<LibraryEpoxySession> sessionRef = new WeakReference<>(session);
        List<String> visibleIds = new ArrayList<>();
        List<String> songIdsToSchedule = new ArrayList<>();
        List<String> composeRefreshIds = session.isCompose ? new ArrayList<>() : null;
        List<Object> composeRefreshAliases = session.isCompose ? new ArrayList<>() : null;
        int preHitCount = 0;
        int triggeredCount = 0;
        boolean anyMutated = false;

        for (Object entity : snapshot) {
            if (entity == null) {
                continue;
            }
            String kind = classifyLibraryRecentEntityKind(invokeString(mediaEntityGetTypeMethod, entity));
            if (kind == null) {
                continue;
            }
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            if (attrs == null) {
                continue;
            }
            String mediaId = resolveEntityMediaId(handles, entity);
            if (mediaId == null) {
                continue;
            }

            Set<String> altIds = collectAlternateEntityMediaIds(handles, entity, mediaId);
            Set<String> allIds = new LinkedHashSet<>();
            allIds.add(mediaId);
            allIds.addAll(altIds);

            registerEntityWeakRef(session.entitiesById, mediaId, entity);
            session.entityKindById.put(mediaId, kind);
            libraryEpoxySessionByMediaId.put(mediaId, sessionRef);
            for (String altId : altIds) {
                libraryEpoxySessionByMediaId.putIfAbsent(altId, sessionRef);
                session.primaryIdByAltId.putIfAbsent(altId, mediaId);
                // AM++ may fire the override callback with an alternate id (catalog/cloud id),
                // so the session must be able to find the entity under every known id.
                registerEntityWeakRef(session.entitiesById, altId, entity);
                session.entityKindById.putIfAbsent(altId, kind);
            }

            String[] raw = captureRecentEntityRawMeta(handles, session, mediaId, attrs);
            if (raw != null) {
                for (String altId : altIds) {
                    session.rawMetaById.putIfAbsent(altId, raw);
                }
            }
            String rawTitle = raw != null ? raw[0] : null;
            String rawArtist = raw != null ? raw[1] : null;
            String rawAlbum = raw != null ? raw[2] : null;

            if ("ALBUM".equals(kind)) {
                handles.registerLibraryEntity(mediaId, entity, handles.kindAlbum, attrs, false, true);
            } else if ("SONG".equals(kind)) {
                handles.registerLibraryEntity(mediaId, entity, handles.kindSong, attrs, false, true);
            }
            handles.mergeLookupIds(mediaId, allIds);
            handles.markCatalogContent(mediaId);

            Object alias = lookupInMemoryRecentAlias(handles, cfg, mediaId, altIds, kind, rawTitle, rawArtist);
            if (alias != null) {
                preHitCount++;
                if (!handles.hasOriginalMetadata(mediaId) && aliasMatchesEntityKind(alias, kind)) {
                    handles.rememberOriginalMetadata(mediaId, alias, true);
                }
                recordAliasInSearchIndex(mediaId, rawTitle, rawArtist, rawAlbum, alias);
                boolean mutated = applyAliasToRecentEntity(entity, alias, kind);
                if (mutated) {
                    anyMutated = true;
                    if (session.isCompose) {
                        composeRefreshIds.add(mediaId);
                        composeRefreshAliases.add(alias);
                    }
                }
                session.lastAppliedSignatureById.put(mediaId, aliasSignature(alias));
            }

            if (!handles.hasOriginalMetadata(mediaId) && session.triggeredResolveIds.add(mediaId)) {
                visibleIds.add(mediaId);
                if ("ALBUM".equals(kind)) {
                    String targetLang = handles.lookupKnownOriginalLanguage(null, rawArtist);
                    if (!isBlank(targetLang) && !cfg.isLanguageAllowed(targetLang)) {
                        targetLang = null;
                    }
                    if (isBlank(targetLang)) {
                        List<String> genres = new ArrayList<>();
                        collectAttributesGenres(attrs, genres);
                        targetLang = cfg.inferAlbumOriginalLanguage(genres, rawTitle, rawArtist);
                    }
                    if (!isBlank(targetLang)
                            && shouldTriggerDirectAlbumFetch(cfg, rawTitle, rawArtist, targetLang)) {
                        handles.rememberOriginalLanguageForArtist(mediaId, targetLang);
                        handles.resetOriginalResolutionState(mediaId);
                        if (handles.resolveOriginalEntityForInApp(
                                mediaId, handles.localizedEntityAlbum, targetLang, false, handles.priorityVisible)) {
                            libraryTriggerCount.incrementAndGet();
                            triggeredCount++;
                        } else {
                            session.triggeredResolveIds.remove(mediaId);
                        }
                    } else {
                        // Read persisted SQLite V2:ALBUM entry asynchronously without blind catalog requests.
                        handles.resetOriginalResolutionState(mediaId);
                        if (handles.resolveCachedOriginalEntity(
                                mediaId, handles.localizedEntityAlbum, false, handles.priorityVisible)) {
                            libraryTriggerCount.incrementAndGet();
                            triggeredCount++;
                        } else {
                            session.triggeredResolveIds.remove(mediaId);
                        }
                    }
                } else if ("SONG".equals(kind)) {
                    boolean isJaCtx = ScopeConfig.isJapaneseLanguage(
                            handles.lookupKnownOriginalLanguage(null, rawArtist));
                    if (isJaCtx && cfg.shouldProbeJapaneseHanCandidate(rawTitle, rawArtist, null, true)) {
                        markJapaneseTrackId(mediaId);
                    }
                    songIdsToSchedule.add(mediaId);
                    triggeredCount++;
                } else if ("ARTIST".equals(kind)) {
                    handles.resetOriginalResolutionState(mediaId);
                    String artistLang = handles.lookupKnownOriginalLanguage(
                            mediaId, !isBlank(rawArtist) ? rawArtist : rawTitle);
                    boolean invoked;
                    if (!isBlank(artistLang) && cfg.isLanguageAllowed(artistLang)) {
                        invoked = handles.resolveOriginalEntityForInApp(
                                mediaId, handles.localizedEntityArtist, artistLang, false, handles.priorityVisible);
                    } else {
                        invoked = handles.resolveCachedOriginalEntity(
                                mediaId, handles.localizedEntityArtist, false, handles.priorityVisible);
                    }
                    if (invoked) {
                        libraryTriggerCount.incrementAndGet();
                        triggeredCount++;
                    } else {
                        session.triggeredResolveIds.remove(mediaId);
                    }
                }
            }
        }

        if (!visibleIds.isEmpty()) {
            handles.markVisible(visibleIds);
            handles.enrichLibraryEntitiesForResolution(visibleIds);
        }
        if (!songIdsToSchedule.isEmpty()) {
            handles.schedule(songIdsToSchedule, handles.priorityVisible, handles.modeOriginalFirst);
            libraryTriggerCount.incrementAndGet();
        }
        if (anyMutated) {
            if (session.isCompose) {
                for (int i = 0; i < composeRefreshIds.size(); i++) {
                    handles.refreshComposeStates(composeRefreshIds.get(i), composeRefreshAliases.get(i));
                }
            } else {
                scheduleLibraryEpoxyRebuild(session, LIBRARY_EPOXY_REBUILD_DEBOUNCE_MS);
            }
        }
        if (triggeredCount > 0 || (preHitCount > 0 && session.summaryLogged.compareAndSet(false, true))) {
            context.log(
                    "libRecent(" + (session.isCompose ? "compose" : "epoxy")
                            + "): items=" + snapshot.size()
                            + ", preHit=" + preHitCount
                            + ", triggered=" + triggeredCount,
                    null
            );
        }
    }

    private void onLibraryEpoxyOverrideApplied(
            BridgeHandles handles,
            ScopeConfig cfg,
            String mediaId,
            Object alias
    ) {
        WeakReference<LibraryEpoxySession> ref = libraryEpoxySessionByMediaId.get(mediaId);
        if (ref == null) {
            return;
        }
        LibraryEpoxySession session = ref.get();
        if (session == null || session.controllerRef.get() == null) {
            return;
        }
        Object effective = handles.effectiveAlias(mediaId);
        Object targetAlias = (effective != null && isAliasObjectAllowedFast(cfg, effective)) ? effective : alias;
        if (targetAlias == null || !isAliasObjectAllowedFast(cfg, targetAlias)) {
            return;
        }
        String[] raw = session.rawMetaById.get(mediaId);
        if (raw == null) {
            raw = handles.accountMetadata(mediaId);
        }
        String rawTitle = raw != null ? raw[0] : null;
        String rawArtist = raw != null && raw.length > 1 ? raw[1] : null;
        String rawAlbum = raw != null && raw.length > 2 ? raw[2] : null;
        if (!isAllowedForWesternGuard(targetAlias, rawTitle, rawArtist)) {
            return;
        }
        if (raw != null) {
            recordAliasInSearchIndex(mediaId, rawTitle, rawArtist, rawAlbum, targetAlias);
        }
        String kind = session.entityKindById.get(mediaId);
        if (kind == null) {
            kind = "ALBUM";
        }
        boolean mutated = false;
        List<WeakReference<Object>> refs = session.entitiesById.get(mediaId);
        if (refs != null) {
            synchronized (refs) {
                Iterator<WeakReference<Object>> it = refs.iterator();
                while (it.hasNext()) {
                    Object entity = it.next().get();
                    if (entity == null) {
                        it.remove();
                        continue;
                    }
                    if (applyAliasToRecentEntity(entity, targetAlias, kind)) {
                        mutated = true;
                    }
                }
            }
        }
        String sig = aliasSignature(targetAlias);
        String prevSig = session.lastAppliedSignatureById.get(mediaId);
        if (mutated || !sig.equals(prevSig)) {
            session.lastAppliedSignatureById.put(mediaId, sig);
            if (session.isCompose) {
                handles.refreshComposeStates(mediaId, targetAlias);
                String primaryId = session.primaryIdByAltId.get(mediaId);
                if (primaryId != null && !primaryId.equals(mediaId)) {
                    handles.refreshComposeStates(primaryId, targetAlias);
                }
            } else {
                scheduleLibraryEpoxyRebuild(session, LIBRARY_EPOXY_REBUILD_DEBOUNCE_MS);
            }
        }
    }

    private void scheduleLibraryEpoxyRebuild(LibraryEpoxySession session, long delayMs) {
        if (session == null || typed5SetDataMethod == null || typed5DataFields == null) {
            return;
        }
        if (!session.rebuildScheduled.compareAndSet(false, true)) {
            return;
        }
        Runnable task = () -> {
            session.rebuildScheduled.set(false);
            session.pendingRebuildRunnable = null;
            Object controller = session.controllerRef.get();
            if (controller == null || !configRef.get().optimizeLibrarySongs) {
                return;
            }
            Field[] fields = typed5DataFields;
            if (fields == null || fields.length < 5) {
                return;
            }
            try {
                Object d1 = AmppReflect.getFieldFast(fields[0], controller);
                Object d2 = AmppReflect.getFieldFast(fields[1], controller);
                Object d3 = AmppReflect.getFieldFast(fields[2], controller);
                Object d4 = AmppReflect.getFieldFast(fields[3], controller);
                Object d5 = AmppReflect.getFieldFast(fields[4], controller);
                if (d3 == null) {
                    return;
                }
                // Typed5EpoxyController.requestModelBuild() throws unless called through setData().
                typed5SetDataMethod.invoke(controller, d1, d2, d3, d4, d5);
                libraryTriggerCount.incrementAndGet();
            } catch (Throwable err) {
                context.log("library epoxy setData rebuild error", err);
            }
        };
        session.pendingRebuildRunnable = task;
        getMainHandler().postDelayed(task, delayMs);
    }

    private static void registerEntityWeakRef(
            Map<String, List<WeakReference<Object>>> map,
            String mediaId,
            Object entity
    ) {
        List<WeakReference<Object>> list = map.computeIfAbsent(
                mediaId, k -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (list) {
            Iterator<WeakReference<Object>> it = list.iterator();
            while (it.hasNext()) {
                Object existing = it.next().get();
                if (existing == null) {
                    it.remove();
                } else if (existing == entity) {
                    return;
                }
            }
            list.add(new WeakReference<>(entity));
        }
    }

    private String[] captureRecentEntityRawMeta(
            BridgeHandles handles,
            LibraryEpoxySession session,
            String mediaId,
            Object attrs
    ) {
        String[] existing = session.rawMetaById.get(mediaId);
        if (existing != null) {
            return existing;
        }
        String[] snap = handles.attributeSnapshot(attrs);
        String[] acc = handles.accountMetadata(mediaId);
        String rawTitle = firstNonBlank(
                snap != null ? snap[0] : null,
                acc != null ? acc[0] : null,
                invokeString(attributesGetNameMethod, attrs)
        );
        String rawArtist = firstNonBlank(
                snap != null ? snap[1] : null,
                acc != null ? acc[1] : null,
                invokeString(attributesGetArtistNameMethod, attrs)
        );
        String rawAlbum = firstNonBlank(
                snap != null ? snap[2] : null,
                invokeString(attributesGetAlbumNameMethod, attrs),
                null
        );
        if (isBlank(rawTitle) && isBlank(rawArtist) && isBlank(rawAlbum)) {
            return null;
        }
        String[] created = new String[]{rawTitle, rawArtist, rawAlbum};
        String[] prev = session.rawMetaById.putIfAbsent(mediaId, created);
        return prev != null ? prev : created;
    }

    private Object lookupInMemoryRecentAlias(
            BridgeHandles handles,
            ScopeConfig cfg,
            String mediaId,
            Collection<String> altIds,
            String kind,
            String rawTitle,
            String rawArtist
    ) {
        Object candidate = null;
        if ("ALBUM".equals(kind)) {
            candidate = lookupCachedAlbumAlias(handles, cfg, mediaId, altIds, true);
        } else if ("SONG".equals(kind)) {
            candidate = lookupCachedSongAlias(handles, cfg, mediaId, altIds, null, null, rawTitle, true, false);
        } else if ("ARTIST".equals(kind)) {
            candidate = handles.originalMetadata(mediaId);
            if (candidate == null || !isAliasObjectAllowedFast(cfg, candidate)) {
                candidate = handles.effectiveAlias(mediaId);
            }
            if (candidate == null || !isAliasObjectAllowedFast(cfg, candidate)) {
                candidate = handles.lookupSharedOriginalArtistAlias(
                        mediaId, !isBlank(rawArtist) ? rawArtist : rawTitle);
            }
            if (candidate == null || !isAliasObjectAllowedFast(cfg, candidate)) {
                candidate = handles.cachedOriginalEntityInMemory(handles.localizedEntityArtist, mediaId, altIds);
            }
        }
        if (candidate != null
                && isAliasObjectAllowedFast(cfg, candidate)
                && isAllowedForWesternGuard(candidate, rawTitle, rawArtist)) {
            return candidate;
        }
        return null;
    }

    private boolean aliasMatchesEntityKind(Object alias, String kind) {
        if (alias == null || kind == null) {
            return false;
        }
        if ("ALBUM".equals(kind)) {
            return aliasHasAlbumTitle(alias);
        }
        if ("ARTIST".equals(kind)) {
            return !isBlank(AmppReflect.getStringFieldFast(aliasArtistField, alias))
                    || !isBlank(AmppReflect.getStringFieldFast(aliasTitleField, alias));
        }
        return aliasHasSongTitle(alias);
    }

    private boolean applyAliasToRecentEntity(Object entity, Object alias, String kind) {
        if ("ARTIST".equals(kind)) {
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            if (attrs == null || alias == null) {
                return false;
            }
            String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
            if (isBlank(artist)) {
                artist = AmppReflect.getStringFieldFast(aliasTitleField, alias);
            }
            if (isBlank(artist)) {
                return false;
            }
            boolean changed = false;
            if (attributesSetNameMethod != null) {
                Object curName = invokeSafe(attributesGetNameMethod, attrs);
                if (!artist.equals(curName)) {
                    invokeSafe(attributesSetNameMethod, attrs, artist);
                    changed = true;
                }
            }
            if (attributesSetArtistNameMethod != null) {
                Object curArtist = invokeSafe(attributesGetArtistNameMethod, attrs);
                if (!artist.equals(curArtist)) {
                    invokeSafe(attributesSetArtistNameMethod, attrs, artist);
                    changed = true;
                }
            }
            return changed;
        }
        return applyAliasToEntityAttributes(entity, alias, "ALBUM".equals(kind));
    }

    // -------------------------------------------------------------------------
    // 4d. Apple Music 7.1.0-1635 Artist Profile (Canvas/Flat Shelves & PathRoom)
    // -------------------------------------------------------------------------

    static boolean isArtistProfileCrossArtistShelf(String shelfKey) {
        if (isBlank(shelfKey)) {
            return false;
        }
        String lower = shelfKey.trim().toLowerCase(Locale.ROOT);
        return lower.contains("similar")
                || lower.contains("appears-on")
                || lower.contains("appears_on")
                || lower.contains("playlist")
                || lower.contains("radio")
                || lower.contains("more_to_see")
                || lower.contains("more-to-see")
                || lower.contains("concert");
    }

    static boolean isArtistProfileContainerType(String entityType) {
        if (isBlank(entityType)) {
            return false;
        }
        return entityType.trim().toLowerCase(Locale.ROOT).startsWith("canvas-shelves-");
    }

    static String extractArtistIdFromPath(String path) {
        if (isBlank(path)) {
            return null;
        }
        Matcher matcher = PATH_ROOM_ARTIST_ID_PATTERN.matcher(path);
        if (matcher.find()) {
            String id = matcher.group(1);
            return !isBlank(id) ? id : null;
        }
        return null;
    }

    static boolean isArtistSingleShelfPath(String path) {
        if (isBlank(path) || extractArtistIdFromPath(path) == null) {
            return false;
        }
        String lower = path.trim().toLowerCase(Locale.ROOT);
        if (isArtistProfileCrossArtistShelf(lower)) {
            return false;
        }
        return lower.contains("/view/singles")
                || lower.contains("/view/full-albums")
                || lower.contains("/view/live-albums")
                || lower.contains("/view/compilation-albums")
                || lower.contains("/view/featured-albums")
                || lower.contains("/view/top-songs")
                || lower.contains("/view/top-music-videos")
                || lower.contains("/view/music-videos")
                || lower.contains("/view/essential-albums")
                || lower.contains("/view/latest-release")
                || lower.contains("/albums")
                || lower.contains("/songs")
                || lower.contains("/music-videos");
    }

    static boolean isItemArtistMatchingRoomArtist(String itemArtist, String roomArtist) {
        if (isBlank(itemArtist) || isBlank(roomArtist)) {
            return false;
        }
        String itemLower = itemArtist.trim().toLowerCase(Locale.ROOT);
        String roomLower = roomArtist.trim().toLowerCase(Locale.ROOT);
        if (itemLower.equals(roomLower)) {
            return true;
        }
        return roomLower.length() >= 2 && itemLower.contains(roomLower);
    }

    static String findDominantArtist(List<String> artists) {
        if (artists == null || artists.isEmpty()) {
            return null;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> canonical = new HashMap<>();
        int total = 0;
        for (String raw : artists) {
            if (isBlank(raw)) {
                continue;
            }
            String trimmed = raw.trim();
            String key = trimmed.toLowerCase(Locale.ROOT);
            total++;
            Integer prev = counts.get(key);
            counts.put(key, prev == null ? 1 : prev.intValue() + 1);
            if (!canonical.containsKey(key)) {
                canonical.put(key, trimmed);
            }
        }
        if (total == 0) {
            return null;
        }
        String topKey = null;
        int topCount = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue().intValue() > topCount) {
                topCount = e.getValue().intValue();
                topKey = e.getKey();
            }
        }
        if (topKey == null) {
            return null;
        }
        String topArtist = canonical.get(topKey);
        int matched = 0;
        for (String raw : artists) {
            if (!isBlank(raw) && isItemArtistMatchingRoomArtist(raw, topArtist)) {
                matched++;
            }
        }
        return matched * 100 >= total * 60 ? topArtist : null;
    }

    private static final class ArtistShelfItem {
        final Object entity;
        final String kind;
        final boolean sameArtist;
        final String shelfKey;

        ArtistShelfItem(Object entity, String kind, boolean sameArtist, String shelfKey) {
            this.entity = entity;
            this.kind = kind;
            this.sameArtist = sameArtist;
            this.shelfKey = shelfKey;
        }
    }

    private static final class ArtistProfileSession {
        final WeakReference<Object> ownerRef;
        final boolean isComposeProfile;
        final boolean isPathRoom;
        final boolean isEpoxyRoom;
        final boolean isPagedEpoxyRoom;
        final AtomicBoolean roomPathInitialized = new AtomicBoolean(false);
        volatile String roomPath;
        volatile String roomArtistId;
        volatile boolean isCrossArtistRoom;
        volatile String artistMediaId;
        volatile String rawArtistName;
        volatile String resolvedArtistLang;
        final Map<String, List<WeakReference<Object>>> entitiesById = new ConcurrentHashMap<>();
        final Map<String, String[]> rawMetaById = new ConcurrentHashMap<>();
        final Map<String, String> entityKindById = new ConcurrentHashMap<>();
        final Map<String, String> primaryIdByAltId = new ConcurrentHashMap<>();
        final Set<String> triggeredResolveIds = ConcurrentHashMap.newKeySet();
        final Set<String> pendingSameArtistAlbumIds = ConcurrentHashMap.newKeySet();
        final AtomicBoolean artistHeaderTriggered = new AtomicBoolean(false);
        final AtomicBoolean summaryLogged = new AtomicBoolean(false);
        final AtomicLong roomStateVersion = new AtomicLong(0L);
        final AtomicBoolean roomRefreshPending = new AtomicBoolean(false);
        final AtomicInteger roomRefreshRetryCount = new AtomicInteger(0);
        final Set<Object> pendingEpoxyEntities = Collections.newSetFromMap(new IdentityHashMap<>());
        final Set<String> queuedEpoxyEntityIds = ConcurrentHashMap.newKeySet();
        final AtomicBoolean epoxyBatchPending = new AtomicBoolean(false);
        final AtomicBoolean epoxyRefreshPending = new AtomicBoolean(false);
        final Map<String, String> builtDisplaySigById = new ConcurrentHashMap<>();
        volatile int bridgeRetryCount = 0;

        ArtistProfileSession(Object owner, boolean isComposeProfile) {
            this(owner, isComposeProfile, false, false, false);
        }

        ArtistProfileSession(Object owner, boolean isComposeProfile, boolean isPathRoom) {
            this(owner, isComposeProfile, isPathRoom, false, false);
        }

        ArtistProfileSession(
                Object owner,
                boolean isComposeProfile,
                boolean isPathRoom,
                boolean isEpoxyRoom,
                boolean isPagedEpoxyRoom
        ) {
            this.ownerRef = new WeakReference<>(owner);
            this.isComposeProfile = isComposeProfile;
            this.isPathRoom = isPathRoom;
            this.isEpoxyRoom = isEpoxyRoom;
            this.isPagedEpoxyRoom = isPagedEpoxyRoom;
        }
    }

    private void installArtistProfileHooks(ClassLoader hostLoader) {
        // 1. Compose Artist page (GenericProfileViewModel.setUiState / onCleared)
        Class<?> profileVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_GENERIC_PROFILE_VIEW_MODEL);
        if (profileVmCls != null) {
            List<Method> setUiStateMethods = AmppReflect.findMethods(profileVmCls, "setUiState", 1);
            for (Method m : setUiStateMethods) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        try {
                            if (!configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            Object vm = call.getReceiver();
                            Object[] args = call.getArguments();
                            if (vm == null || args == null || args.length < 1 || args[0] == null) {
                                return;
                            }
                            Object profileEntity = extractProfileEntityFromState(args[0]);
                            if (!isArtistProfileEntity(profileEntity)) {
                                return;
                            }
                            BridgeHandles handles = bridgeHandles;
                            if (handles == null) {
                                return;
                            }
                            ArtistProfileSession session = getOrCreateArtistProfileSession(vm, true);
                            preApplyArtistProfileSync(handles, configRef.get(), session, profileEntity);
                        } catch (Throwable err) {
                            context.log("artistProfile setUiState before error", err);
                        }
                    }

                    @Override
                    public void after(PluginObservation call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            Object vm = call.getReceiver();
                            Object[] args = call.getArguments();
                            if (vm == null || args == null || args.length < 1 || args[0] == null) {
                                return;
                            }
                            Object profileEntity = extractProfileEntityFromState(args[0]);
                            if (!isArtistProfileEntity(profileEntity)) {
                                return;
                            }
                            ArtistProfileSession session = getOrCreateArtistProfileSession(vm, true);
                            getMainHandler().post(() -> {
                                try {
                                    processArtistProfileAsync(session, profileEntity);
                                } catch (Throwable err) {
                                    context.log("artistProfile process error", err);
                                }
                            });
                        } catch (Throwable err) {
                            context.log("artistProfile setUiState after error", err);
                        }
                    }
                })) {
                    artistProfileHookCount++;
                }
            }
            List<Method> onClearedMethods = AmppReflect.findMethods(profileVmCls, "onCleared", 0);
            for (Method m : onClearedMethods) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void after(PluginObservation call) {
                        try {
                            removeArtistProfileSessionForOwner(call.getReceiver());
                        } catch (Throwable err) {
                            context.log("artistProfile onCleared error", err);
                        }
                    }
                })) {
                    artistProfileHookCount++;
                }
            }
        } else {
            context.log("artistProfile: GenericProfileViewModel not found", null);
        }

        // 2. "See All" pages opened from Artist shelves (room2.PathRoomViewModel)
        Class<?> pathRoomVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_PATH_ROOM_VIEW_MODEL);
        if (pathRoomVmCls != null) {
            pathRoomGetUiStateFlowMethod = AmppReflect.findMethodInHierarchy(pathRoomVmCls, "getRoomUiStateFlow", 0);
            for (Constructor<?> ctor : pathRoomVmCls.getDeclaredConstructors()) {
                Class<?>[] params = ctor.getParameterTypes();
                if (params.length == 3 && params[0] == String.class && Map.class.isAssignableFrom(params[1])) {
                    if (registerObserveExecutable(ctor, new PluginObserver() {
                        @Override
                        public void after(PluginObservation call) {
                            try {
                                if (call.getThrowable() != null) {
                                    return;
                                }
                                Object vm = call.getReceiver();
                                Object[] args = call.getArguments();
                                if (vm == null || args == null || args.length < 1 || !(args[0] instanceof String)) {
                                    return;
                                }
                                String path = ((String) args[0]).trim();
                                if (isBlank(path)) {
                                    return;
                                }
                                ArtistProfileSession session = getOrCreateArtistProfileSession(vm, false, true);
                                session.roomPath = path;
                                session.isCrossArtistRoom = isArtistProfileCrossArtistShelf(path);
                                String roomArtistId = extractArtistIdFromPath(path);
                                if (!isBlank(roomArtistId) && !session.isCrossArtistRoom) {
                                    session.roomArtistId = roomArtistId;
                                    session.artistMediaId = roomArtistId;
                                    WeakReference<ArtistProfileSession> artistRef =
                                            artistProfileSessionByMediaId.get(roomArtistId);
                                    ArtistProfileSession artistSession = artistRef != null ? artistRef.get() : null;
                                    if (artistSession != null) {
                                        ScopeConfig cfg = configRef.get();
                                        if (isBlank(session.rawArtistName) && !isBlank(artistSession.rawArtistName)) {
                                            session.rawArtistName = artistSession.rawArtistName;
                                        }
                                        if (isBlank(session.resolvedArtistLang)
                                                && !isBlank(artistSession.resolvedArtistLang)
                                                && cfg.isLanguageAllowed(artistSession.resolvedArtistLang)) {
                                            session.resolvedArtistLang = artistSession.resolvedArtistLang;
                                        }
                                    }
                                }
                                latestArtistProfileSessionRef = new WeakReference<>(session);
                                context.log(
                                        "pathRoom ctor: artist=" + session.roomArtistId
                                                + ", lang=" + session.resolvedArtistLang
                                                + ", cross=" + session.isCrossArtistRoom
                                                + ", path=" + path,
                                        null
                                );
                            } catch (Throwable err) {
                                context.log("pathRoom ctor after error", err);
                            }
                        }
                    })) {
                        artistProfileHookCount++;
                    }
                    break;
                }
            }
            List<Method> prepareMethods = AmppReflect.findMethods(pathRoomVmCls, "prepareEntities", 1);
            for (Method m : prepareMethods) {
                if (registerIntercept(m, PluginHooks.PRIORITY_DEFAULT, chain -> {
                    Object result = chain.proceed();
                    try {
                        ScopeConfig cfg = configRef.get();
                        if (!cfg.optimizeAlbumPage || !(result instanceof List<?>)) {
                            return result;
                        }
                        Object vm = chain.getThisObject();
                        List<?> listResult = (List<?>) result;
                        if (vm == null || listResult.isEmpty()) {
                            return result;
                        }
                        List<Object> snapshot = new ArrayList<>();
                        for (Object entity : listResult) {
                            if (entity != null) {
                                snapshot.add(entity);
                                if (snapshot.size() >= MAX_ARTIST_PROFILE_ITEMS) {
                                    break;
                                }
                            }
                        }
                        if (snapshot.isEmpty()) {
                            return result;
                        }
                        ArtistProfileSession session = getOrCreateArtistProfileSession(vm, false, true);
                        latestArtistProfileSessionRef = new WeakReference<>(session);
                        BridgeHandles handles = bridgeHandles;
                        if (handles != null) {
                            preApplyRoomEntitiesSync(handles, cfg, session, snapshot);
                        }
                        VersionedSectionList<Object> wrapped = new VersionedSectionList<>(
                                session.roomStateVersion.incrementAndGet(), listResult);
                        pathRoomSessionByEntitiesList.put(wrapped, session);
                        seenLockupLists.put(wrapped, Boolean.TRUE);
                        for (Object entity : snapshot) {
                            seenLockupEntities.put(entity, Boolean.TRUE);
                        }
                        context.log(
                                "pathRoom prepareEntities: size=" + listResult.size()
                                        + ", artist=" + session.roomArtistId
                                        + ", lang=" + session.resolvedArtistLang
                                        + ", cross=" + session.isCrossArtistRoom,
                                null
                        );
                        getMainHandler().post(() -> {
                            try {
                                processPathRoomEntitiesAsync(session, snapshot);
                            } catch (Throwable err) {
                                context.log("pathRoom process error", err);
                            }
                        });
                        return wrapped;
                    } catch (Throwable err) {
                        context.log("pathRoom prepareEntities intercept error", err);
                        return result;
                    }
                })) {
                    artistProfileHookCount++;
                }
            }
        }

        // 2b. Room2 / Artist Compose lockup factory fallback (registers ALBUM/ARTIST/SONG with true entity kind)
        installRoom2LockupHook(hostLoader);

        // 2c. PaginatedPathRoomEpoxyController & PathRoomEpoxyController (artist shelf "See All" pages)
        installEpoxyRoomHooks(hostLoader);

        // 3. Legacy Epoxy Artist page fallback (BaseProfileEpoxyController.buildModels)
        Class<?> epoxyCtrlCls = AmppReflect.loadClassOrNull(hostLoader, CLS_BASE_PROFILE_EPOXY_CONTROLLER);
        if (epoxyCtrlCls != null) {
            List<Method> buildMethods = AmppReflect.findMethods(epoxyCtrlCls, "buildModels", 3);
            for (Method m : buildMethods) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        try {
                            if (!configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            Object controller = call.getReceiver();
                            Object[] args = call.getArguments();
                            if (controller == null || args == null || args.length < 1 || !isArtistProfileEntity(args[0])) {
                                return;
                            }
                            BridgeHandles handles = bridgeHandles;
                            if (handles == null) {
                                return;
                            }
                            ArtistProfileSession session = getOrCreateArtistProfileSession(controller, false);
                            preApplyArtistProfileSync(handles, configRef.get(), session, args[0]);
                        } catch (Throwable err) {
                            context.log("artistProfile epoxy buildModels before error", err);
                        }
                    }

                    @Override
                    public void after(PluginObservation call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            Object controller = call.getReceiver();
                            Object[] args = call.getArguments();
                            if (controller == null || args == null || args.length < 1 || !isArtistProfileEntity(args[0])) {
                                return;
                            }
                            Object profileEntity = args[0];
                            ArtistProfileSession session = getOrCreateArtistProfileSession(controller, false);
                            getMainHandler().post(() -> {
                                try {
                                    processArtistProfileAsync(session, profileEntity);
                                } catch (Throwable err) {
                                    context.log("artistProfile epoxy process error", err);
                                }
                            });
                        } catch (Throwable err) {
                            context.log("artistProfile epoxy buildModels after error", err);
                        }
                    }
                })) {
                    artistProfileHookCount++;
                }
            }
        }
    }

    private void installRoom2LockupHook(ClassLoader hostLoader) {
        Class<?> fragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_PATH_ROOM_FRAGMENT);
        if (fragCls == null) {
            context.log("room2 lockup: PathRoomFragment not found", null);
            return;
        }
        Method getFactoryMethod = AmppReflect.findMethodInHierarchy(fragCls, "getLockupFactory", 0);
        if (getFactoryMethod == null) {
            context.log("room2 lockup: getLockupFactory() not found", null);
            return;
        }
        Class<?> factoryInterface = getFactoryMethod.getReturnType();
        Class<?> concreteFactoryCls = null;
        for (Method m : fragCls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 1 && params[0] == fragCls) {
                Class<?> ret = m.getReturnType();
                if (!ret.isInterface()
                        && !Modifier.isAbstract(ret.getModifiers())
                        && factoryInterface.isAssignableFrom(ret)) {
                    concreteFactoryCls = ret;
                    break;
                }
            }
        }
        if (concreteFactoryCls == null) {
            context.log("room2 lockup: concrete factory class not found for " + factoryInterface.getName(), null);
            return;
        }
        Method lockupMethod = null;
        for (Method m : concreteFactoryCls.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 11
                    && p[1] == int.class
                    && List.class.isAssignableFrom(p[2])
                    && p[4] == boolean.class
                    && p[5] == String.class
                    && p[8] == boolean.class
                    && p[10] == int.class) {
                lockupMethod = m;
                break;
            }
        }
        if (lockupMethod == null) {
            context.log("room2 lockup: 11-arg lockup method not found on " + concreteFactoryCls.getName(), null);
            return;
        }
        final String targetDesc = concreteFactoryCls.getName() + "#" + lockupMethod.getName();
        if (registerObserve(lockupMethod, new PluginObserver() {
            @Override
            public void before(PluginObservation call) {
                try {
                    ScopeConfig cfg = configRef.get();
                    if (!cfg.optimizeAlbumPage) {
                        return;
                    }
                    Object[] args = call.getArguments();
                    if (args == null || args.length < 3 || !(args[2] instanceof List<?>)) {
                        return;
                    }
                    List<?> entities = (List<?>) args[2];
                    if (entities.isEmpty()) {
                        return;
                    }
                    int index = args[1] instanceof Integer ? ((Integer) args[1]).intValue() : -1;
                    boolean listSeen = Boolean.TRUE.equals(seenLockupLists.get(entities));
                    if (listSeen) {
                        if (index < 0 || index >= entities.size()) {
                            return;
                        }
                        Object currentEntity = entities.get(index);
                        if (currentEntity == null || Boolean.TRUE.equals(seenLockupEntities.get(currentEntity))) {
                            return;
                        }
                        // Handle overflow items beyond MAX_ARTIST_PROFILE_ITEMS as the user scrolls to them.
                        seenLockupEntities.put(currentEntity, Boolean.TRUE);
                        BridgeHandles handles = bridgeHandles;
                        if (handles == null) {
                            return;
                        }
                        ArtistProfileSession session = pathRoomSessionByEntitiesList.get(entities);
                        if (session == null) {
                            session = getOrCreateArtistProfileSession(entities, false, true);
                            pathRoomSessionByEntitiesList.put(entities, session);
                        }
                        List<Object> single = Collections.singletonList(currentEntity);
                        registerLockupEntitiesSync(handles, single);
                        preApplyRoomEntitiesSync(handles, cfg, session, single);
                        final ArtistProfileSession finalSession = session;
                        getMainHandler().post(() -> {
                            try {
                                processPathRoomEntitiesAsync(finalSession, single);
                            } catch (Throwable err) {
                                context.log("room2 lockup single process error", err);
                            }
                        });
                        return;
                    }

                    seenLockupLists.put(entities, Boolean.TRUE);
                    BridgeHandles handles = bridgeHandles;
                    if (handles == null) {
                        return;
                    }
                    List<Object> snapshot = new ArrayList<>();
                    for (Object entity : entities) {
                        if (entity != null) {
                            snapshot.add(entity);
                            seenLockupEntities.put(entity, Boolean.TRUE);
                            if (snapshot.size() >= MAX_ARTIST_PROFILE_ITEMS) {
                                break;
                            }
                        }
                    }
                    if (snapshot.isEmpty()) {
                        return;
                    }
                    // Synchronously register true entity kind (ALBUM/SONG/ARTIST) before AM++ getters run.
                    registerLockupEntitiesSync(handles, snapshot);
                    ArtistProfileSession session = pathRoomSessionByEntitiesList.get(entities);
                    boolean matchedExisting = session != null;
                    if (session == null) {
                        session = getOrCreateArtistProfileSession(entities, false, true);
                        pathRoomSessionByEntitiesList.put(entities, session);
                        WeakReference<ArtistProfileSession> latestRef = latestArtistProfileSessionRef;
                        ArtistProfileSession latest = latestRef != null ? latestRef.get() : null;
                        if (latest != null && !latest.isCrossArtistRoom) {
                            if (isBlank(session.roomArtistId) && !isBlank(latest.roomArtistId)) {
                                session.roomArtistId = latest.roomArtistId;
                                session.artistMediaId = latest.roomArtistId;
                            } else if (isBlank(session.roomArtistId) && !isBlank(latest.artistMediaId)) {
                                session.roomArtistId = latest.artistMediaId;
                                session.artistMediaId = latest.artistMediaId;
                            }
                            if (isBlank(session.rawArtistName) && !isBlank(latest.rawArtistName)) {
                                session.rawArtistName = latest.rawArtistName;
                            }
                            if (isBlank(session.resolvedArtistLang)
                                    && !isBlank(latest.resolvedArtistLang)
                                    && cfg.isLanguageAllowed(latest.resolvedArtistLang)) {
                                session.resolvedArtistLang = latest.resolvedArtistLang;
                            }
                        }
                    }
                    preApplyRoomEntitiesSync(handles, cfg, session, snapshot);
                    context.log(
                            "pathRoom lockup: size=" + entities.size()
                                    + ", matched=" + matchedExisting
                                    + ", artist=" + session.roomArtistId
                                    + ", lang=" + session.resolvedArtistLang,
                            null
                    );
                    final ArtistProfileSession finalSession = session;
                    getMainHandler().post(() -> {
                        try {
                            processPathRoomEntitiesAsync(finalSession, snapshot);
                        } catch (Throwable err) {
                            context.log("room2 lockup process error", err);
                        }
                    });
                } catch (Throwable err) {
                    context.log("room2 lockup before error", err);
                }
            }
        })) {
            artistProfileHookCount++;
            context.log("room2 lockup hook installed: " + targetDesc, null);
        }
    }

    private void registerLockupEntitiesSync(BridgeHandles handles, List<Object> entities) {
        for (Object entity : entities) {
            if (entity == null) {
                continue;
            }
            String kind = classifyLibraryRecentEntityKind(invokeString(mediaEntityGetTypeMethod, entity));
            if (kind == null) {
                continue;
            }
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            if (attrs == null) {
                continue;
            }
            String mediaId = resolveEntityMediaId(handles, entity);
            if (mediaId == null) {
                continue;
            }
            registerArtistEntityWithAmpp(handles, mediaId, entity, attrs, kind);
        }
    }

    private void installEpoxyRoomHooks(ClassLoader hostLoader) {
        // A. PaginatedPathRoomEpoxyController.buildItemModel(int, MediaEntity)
        Class<?> pagedCtrlCls = AmppReflect.loadClassOrNull(hostLoader, CLS_PAGINATED_PATH_ROOM_EPOXY_CONTROLLER);
        if (pagedCtrlCls != null) {
            paginatedRoomViewModelField = AmppReflect.findFieldInHierarchy(pagedCtrlCls, "viewModel");
            if (paginatedRoomViewModelField != null) {
                paginatedRoomVmGetPathMethod =
                        AmppReflect.findMethodInHierarchy(paginatedRoomViewModelField.getType(), "getPath", 0);
            }
            paginatedRoomRequestForcedBuildMethod =
                    AmppReflect.findMethodInHierarchy(pagedCtrlCls, "requestForcedModelBuild", 0);

            Method buildItemMethod = null;
            for (Method m : pagedCtrlCls.getDeclaredMethods()) {
                if (!"buildItemModel".equals(m.getName()) || m.isBridge() || m.isSynthetic()) {
                    continue;
                }
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2
                        && p[0] == int.class
                        && (mediaEntityCls == null || mediaEntityCls.isAssignableFrom(p[1]))) {
                    buildItemMethod = m;
                    break;
                }
            }
            if (buildItemMethod != null && registerObserve(buildItemMethod, PluginHooks.PRIORITY_HIGH, new PluginObserver() {
                @Override
                public void before(PluginObservation call) {
                    try {
                        ScopeConfig cfg = configRef.get();
                        if (!cfg.optimizeAlbumPage) {
                            return;
                        }
                        Object controller = call.getReceiver();
                        Object[] args = call.getArguments();
                        if (controller == null || args == null || args.length < 2 || args[1] == null) {
                            return;
                        }
                        ArtistProfileSession session =
                                getOrCreateArtistProfileSession(controller, false, false, true, true);
                        initEpoxyRoomSessionPathIfNeeded(session, controller, true);
                        BridgeHandles handles = bridgeHandles;
                        if (handles == null) {
                            return;
                        }
                        handleEpoxyRoomEntityBefore(handles, cfg, session, args[1]);
                    } catch (Throwable err) {
                        context.log("paginatedRoom buildItemModel before error", err);
                    }
                }
            })) {
                artistProfileHookCount++;
                context.log(
                        "epoxyRoom(paged) hook installed: vmField=" + (paginatedRoomViewModelField != null)
                                + ", getPath=" + (paginatedRoomVmGetPathMethod != null)
                                + ", forcedBuild=" + (paginatedRoomRequestForcedBuildMethod != null),
                        null
                );
            }
        }

        // B. PathRoomEpoxyController.buildModels(MediaEntity[], Map)
        Class<?> pathCtrlCls = AmppReflect.loadClassOrNull(hostLoader, CLS_PATH_ROOM_EPOXY_CONTROLLER);
        if (pathCtrlCls != null) {
            legacyRoomGetViewModelMethod = AmppReflect.findMethodInHierarchy(pathCtrlCls, "getMViewModel", 0);
            legacyRoomRebuildModelsMethod = AmppReflect.findMethodInHierarchy(pathCtrlCls, "rebuildModels", 0);
            Method buildModelsMethod = null;
            for (Method m : pathCtrlCls.getDeclaredMethods()) {
                if (!"buildModels".equals(m.getName()) || m.isBridge() || m.isSynthetic()) {
                    continue;
                }
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2 && p[0].isArray()) {
                    buildModelsMethod = m;
                    break;
                }
            }
            if (buildModelsMethod != null && registerObserve(buildModelsMethod, PluginHooks.PRIORITY_HIGH, new PluginObserver() {
                @Override
                public void before(PluginObservation call) {
                    try {
                        ScopeConfig cfg = configRef.get();
                        if (!cfg.optimizeAlbumPage) {
                            return;
                        }
                        Object controller = call.getReceiver();
                        Object[] args = call.getArguments();
                        if (controller == null || args == null || args.length < 1 || !(args[0] instanceof Object[])) {
                            return;
                        }
                        Object[] entities = (Object[]) args[0];
                        if (entities.length == 0) {
                            return;
                        }
                        ArtistProfileSession session =
                                getOrCreateArtistProfileSession(controller, false, false, true, false);
                        initEpoxyRoomSessionPathIfNeeded(session, controller, false);
                        BridgeHandles handles = bridgeHandles;
                        if (handles == null) {
                            return;
                        }
                        int count = 0;
                        for (Object entity : entities) {
                            if (entity != null) {
                                handleEpoxyRoomEntityBefore(handles, cfg, session, entity);
                                count++;
                                if (count >= MAX_ARTIST_PROFILE_ITEMS) {
                                    break;
                                }
                            }
                        }
                    } catch (Throwable err) {
                        context.log("pathRoomEpoxy buildModels before error", err);
                    }
                }
            })) {
                artistProfileHookCount++;
                context.log(
                        "epoxyRoom(legacy) hook installed: getVm=" + (legacyRoomGetViewModelMethod != null)
                                + ", rebuild=" + (legacyRoomRebuildModelsMethod != null),
                        null
                );
            }
        }
    }

    private void initEpoxyRoomSessionPathIfNeeded(
            ArtistProfileSession session,
            Object controller,
            boolean isPaged
    ) {
        if (session == null || controller == null || !session.roomPathInitialized.compareAndSet(false, true)) {
            return;
        }
        String path = null;
        if (isPaged) {
            Object vm = paginatedRoomViewModelField != null
                    ? AmppReflect.getFieldFast(paginatedRoomViewModelField, controller)
                    : null;
            if (vm != null && paginatedRoomVmGetPathMethod != null) {
                path = invokeString(paginatedRoomVmGetPathMethod, vm);
            }
        } else if (legacyRoomGetViewModelMethod != null) {
            Object vm = invokeSafe(legacyRoomGetViewModelMethod, controller);
            if (vm != null) {
                Method getPath = legacyRoomVmGetPathMethod;
                if (getPath == null || !getPath.getDeclaringClass().isInstance(vm)) {
                    getPath = AmppReflect.findMethodInHierarchy(vm.getClass(), "getPath", 0);
                    if (getPath != null) {
                        legacyRoomVmGetPathMethod = getPath;
                    }
                }
                if (getPath != null) {
                    path = invokeString(getPath, vm);
                }
            }
        }
        if (!isBlank(path)) {
            String trimmed = path.trim();
            session.roomPath = trimmed;
            session.isCrossArtistRoom = isArtistProfileCrossArtistShelf(trimmed);
            String roomArtistId = extractArtistIdFromPath(trimmed);
            if (!isBlank(roomArtistId) && !session.isCrossArtistRoom) {
                session.roomArtistId = roomArtistId;
                session.artistMediaId = roomArtistId;
                WeakReference<ArtistProfileSession> artistRef =
                        artistProfileSessionByMediaId.get(roomArtistId);
                ArtistProfileSession artistSession = artistRef != null ? artistRef.get() : null;
                if (artistSession != null) {
                    ScopeConfig cfg = configRef.get();
                    if (isBlank(session.rawArtistName) && !isBlank(artistSession.rawArtistName)) {
                        session.rawArtistName = artistSession.rawArtistName;
                    }
                    if (isBlank(session.resolvedArtistLang)
                            && !isBlank(artistSession.resolvedArtistLang)
                            && cfg.isLanguageAllowed(artistSession.resolvedArtistLang)) {
                        session.resolvedArtistLang = artistSession.resolvedArtistLang;
                    }
                }
            }
        }
        context.log(
                "epoxyRoom(" + (isPaged ? "paged" : "legacy") + ") init: artist=" + session.roomArtistId
                        + ", lang=" + session.resolvedArtistLang
                        + ", cross=" + session.isCrossArtistRoom
                        + ", path=" + session.roomPath,
                null
        );
    }

    private void handleEpoxyRoomEntityBefore(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            Object entity
    ) {
        if (entity == null) {
            return;
        }
        String kind = classifyLibraryRecentEntityKind(invokeString(mediaEntityGetTypeMethod, entity));
        if (kind == null) {
            return;
        }
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        if (attrs == null) {
            return;
        }
        String mediaId = resolveEntityMediaId(handles, entity);
        if (mediaId == null) {
            return;
        }
        // Register true kind (ALBUM/SONG/ARTIST) BEFORE mutating attributes so AM++ records the raw snapshot
        // and never falls back to treating ALBUM entities as SONG.
        registerArtistEntityWithAmpp(handles, mediaId, entity, attrs, kind);
        handles.markCatalogContent(mediaId);
        preApplyRoomEntitiesSync(handles, cfg, session, Collections.singletonList(entity));
        String builtSig = readEntityDisplaySignature(attrs);
        if (builtSig != null) {
            session.builtDisplaySigById.put(mediaId, builtSig);
        }
        if (session.queuedEpoxyEntityIds.add(mediaId)) {
            synchronized (session.pendingEpoxyEntities) {
                session.pendingEpoxyEntities.add(entity);
            }
            scheduleEpoxyRoomBatchDrain(session);
        }
    }

    private void scheduleEpoxyRoomBatchDrain(ArtistProfileSession session) {
        if (session == null || !session.isEpoxyRoom || session.ownerRef.get() == null) {
            return;
        }
        if (!session.epoxyBatchPending.compareAndSet(false, true)) {
            return;
        }
        getMainHandler().postDelayed(() -> {
            session.epoxyBatchPending.set(false);
            try {
                List<Object> batch;
                synchronized (session.pendingEpoxyEntities) {
                    if (session.pendingEpoxyEntities.isEmpty()) {
                        return;
                    }
                    batch = new ArrayList<>(session.pendingEpoxyEntities);
                    session.pendingEpoxyEntities.clear();
                }
                processPathRoomEntitiesAsync(session, batch);
            } catch (Throwable err) {
                context.log("epoxyRoom batch process error", err);
            }
        }, EPOXY_ROOM_BATCH_DELAY_MS);
    }

    private String readEntityDisplaySignature(Object attrs) {
        if (attrs == null) {
            return null;
        }
        String name = attributesGetNameMethod != null ? invokeString(attributesGetNameMethod, attrs) : null;
        String artist = attributesGetArtistNameMethod != null ? invokeString(attributesGetArtistNameMethod, attrs) : null;
        String album = attributesGetAlbumNameMethod != null ? invokeString(attributesGetAlbumNameMethod, attrs) : null;
        return (name != null ? name : "") + "\u0000" + (artist != null ? artist : "") + "\u0000" + (album != null ? album : "");
    }

    private String readFirstWeakEntityDisplaySignature(List<WeakReference<Object>> refs) {
        if (refs == null) {
            return null;
        }
        synchronized (refs) {
            for (WeakReference<Object> ref : refs) {
                Object entity = ref != null ? ref.get() : null;
                if (entity == null) {
                    continue;
                }
                Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
                if (attrs != null) {
                    return readEntityDisplaySignature(attrs);
                }
            }
        }
        return null;
    }

    private void scheduleEpoxyRoomRefresh(ArtistProfileSession session) {
        if (session == null || !session.isEpoxyRoom || session.ownerRef.get() == null) {
            return;
        }
        if (!session.epoxyRefreshPending.compareAndSet(false, true)) {
            return;
        }
        getMainHandler().postDelayed(() -> {
            session.epoxyRefreshPending.set(false);
            try {
                refreshEpoxyRoomController(session);
            } catch (Throwable err) {
                context.log("epoxyRoom refresh error", err);
            }
        }, EPOXY_ROOM_REFRESH_DEBOUNCE_MS);
    }

    private void refreshEpoxyRoomController(ArtistProfileSession session) {
        Object controller = session.ownerRef.get();
        if (controller == null) {
            return;
        }
        if (session.isPagedEpoxyRoom) {
            if (paginatedRoomRequestForcedBuildMethod != null) {
                invokeSafe(paginatedRoomRequestForcedBuildMethod, controller);
            }
        } else if (legacyRoomRebuildModelsMethod != null) {
            invokeSafe(legacyRoomRebuildModelsMethod, controller);
        }
    }

    private ArtistProfileSession getOrCreateArtistProfileSession(Object owner, boolean isComposeProfile) {
        return getOrCreateArtistProfileSession(owner, isComposeProfile, false, false, false);
    }

    private ArtistProfileSession getOrCreateArtistProfileSession(
            Object owner,
            boolean isComposeProfile,
            boolean isPathRoom
    ) {
        return getOrCreateArtistProfileSession(owner, isComposeProfile, isPathRoom, false, false);
    }

    private ArtistProfileSession getOrCreateArtistProfileSession(
            Object owner,
            boolean isComposeProfile,
            boolean isPathRoom,
            boolean isEpoxyRoom,
            boolean isPagedEpoxyRoom
    ) {
        synchronized (artistProfileSessionsByOwner) {
            ArtistProfileSession existing = artistProfileSessionsByOwner.get(owner);
            if (existing != null) {
                return existing;
            }
            ArtistProfileSession created = new ArtistProfileSession(
                    owner, isComposeProfile, isPathRoom, isEpoxyRoom, isPagedEpoxyRoom);
            artistProfileSessionsByOwner.put(owner, created);
            return created;
        }
    }

    private void removeArtistProfileSessionForOwner(Object owner) {
        if (owner == null) {
            return;
        }
        ArtistProfileSession removed;
        synchronized (artistProfileSessionsByOwner) {
            removed = artistProfileSessionsByOwner.remove(owner);
        }
        if (removed == null) {
            return;
        }
        for (Map.Entry<String, WeakReference<ArtistProfileSession>> entry : artistProfileSessionByMediaId.entrySet()) {
            ArtistProfileSession s = entry.getValue().get();
            if (s == null || s == removed) {
                artistProfileSessionByMediaId.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private boolean isArtistProfileEntity(Object entity) {
        if (entity == null || mediaEntityGetTypeMethod == null) {
            return false;
        }
        String type = invokeString(mediaEntityGetTypeMethod, entity);
        return type != null && "artists".equalsIgnoreCase(type.trim());
    }

    private Object extractProfileEntityFromState(Object state) {
        if (state == null || mediaEntityCls == null) {
            return null;
        }
        Class<?> cls = state.getClass();
        Field field = profileStateEntityFieldByClass.get(cls);
        if (field == null) {
            if (checkedProfileStateClasses.contains(cls)) {
                return null;
            }
            for (Field f : cls.getDeclaredFields()) {
                if (mediaEntityCls.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        field = f;
                        break;
                    } catch (Throwable ignored) {
                    }
                }
            }
            checkedProfileStateClasses.add(cls);
            if (field != null) {
                profileStateEntityFieldByClass.putIfAbsent(cls, field);
            } else {
                return null;
            }
        }
        return AmppReflect.getFieldFast(field, state);
    }

    private List<ArtistShelfItem> collectArtistProfileShelfItems(Object profileEntity, String profileRawArtist) {
        List<ArtistShelfItem> result = new ArrayList<>();
        if (profileEntity == null || relationshipGetEntitiesMethod == null) {
            return result;
        }
        IdentityHashMap<Object, Boolean> visited = new IdentityHashMap<>();
        visited.put(profileEntity, Boolean.TRUE);
        if (mediaEntityGetViewsMethod != null) {
            Object viewsObj = invokeSafe(mediaEntityGetViewsMethod, profileEntity);
            if (viewsObj instanceof Map<?, ?>) {
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) viewsObj).entrySet()) {
                    if (result.size() >= MAX_ARTIST_PROFILE_ITEMS) {
                        break;
                    }
                    String key = entry.getKey() != null ? entry.getKey().toString() : "";
                    String lowerKey = key.toLowerCase(Locale.ROOT);
                    if (lowerKey.contains("biography") || lowerKey.contains("concert")) {
                        continue;
                    }
                    walkArtistRelationship(entry.getValue(), key, 0, visited, result);
                }
            }
        }
        if (mediaEntityGetRelationshipsMethod != null && result.size() < MAX_ARTIST_PROFILE_ITEMS) {
            Object relsObj = invokeSafe(mediaEntityGetRelationshipsMethod, profileEntity);
            if (relsObj instanceof Map<?, ?>) {
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) relsObj).entrySet()) {
                    if (result.size() >= MAX_ARTIST_PROFILE_ITEMS) {
                        break;
                    }
                    String key = entry.getKey() != null ? entry.getKey().toString() : "";
                    String lowerKey = key.toLowerCase(Locale.ROOT);
                    if (lowerKey.contains("see-all") || lowerKey.contains("curator") || lowerKey.contains("biography")) {
                        continue;
                    }
                    walkArtistRelationship(entry.getValue(), key, 0, visited, result);
                }
            }
        }
        return result;
    }

    private void walkArtistRelationship(
            Object relationship,
            String shelfKey,
            int depth,
            IdentityHashMap<Object, Boolean> visited,
            List<ArtistShelfItem> out
    ) {
        if (relationship == null || depth > MAX_ARTIST_PROFILE_WALK_DEPTH || out.size() >= MAX_ARTIST_PROFILE_ITEMS) {
            return;
        }
        Object entitiesObj = invokeSafe(relationshipGetEntitiesMethod, relationship);
        if (entitiesObj instanceof Object[]) {
            for (Object entity : (Object[]) entitiesObj) {
                if (out.size() >= MAX_ARTIST_PROFILE_ITEMS) {
                    return;
                }
                visitArtistShelfEntity(entity, shelfKey, depth, visited, out);
            }
        } else if (entitiesObj instanceof Iterable<?>) {
            for (Object entity : (Iterable<?>) entitiesObj) {
                if (out.size() >= MAX_ARTIST_PROFILE_ITEMS) {
                    return;
                }
                visitArtistShelfEntity(entity, shelfKey, depth, visited, out);
            }
        }
    }

    private void visitArtistShelfEntity(
            Object entity,
            String shelfKey,
            int depth,
            IdentityHashMap<Object, Boolean> visited,
            List<ArtistShelfItem> out
    ) {
        if (entity == null || visited.put(entity, Boolean.TRUE) != null || out.size() >= MAX_ARTIST_PROFILE_ITEMS) {
            return;
        }
        String type = invokeString(mediaEntityGetTypeMethod, entity);
        if (isArtistProfileContainerType(type)) {
            if (depth >= MAX_ARTIST_PROFILE_WALK_DEPTH || mediaEntityGetRelationshipsMethod == null) {
                return;
            }
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            String nodeKind = attrs != null ? invokeString(attributesGetKindMethod, attrs) : null;
            String childShelfKey = !isBlank(nodeKind) ? nodeKind : shelfKey;
            Object relsObj = invokeSafe(mediaEntityGetRelationshipsMethod, entity);
            if (relsObj instanceof Map<?, ?>) {
                Map<?, ?> rels = (Map<?, ?>) relsObj;
                walkArtistRelationship(rels.get("children"), childShelfKey, depth + 1, visited, out);
                walkArtistRelationship(rels.get("contents"), childShelfKey, depth + 1, visited, out);
            }
            return;
        }
        String kind = classifyLibraryRecentEntityKind(type);
        if (kind == null) {
            return;
        }
        boolean sameArtist = !"ARTIST".equals(kind) && !isArtistProfileCrossArtistShelf(shelfKey);
        out.add(new ArtistShelfItem(entity, kind, sameArtist, shelfKey));
    }

    private String[] captureArtistEntityRawMeta(
            BridgeHandles handles,
            ArtistProfileSession session,
            String mediaId,
            Object attrs
    ) {
        String[] existing = session.rawMetaById.get(mediaId);
        if (existing != null) {
            return existing;
        }
        String[] snap = handles.attributeSnapshot(attrs);
        String[] acc = handles.accountMetadata(mediaId);
        String rawTitle = firstNonBlank(
                snap != null ? snap[0] : null,
                acc != null ? acc[0] : null,
                invokeString(attributesGetNameMethod, attrs)
        );
        String rawArtist = firstNonBlank(
                snap != null ? snap[1] : null,
                acc != null ? acc[1] : null,
                invokeString(attributesGetArtistNameMethod, attrs)
        );
        String rawAlbum = firstNonBlank(
                snap != null ? snap[2] : null,
                invokeString(attributesGetAlbumNameMethod, attrs),
                null
        );
        if (isBlank(rawTitle) && isBlank(rawArtist) && isBlank(rawAlbum)) {
            return null;
        }
        String[] created = new String[]{rawTitle, rawArtist, rawAlbum};
        String[] prev = session.rawMetaById.putIfAbsent(mediaId, created);
        return prev != null ? prev : created;
    }

    private void registerArtistEntityWithAmpp(
            BridgeHandles handles,
            String mediaId,
            Object entity,
            Object attrs,
            String kind
    ) {
        if ("ALBUM".equals(kind)) {
            handles.registerLibraryEntity(mediaId, entity, handles.kindAlbum, attrs, false, true);
        } else if ("SONG".equals(kind)) {
            handles.registerLibraryEntity(mediaId, entity, handles.kindSong, attrs, false, true);
        } else if ("ARTIST".equals(kind) && handles.kindArtist != null) {
            handles.registerLibraryEntity(mediaId, entity, handles.kindArtist, attrs, false, true);
        }
    }

    private void preApplyArtistProfileSync(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            Object profileEntity
    ) {
        if (profileEntity == null) {
            return;
        }
        Object artistAttrs = invokeSafe(mediaEntityGetAttributesMethod, profileEntity);
        String artistId = resolveEntityMediaId(handles, profileEntity);
        if (artistId != null && artistAttrs != null) {
            session.artistMediaId = artistId;
            String[] raw = captureArtistEntityRawMeta(handles, session, artistId, artistAttrs);
            String rawName = raw != null ? firstNonBlank(raw[0], raw[1], null) : null;
            if (!isBlank(rawName)) {
                session.rawArtistName = rawName;
            }
            Set<String> altIds = collectAlternateEntityMediaIds(handles, profileEntity, artistId);
            Object alias = lookupInMemoryRecentAlias(handles, cfg, artistId, altIds, "ARTIST", rawName, rawName);
            if (alias != null) {
                registerArtistEntityWithAmpp(handles, artistId, profileEntity, artistAttrs, "ARTIST");
                applyAliasToRecentEntity(profileEntity, alias, "ARTIST");
            }
        }
        List<ArtistShelfItem> items = collectArtistProfileShelfItems(profileEntity, session.rawArtistName);
        for (ArtistShelfItem item : items) {
            preApplySingleArtistShelfItem(handles, cfg, session, item);
        }
    }

    private void preApplyRoomEntitiesSync(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            List<Object> entities
    ) {
        String expectedRoomLang = null;
        if (session != null && !session.isCrossArtistRoom) {
            expectedRoomLang = !isBlank(session.resolvedArtistLang) ? session.resolvedArtistLang : null;
            if (isBlank(expectedRoomLang) && !isBlank(session.roomArtistId)) {
                expectedRoomLang = handles.lookupKnownOriginalLanguage(session.roomArtistId, session.rawArtistName);
            }
            if (!isBlank(expectedRoomLang) && !cfg.isLanguageAllowed(expectedRoomLang)) {
                expectedRoomLang = null;
            }
        }
        for (Object entity : entities) {
            if (entity == null) {
                continue;
            }
            String kind = classifyLibraryRecentEntityKind(invokeString(mediaEntityGetTypeMethod, entity));
            if (kind == null) {
                continue;
            }
            boolean sameArtist = session != null && !session.isCrossArtistRoom && !"ARTIST".equals(kind);
            preApplySingleArtistShelfItem(
                    handles, cfg, session, new ArtistShelfItem(entity, kind, sameArtist, "room"),
                    sameArtist ? expectedRoomLang : null);
        }
    }

    private void preApplySingleArtistShelfItem(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            ArtistShelfItem item
    ) {
        preApplySingleArtistShelfItem(handles, cfg, session, item, null);
    }

    private void preApplySingleArtistShelfItem(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            ArtistShelfItem item,
            String expectedLang
    ) {
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, item.entity);
        if (attrs == null) {
            return;
        }
        String mediaId = resolveEntityMediaId(handles, item.entity);
        if (mediaId == null) {
            return;
        }
        String[] raw = captureArtistEntityRawMeta(handles, session, mediaId, attrs);
        String rawTitle = raw != null ? raw[0] : null;
        String rawArtist = raw != null ? raw[1] : null;
        Set<String> altIds = collectAlternateEntityMediaIds(handles, item.entity, mediaId);
        Object alias = lookupInMemoryRecentAlias(handles, cfg, mediaId, altIds, item.kind, rawTitle, rawArtist);
        if (alias != null && isConflictingAliasForContext(
                handles, mediaId, alias, rawTitle, rawArtist, expectedLang)) {
            if ("ALBUM".equals(item.kind)) {
                evictPollutedAlbumForIds(handles, mediaId, altIds, alias, rawTitle);
            } else {
                evictPollutedAliasForId(handles, mediaId, alias, rawTitle, false);
            }
            alias = null;
        }
        if (alias != null) {
            registerArtistEntityWithAmpp(handles, mediaId, item.entity, attrs, item.kind);
            applyAliasToRecentEntity(item.entity, alias, item.kind);
        }
    }

    private void processArtistProfileAsync(ArtistProfileSession session, Object profileEntity) {
        ScopeConfig cfg = configRef.get();
        if (session == null || profileEntity == null || !cfg.optimizeAlbumPage) {
            return;
        }
        if (session.ownerRef.get() == null) {
            return;
        }
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            if (session.bridgeRetryCount < MAX_LIBRARY_EPOXY_BRIDGE_RETRIES) {
                session.bridgeRetryCount++;
                getMainHandler().postDelayed(() -> {
                    try {
                        processArtistProfileAsync(session, profileEntity);
                    } catch (Throwable ignored) {
                    }
                }, 400L);
            }
            return;
        }
        session.bridgeRetryCount = 0;

        WeakReference<ArtistProfileSession> sessionRef = new WeakReference<>(session);
        Object artistAttrs = invokeSafe(mediaEntityGetAttributesMethod, profileEntity);
        String artistMediaId = resolveEntityMediaId(handles, profileEntity);
        List<String> artistGenres = new ArrayList<>();
        if (artistAttrs != null) {
            collectAttributesGenres(artistAttrs, artistGenres);
        }
        if (artistMediaId != null) {
            session.artistMediaId = artistMediaId;
            latestArtistProfileSessionRef = new WeakReference<>(session);
            Set<String> artistAltIds = collectAlternateEntityMediaIds(handles, profileEntity, artistMediaId);
            Set<String> artistAllIds = new LinkedHashSet<>();
            artistAllIds.add(artistMediaId);
            artistAllIds.addAll(artistAltIds);
            registerEntityWeakRef(session.entitiesById, artistMediaId, profileEntity);
            session.entityKindById.put(artistMediaId, "ARTIST");
            artistProfileSessionByMediaId.put(artistMediaId, sessionRef);
            for (String altId : artistAltIds) {
                artistProfileSessionByMediaId.putIfAbsent(altId, sessionRef);
                session.primaryIdByAltId.putIfAbsent(altId, artistMediaId);
                registerEntityWeakRef(session.entitiesById, altId, profileEntity);
                session.entityKindById.putIfAbsent(altId, "ARTIST");
            }
            String[] artistRaw = captureArtistEntityRawMeta(handles, session, artistMediaId, artistAttrs);
            String rawArtistName = artistRaw != null ? firstNonBlank(artistRaw[0], artistRaw[1], null) : null;
            if (!isBlank(rawArtistName)) {
                session.rawArtistName = rawArtistName;
            }
            if (artistRaw != null) {
                for (String altId : artistAltIds) {
                    session.rawMetaById.putIfAbsent(altId, artistRaw);
                }
            }
            registerArtistEntityWithAmpp(handles, artistMediaId, profileEntity, artistAttrs, "ARTIST");
            handles.mergeLookupIds(artistMediaId, artistAllIds);
            handles.markCatalogContent(artistMediaId);
        }

        List<ArtistShelfItem> items = collectArtistProfileShelfItems(profileEntity, session.rawArtistName);
        String artistLang = inferInitialArtistLang(handles, cfg, session, artistMediaId, session.rawArtistName, artistGenres, items);
        if (!isBlank(artistLang) && isBlank(session.resolvedArtistLang)) {
            session.resolvedArtistLang = artistLang;
        }
        processArtistShelfItemsBatch(handles, cfg, session, sessionRef, items, artistLang);
    }

    private void processPathRoomEntitiesAsync(ArtistProfileSession session, List<Object> entities) {
        ScopeConfig cfg = configRef.get();
        if (session == null || entities == null || entities.isEmpty() || !cfg.optimizeAlbumPage) {
            return;
        }
        if (session.ownerRef.get() == null) {
            return;
        }
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            if (session.bridgeRetryCount < MAX_LIBRARY_EPOXY_BRIDGE_RETRIES) {
                session.bridgeRetryCount++;
                getMainHandler().postDelayed(() -> {
                    try {
                        processPathRoomEntitiesAsync(session, entities);
                    } catch (Throwable ignored) {
                    }
                }, 400L);
            }
            return;
        }
        session.bridgeRetryCount = 0;

        // Detect whether items in this "See All" room share one dominant artist (tolerating collabs)
        List<ArtistShelfItem> rawItems = new ArrayList<>();
        List<String> rawItemArtists = new ArrayList<>();
        for (Object entity : entities) {
            if (entity == null) {
                continue;
            }
            String kind = classifyLibraryRecentEntityKind(invokeString(mediaEntityGetTypeMethod, entity));
            if (kind == null) {
                continue;
            }
            String itemArtist = null;
            if (!"ARTIST".equals(kind)) {
                Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
                String[] snap = attrs != null ? handles.attributeSnapshot(attrs) : null;
                itemArtist = firstNonBlank(snap != null ? snap[1] : null,
                        attrs != null ? invokeString(attributesGetArtistNameMethod, attrs) : null,
                        null);
            }
            rawItems.add(new ArtistShelfItem(entity, kind, false, "room"));
            rawItemArtists.add(itemArtist);
        }
        String dominantArtist = !session.isCrossArtistRoom ? findDominantArtist(rawItemArtists) : null;
        boolean singleArtistRoom = !session.isCrossArtistRoom && dominantArtist != null;
        boolean singleArtistShelfPath = !session.isCrossArtistRoom && isArtistSingleShelfPath(session.roomPath);
        if (singleArtistRoom && isBlank(session.rawArtistName)) {
            session.rawArtistName = dominantArtist;
        }
        // If roomArtistId wasn't in the URL path, safely inherit from the latest visited ArtistProfileSession
        // when the room's dominant artist matches that profile's artist name.
        if (!session.isCrossArtistRoom && isBlank(session.roomArtistId) && singleArtistRoom) {
            WeakReference<ArtistProfileSession> latestRef = latestArtistProfileSessionRef;
            ArtistProfileSession latest = latestRef != null ? latestRef.get() : null;
            if (latest != null
                    && !latest.isCrossArtistRoom
                    && !isBlank(latest.artistMediaId)
                    && (isItemArtistMatchingRoomArtist(dominantArtist, latest.rawArtistName)
                        || isItemArtistMatchingRoomArtist(latest.rawArtistName, dominantArtist))) {
                session.roomArtistId = latest.artistMediaId;
                session.artistMediaId = latest.artistMediaId;
                if (isBlank(session.resolvedArtistLang)
                        && !isBlank(latest.resolvedArtistLang)
                        && cfg.isLanguageAllowed(latest.resolvedArtistLang)) {
                    session.resolvedArtistLang = latest.resolvedArtistLang;
                }
            }
        }
        String effectiveRoomArtist = !session.isCrossArtistRoom
                ? firstNonBlank(session.rawArtistName, singleArtistRoom ? dominantArtist : null, null)
                : null;

        List<ArtistShelfItem> preliminaryItems = new ArrayList<>(rawItems.size());
        for (int i = 0; i < rawItems.size(); i++) {
            ArtistShelfItem raw = rawItems.get(i);
            boolean sameArtist = false;
            if (!session.isCrossArtistRoom && !"ARTIST".equals(raw.kind)) {
                if (singleArtistRoom
                        && (isBlank(rawItemArtists.get(i))
                            || isItemArtistMatchingRoomArtist(rawItemArtists.get(i), effectiveRoomArtist))) {
                    sameArtist = true;
                } else if (singleArtistShelfPath
                        && (isBlank(rawItemArtists.get(i))
                            || isItemArtistMatchingRoomArtist(rawItemArtists.get(i), effectiveRoomArtist))) {
                    sameArtist = true;
                }
            }
            preliminaryItems.add(new ArtistShelfItem(raw.entity, raw.kind, sameArtist, raw.shelfKey));
        }

        String artistLang = null;
        if (!session.isCrossArtistRoom && (singleArtistRoom || singleArtistShelfPath || !isBlank(session.roomArtistId))) {
            artistLang = inferInitialArtistLang(
                    handles, cfg, session, session.roomArtistId, effectiveRoomArtist,
                    Collections.emptyList(), preliminaryItems);
        }
        if (!isBlank(artistLang) && isBlank(session.resolvedArtistLang)) {
            session.resolvedArtistLang = artistLang;
        }

        // If artistLang is known on a single-artist room/shelf, also match items whose artist resolves to the same language
        List<ArtistShelfItem> items = preliminaryItems;
        if ((singleArtistRoom || singleArtistShelfPath) && !isBlank(artistLang)) {
            items = new ArrayList<>(preliminaryItems.size());
            for (int i = 0; i < preliminaryItems.size(); i++) {
                ArtistShelfItem it = preliminaryItems.get(i);
                boolean sameArtist = it.sameArtist;
                if (!sameArtist && !"ARTIST".equals(it.kind)) {
                    String knownLang = handles.lookupKnownOriginalLanguage(null, rawItemArtists.get(i));
                    if (!isBlank(knownLang) && artistLang.equalsIgnoreCase(knownLang.trim())) {
                        sameArtist = true;
                    }
                }
                items.add(sameArtist == it.sameArtist
                        ? it
                        : new ArtistShelfItem(it.entity, it.kind, sameArtist, it.shelfKey));
            }
        }
        WeakReference<ArtistProfileSession> sessionRef = new WeakReference<>(session);
        processArtistShelfItemsBatch(handles, cfg, session, sessionRef, items, artistLang);
    }

    private String inferInitialArtistLang(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            String artistMediaId,
            String rawArtistName,
            List<String> artistGenres,
            List<ArtistShelfItem> items
    ) {
        String lang = !isBlank(session.resolvedArtistLang) ? session.resolvedArtistLang : null;
        if (isBlank(lang)) {
            lang = handles.lookupKnownOriginalLanguage(artistMediaId, rawArtistName);
        }
        if (!isBlank(lang) && !cfg.isLanguageAllowed(lang)) {
            lang = null;
        }
        if (isBlank(lang) && artistGenres != null && !artistGenres.isEmpty()) {
            lang = cfg.inferOriginalLanguage(artistGenres, null);
            if (isBlank(lang)) {
                lang = cfg.inferAlbumOriginalLanguage(artistGenres, rawArtistName, rawArtistName);
            }
        }
        if (isBlank(lang) && items != null) {
            for (ArtistShelfItem item : items) {
                if (!item.sameArtist || !"SONG".equals(item.kind)) {
                    continue;
                }
                String id = resolveEntityMediaId(handles, item.entity);
                if (id == null) {
                    continue;
                }
                Object attrs = invokeSafe(mediaEntityGetAttributesMethod, item.entity);
                String[] raw = captureArtistEntityRawMeta(handles, session, id, attrs);
                String rawTitle = raw != null ? raw[0] : null;
                String rawArtist = raw != null ? raw[1] : null;
                Set<String> altIds = collectAlternateEntityMediaIds(handles, item.entity, id);
                Object songAlias = lookupInMemoryRecentAlias(handles, cfg, id, altIds, "SONG", rawTitle, rawArtist);
                if (songAlias != null) {
                    String songLang = AmppReflect.getStringFieldFast(aliasLanguageField, songAlias);
                    if (!isBlank(songLang) && cfg.isLanguageAllowed(songLang)) {
                        lang = songLang.trim();
                        break;
                    }
                }
            }
        }
        return lang;
    }

    private void processArtistShelfItemsBatch(
            BridgeHandles handles,
            ScopeConfig cfg,
            ArtistProfileSession session,
            WeakReference<ArtistProfileSession> sessionRef,
            List<ArtistShelfItem> items,
            String artistLang
    ) {
        List<String> visibleIds = new ArrayList<>();
        List<String> songIdsToSchedule = new ArrayList<>();
        int preHitCount = 0;
        int triggeredCount = 0;
        boolean epoxyNeedsRefresh = false;

        for (ArtistShelfItem item : items) {
            Object entity = item.entity;
            String kind = item.kind;
            Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
            if (attrs == null) {
                continue;
            }
            String mediaId = resolveEntityMediaId(handles, entity);
            if (mediaId == null) {
                continue;
            }

            Set<String> altIds = collectAlternateEntityMediaIds(handles, entity, mediaId);
            Set<String> allIds = new LinkedHashSet<>();
            allIds.add(mediaId);
            allIds.addAll(altIds);

            registerEntityWeakRef(session.entitiesById, mediaId, entity);
            session.entityKindById.put(mediaId, kind);
            artistProfileSessionByMediaId.put(mediaId, sessionRef);
            for (String altId : altIds) {
                artistProfileSessionByMediaId.putIfAbsent(altId, sessionRef);
                session.primaryIdByAltId.putIfAbsent(altId, mediaId);
                registerEntityWeakRef(session.entitiesById, altId, entity);
                session.entityKindById.putIfAbsent(altId, kind);
            }

            String[] raw = captureArtistEntityRawMeta(handles, session, mediaId, attrs);
            if (raw != null) {
                for (String altId : altIds) {
                    session.rawMetaById.putIfAbsent(altId, raw);
                }
            }
            String rawTitle = raw != null ? raw[0] : null;
            String rawArtist = raw != null ? raw[1] : null;
            String rawAlbum = raw != null ? raw[2] : null;

            String expectedLangForItem = (item.sameArtist && !isBlank(artistLang)) ? artistLang : null;
            Object preCheckOrig = handles.originalMetadata(mediaId);
            if (preCheckOrig != null && isConflictingAliasForContext(
                    handles, mediaId, preCheckOrig, rawTitle, rawArtist, expectedLangForItem)) {
                if ("ALBUM".equals(kind)) {
                    evictPollutedAlbumForIds(handles, mediaId, altIds, preCheckOrig, rawTitle);
                } else {
                    evictPollutedAliasForId(handles, mediaId, preCheckOrig, rawTitle, false);
                }
            }

            registerArtistEntityWithAmpp(handles, mediaId, entity, attrs, kind);
            handles.mergeLookupIds(mediaId, allIds);
            handles.markCatalogContent(mediaId);

            Object alias = lookupInMemoryRecentAlias(handles, cfg, mediaId, altIds, kind, rawTitle, rawArtist);
            if (alias != null && isConflictingAliasForContext(
                    handles, mediaId, alias, rawTitle, rawArtist, expectedLangForItem)) {
                if ("ALBUM".equals(kind)) {
                    evictPollutedAlbumForIds(handles, mediaId, altIds, alias, rawTitle);
                } else {
                    evictPollutedAliasForId(handles, mediaId, alias, rawTitle, false);
                }
                alias = null;
            }
            if (alias != null) {
                preHitCount++;
                if (!handles.hasOriginalMetadata(mediaId) && aliasMatchesEntityKind(alias, kind)) {
                    handles.rememberOriginalMetadata(mediaId, alias, true);
                }
                recordAliasInSearchIndex(mediaId, rawTitle, rawArtist, rawAlbum, alias);
                handles.applyAliasToEntityRefs(mediaId, alias);
                applyAliasToRecentEntity(entity, alias, kind);
                if (session.isEpoxyRoom) {
                    String curSig = readEntityDisplaySignature(attrs);
                    String builtSig = session.builtDisplaySigById.get(mediaId);
                    if (curSig != null && !curSig.equals(builtSig)) {
                        epoxyNeedsRefresh = true;
                    }
                }
            }

            if (!handles.hasOriginalMetadata(mediaId) && session.triggeredResolveIds.add(mediaId)) {
                visibleIds.add(mediaId);
                List<String> itemGenres = new ArrayList<>();
                collectAttributesGenres(attrs, itemGenres);
                if ("SONG".equals(kind)) {
                    boolean songJaContext = ScopeConfig.containsKana(rawArtist)
                            || hasJapaneseGenre(itemGenres)
                            || (item.sameArtist && ScopeConfig.isJapaneseLanguage(artistLang))
                            || ScopeConfig.isJapaneseLanguage(
                                    handles.lookupKnownOriginalLanguage(null, rawArtist));
                    boolean songChineseOrKoreanGenre = !songJaContext && hasChineseOrKoreanGenre(itemGenres);
                    boolean candidateJapanese = !songChineseOrKoreanGenre
                            && cfg.shouldProbeJapaneseHanCandidate(rawTitle, rawArtist, null, songJaContext);
                    boolean candidateWestern = cfg.allowEnglish
                            && !songJaContext
                            && !(item.sameArtist && ScopeConfig.isJapaneseLanguage(artistLang))
                            && !hasCjkOrAsianGenre(null, itemGenres)
                            && !ScopeConfig.containsKana(rawTitle)
                            && !ScopeConfig.containsHangul(rawTitle)
                            && !ScopeConfig.containsKana(rawArtist)
                            && !ScopeConfig.containsHangul(rawArtist)
                            && (ScopeConfig.containsHan(rawTitle)
                                || ScopeConfig.containsHan(rawArtist)
                                || (item.sameArtist && "en-US".equals(artistLang)));
                    if (candidateJapanese && songJaContext) {
                        markJapaneseTrackId(mediaId);
                    }
                    if (candidateWestern) {
                        if (westernAlbumTrackIds.size() > MAX_WESTERN_ALBUM_TRACK_IDS) {
                            westernAlbumTrackIds.clear();
                        }
                        westernAlbumTrackIds.add(mediaId);
                    }
                    if (cfg.shouldCorrectTitle(rawTitle) || candidateWestern || candidateJapanese) {
                        String[] accMeta = handles.accountMetadata(mediaId);
                        String accTitle = accMeta != null ? accMeta[0] : null;
                        String accArtist = accMeta != null ? accMeta[1] : null;
                        if (shouldRepairAccountTitle(cfg, accTitle, rawTitle, candidateWestern)) {
                            String cleanArtist = !isBlank(rawArtist) ? rawArtist : accArtist;
                            handles.replaceAccountMetadata(mediaId, rawTitle, cleanArtist);
                        }
                        handles.resetOriginalResolutionState(mediaId);
                    }
                    songIdsToSchedule.add(mediaId);
                    triggeredCount++;
                } else if ("ALBUM".equals(kind)) {
                    String targetLang = handles.lookupKnownOriginalLanguage(null, rawArtist);
                    if (!isBlank(targetLang) && !cfg.isLanguageAllowed(targetLang)) {
                        targetLang = null;
                    }
                    if (isBlank(targetLang) && item.sameArtist) {
                        targetLang = artistLang;
                    }
                    if (isBlank(targetLang)) {
                        targetLang = cfg.inferAlbumOriginalLanguage(itemGenres, rawTitle, rawArtist);
                    }
                    if (!isBlank(targetLang)
                            && shouldTriggerDirectAlbumFetch(cfg, rawTitle, rawArtist, targetLang)) {
                        handles.rememberOriginalLanguageForArtist(mediaId, targetLang);
                        handles.resetOriginalResolutionState(mediaId);
                        if (handles.resolveOriginalEntityForInApp(
                                mediaId, handles.localizedEntityAlbum, targetLang, false, handles.priorityVisible)) {
                            triggeredCount++;
                        } else {
                            session.triggeredResolveIds.remove(mediaId);
                        }
                    } else {
                        handles.resetOriginalResolutionState(mediaId);
                        if (handles.resolveCachedOriginalEntity(
                                mediaId, handles.localizedEntityAlbum, false, handles.priorityVisible)) {
                            triggeredCount++;
                        } else {
                            session.triggeredResolveIds.remove(mediaId);
                        }
                        if (item.sameArtist && isBlank(targetLang)) {
                            session.pendingSameArtistAlbumIds.add(mediaId);
                        }
                    }
                } else if ("ARTIST".equals(kind)) {
                    String similarLang = handles.lookupKnownOriginalLanguage(mediaId, rawTitle);
                    if (!isBlank(similarLang) && !cfg.isLanguageAllowed(similarLang)) {
                        similarLang = null;
                    }
                    if (isBlank(similarLang) && !itemGenres.isEmpty()) {
                        similarLang = cfg.inferOriginalLanguage(itemGenres, null);
                    }
                    handles.resetOriginalResolutionState(mediaId);
                    boolean invoked;
                    if (!isBlank(similarLang) && cfg.isLanguageAllowed(similarLang)) {
                        invoked = handles.resolveOriginalEntityForInApp(
                                mediaId, handles.localizedEntityArtist, similarLang, false, handles.priorityVisible);
                    } else {
                        invoked = handles.resolveCachedOriginalEntity(
                                mediaId, handles.localizedEntityArtist, false, handles.priorityVisible);
                    }
                    if (invoked) {
                        triggeredCount++;
                    } else {
                        session.triggeredResolveIds.remove(mediaId);
                    }
                }
            }
        }

        if (!visibleIds.isEmpty()) {
            handles.markVisible(visibleIds);
            handles.enrichLibraryEntitiesForResolution(visibleIds);
        }
        if (!songIdsToSchedule.isEmpty()) {
            handles.schedule(songIdsToSchedule, handles.priorityActivePage, handles.modeOriginalFirst);
            albumTriggerCount.incrementAndGet();
        }
        if (session.isPathRoom && preHitCount > 0) {
            schedulePathRoomRefresh(session);
        }
        if (session.isEpoxyRoom && epoxyNeedsRefresh) {
            scheduleEpoxyRoomRefresh(session);
        }
        if (triggeredCount > 0 || (preHitCount > 0 && session.summaryLogged.compareAndSet(false, true))) {
            String modeLabel = session.isComposeProfile
                    ? "compose"
                    : (session.isPathRoom ? "pathRoom" : (session.isEpoxyRoom ? "epoxyRoom" : "epoxy"));
            context.log(
                    "artistProfile(" + modeLabel
                            + "): artist=" + session.artistMediaId
                            + ", lang=" + artistLang
                            + ", items=" + items.size()
                            + ", preHit=" + preHitCount
                            + ", triggered=" + triggeredCount,
                    null
            );
        }
    }

    private void onArtistProfileOverrideApplied(
            BridgeHandles handles,
            ScopeConfig cfg,
            String mediaId,
            Object alias
    ) {
        WeakReference<ArtistProfileSession> ref = artistProfileSessionByMediaId.get(mediaId);
        if (ref == null) {
            return;
        }
        ArtistProfileSession session = ref.get();
        if (session == null || session.ownerRef.get() == null) {
            return;
        }
        Object effective = handles.effectiveAlias(mediaId);
        Object targetAlias = (effective != null && isAliasObjectAllowedFast(cfg, effective)) ? effective : alias;
        if (targetAlias == null || !isAliasObjectAllowedFast(cfg, targetAlias)) {
            return;
        }
        String[] raw = session.rawMetaById.get(mediaId);
        if (raw == null) {
            raw = handles.accountMetadata(mediaId);
        }
        String rawTitle = raw != null ? raw[0] : null;
        String rawArtist = raw != null && raw.length > 1 ? raw[1] : null;
        String rawAlbum = raw != null && raw.length > 2 ? raw[2] : null;
        String kind = session.entityKindById.get(mediaId);
        if (kind == null) {
            kind = "SONG";
        }
        String expectedLang = (!session.isCrossArtistRoom && !isBlank(session.resolvedArtistLang))
                ? session.resolvedArtistLang
                : null;
        if (isConflictingAliasForContext(handles, mediaId, targetAlias, rawTitle, rawArtist, expectedLang)) {
            if ("ALBUM".equals(kind)) {
                evictPollutedAlbumForIds(handles, mediaId, Collections.emptyList(), targetAlias, rawTitle);
            } else {
                evictPollutedAliasForId(handles, mediaId, targetAlias, rawTitle, false);
            }
            return;
        }
        if (!isAllowedForWesternGuard(targetAlias, rawTitle, rawArtist)) {
            return;
        }
        if (raw != null) {
            recordAliasInSearchIndex(mediaId, rawTitle, rawArtist, rawAlbum, targetAlias);
        }
        applyAliasToWeakEntityList(session.entitiesById.get(mediaId), targetAlias, kind);

        String primaryId = session.primaryIdByAltId.get(mediaId);
        if (primaryId != null && !primaryId.equals(mediaId)) {
            String primaryKind = session.entityKindById.get(primaryId);
            if (primaryKind == null) {
                primaryKind = kind;
            }
            applyAliasToWeakEntityList(session.entitiesById.get(primaryId), targetAlias, primaryKind);
            if (!handles.hasOriginalMetadata(primaryId) && aliasMatchesEntityKind(targetAlias, primaryKind)) {
                handles.rememberOriginalMetadata(primaryId, targetAlias, true);
            }
            handles.applyAliasToEntityRefs(primaryId, targetAlias);
        }

        // Propagate resolved original language to artist header and pending same-artist albums
        String resolvedLang = AmppReflect.getStringFieldFast(aliasLanguageField, targetAlias);
        if (!session.isCrossArtistRoom
                && !isBlank(resolvedLang)
                && cfg.isLanguageAllowed(resolvedLang)
                && (session.artistMediaId == null
                    || session.artistMediaId.equals(mediaId)
                    || session.artistMediaId.equals(primaryId)
                    || "SONG".equals(kind)
                    || ((session.isPathRoom || session.isEpoxyRoom) && "ALBUM".equals(kind)))) {
            String lang = resolvedLang.trim();
            if (isBlank(session.resolvedArtistLang)) {
                session.resolvedArtistLang = lang;
                if (!isBlank(session.artistMediaId)) {
                    handles.rememberOriginalLanguageForArtist(session.artistMediaId, lang);
                    if (session.isComposeProfile
                            && !handles.hasOriginalMetadata(session.artistMediaId)
                            && session.artistHeaderTriggered.compareAndSet(false, true)) {
                        handles.resetOriginalResolutionState(session.artistMediaId);
                        handles.resolveOriginalEntityForInApp(
                                session.artistMediaId, handles.localizedEntityArtist, lang, false, handles.priorityVisible);
                    }
                }
            }
            if (!session.pendingSameArtistAlbumIds.isEmpty()) {
                List<String> drained = new ArrayList<>();
                Iterator<String> it = session.pendingSameArtistAlbumIds.iterator();
                while (it.hasNext()) {
                    String id = it.next();
                    it.remove();
                    if (id != null) {
                        drained.add(id);
                    }
                }
                String targetLang = !isBlank(session.resolvedArtistLang) ? session.resolvedArtistLang : lang;
                for (String albumId : drained) {
                    if (handles.hasOriginalMetadata(albumId)) {
                        continue;
                    }
                    String[] aRaw = session.rawMetaById.get(albumId);
                    String aTitle = aRaw != null ? aRaw[0] : null;
                    String aArtist = aRaw != null && aRaw.length > 1 ? aRaw[1] : null;
                    if (shouldTriggerDirectAlbumFetch(cfg, aTitle, aArtist, targetLang)) {
                        handles.rememberOriginalLanguageForArtist(albumId, targetLang);
                        handles.resetOriginalResolutionState(albumId);
                        handles.resolveOriginalEntityForInApp(
                                albumId, handles.localizedEntityAlbum, targetLang, false, handles.priorityVisible);
                    }
                }
            }
        }

        if (session.isComposeProfile && session.artistMediaId != null
                && (session.artistMediaId.equals(mediaId) || session.artistMediaId.equals(primaryId))) {
            handles.refreshArtistComposeProfiles(session.artistMediaId);
        }
        if (session.isPathRoom) {
            schedulePathRoomRefresh(session);
        }
        if (session.isEpoxyRoom) {
            String sigKey = primaryId != null ? primaryId : mediaId;
            String curSig = readFirstWeakEntityDisplaySignature(session.entitiesById.get(sigKey));
            String builtSig = session.builtDisplaySigById.get(sigKey);
            if (curSig != null && !curSig.equals(builtSig)) {
                scheduleEpoxyRoomRefresh(session);
            }
        }
    }

    private void schedulePathRoomRefresh(ArtistProfileSession session) {
        if (session == null || !session.isPathRoom || session.ownerRef.get() == null) {
            return;
        }
        session.roomRefreshRetryCount.set(0);
        if (!session.roomRefreshPending.compareAndSet(false, true)) {
            return;
        }
        getMainHandler().postDelayed(() -> {
            try {
                refreshPathRoomStateFlow(session);
            } catch (Throwable err) {
                session.roomRefreshPending.set(false);
                context.log("pathRoom refresh error", err);
            }
        }, PATH_ROOM_REFRESH_DEBOUNCE_MS);
    }

    private void refreshPathRoomStateFlow(ArtistProfileSession session) {
        session.roomRefreshPending.set(false);
        if (session == null || !session.isPathRoom) {
            return;
        }
        Object vm = session.ownerRef.get();
        if (vm == null || pathRoomGetUiStateFlowMethod == null) {
            return;
        }
        Object readonlyFlow = invokeSafe(pathRoomGetUiStateFlowMethod, vm);
        if (readonlyFlow == null) {
            return;
        }
        Object innerFlow = resolvePathRoomInnerMutableStateFlow(readonlyFlow);
        if (innerFlow == null || pathRoomMutableFlowGetMethod == null || pathRoomMutableFlowSetMethod == null) {
            return;
        }
        Object current = invokeSafe(pathRoomMutableFlowGetMethod, innerFlow);
        Object nextState = rebuildPathRoomSuccessState(session, current);
        if (nextState == null) {
            // The room may still be in Loading state (a$b) while prepareEntities finishes emitting a$c.
            if (session.roomRefreshRetryCount.incrementAndGet() <= MAX_PATH_ROOM_REFRESH_RETRIES
                    && session.roomRefreshPending.compareAndSet(false, true)) {
                getMainHandler().postDelayed(() -> {
                    try {
                        refreshPathRoomStateFlow(session);
                    } catch (Throwable err) {
                        session.roomRefreshPending.set(false);
                        context.log("pathRoom refresh retry error", err);
                    }
                }, PATH_ROOM_REFRESH_RETRY_MS);
            }
            return;
        }
        session.roomRefreshRetryCount.set(0);
        try {
            pathRoomMutableFlowSetMethod.invoke(innerFlow, nextState);
        } catch (Throwable err) {
            context.log("pathRoom setValue error", err);
        }
    }

    private Object resolvePathRoomInnerMutableStateFlow(Object readonlyFlow) {
        Field cachedField = pathRoomInnerFlowField;
        if (cachedField != null && pathRoomMutableFlowSetMethod != null && pathRoomMutableFlowGetMethod != null) {
            Object inner = AmppReflect.getFieldFast(cachedField, readonlyFlow);
            if (inner != null && pathRoomMutableFlowSetMethod.getDeclaringClass().isInstance(inner)) {
                return inner;
            }
        }
        return findPathRoomMutableStateFlowRecursive(readonlyFlow, 0);
    }

    private Object findPathRoomMutableStateFlowRecursive(Object candidate, int depth) {
        if (candidate == null || depth > 2) {
            return null;
        }
        Class<?> cls = candidate.getClass();
        Method setVal = AmppReflect.findMethodInHierarchy(cls, "setValue", 1);
        Method getVal = AmppReflect.findMethodInHierarchy(cls, "getValue", 0);
        if (setVal != null && getVal != null && setVal.getReturnType() == void.class) {
            pathRoomMutableFlowSetMethod = setVal;
            pathRoomMutableFlowGetMethod = getVal;
            return candidate;
        }
        Class<?> current = cls;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                    continue;
                }
                Object val = AmppReflect.getFieldFast(f, candidate);
                if (val == null || val == candidate) {
                    continue;
                }
                Object found = findPathRoomMutableStateFlowRecursive(val, depth + 1);
                if (found != null) {
                    if (depth == 0) {
                        pathRoomInnerFlowField = f;
                    }
                    return found;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private Object rebuildPathRoomSuccessState(ArtistProfileSession session, Object currentState) {
        if (currentState == null) {
            return null;
        }
        Class<?> cls = currentState.getClass();
        Constructor<?> ctor = pathRoomSuccessStateCtor;
        Field[] fields = pathRoomSuccessStateFields;
        if (ctor == null || fields == null || pathRoomSuccessStateCls != cls) {
            Constructor<?> matchedCtor = null;
            for (Constructor<?> c : cls.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 6
                        && p[0] == String.class
                        && p[1] == String.class
                        && p[2] == String.class
                        && List.class.isAssignableFrom(p[3])
                        && p[4] == String.class
                        && p[5] == boolean.class) {
                    matchedCtor = c;
                    break;
                }
            }
            if (matchedCtor == null) {
                return null;
            }
            Field[] resolvedFields = resolvePathRoomSuccessFields(cls, matchedCtor.getParameterTypes());
            if (resolvedFields == null) {
                return null;
            }
            try {
                matchedCtor.setAccessible(true);
            } catch (Throwable ignored) {
            }
            pathRoomSuccessStateCls = cls;
            pathRoomSuccessStateCtor = matchedCtor;
            pathRoomSuccessStateFields = resolvedFields;
            ctor = matchedCtor;
            fields = resolvedFields;
        }
        int listIdx = pathRoomListFieldIndex;
        Object oldListObj = AmppReflect.getFieldFast(fields[listIdx], currentState);
        if (!(oldListObj instanceof List<?>)) {
            return null;
        }
        List<?> oldList = (List<?>) oldListObj;
        if (oldList.isEmpty()) {
            return null;
        }
        // Avoid ArrayList.equals(VersionedSectionList) returning true on the first refresh.
        if (!(oldListObj instanceof VersionedSectionList<?>)) {
            try {
                fields[listIdx].set(currentState, new VersionedSectionList<>(0L, new ArrayList<>(oldList)));
            } catch (Throwable ignored) {
            }
        }
        Object[] args = new Object[fields.length];
        for (int i = 0; i < fields.length; i++) {
            if (i == listIdx) {
                VersionedSectionList<Object> rebuiltList = new VersionedSectionList<>(
                        session.roomStateVersion.incrementAndGet(), new ArrayList<>(oldList));
                pathRoomSessionByEntitiesList.put(rebuiltList, session);
                seenLockupLists.put(rebuiltList, Boolean.TRUE);
                args[i] = rebuiltList;
            } else {
                args[i] = AmppReflect.getFieldFast(fields[i], currentState);
            }
        }
        try {
            return ctor.newInstance(args);
        } catch (Throwable err) {
            context.log("rebuildPathRoomSuccessState error", err);
            return null;
        }
    }

    private static Field[] resolvePathRoomSuccessFields(Class<?> cls, Class<?>[] paramTypes) {
        String[] preferredNames = new String[]{"a", "b", "c", "d", "e", "f"};
        Field[] result = new Field[paramTypes.length];
        boolean allNamedFound = true;
        for (int i = 0; i < paramTypes.length; i++) {
            try {
                Field f = cls.getDeclaredField(preferredNames[i]);
                if (!Modifier.isStatic(f.getModifiers()) && paramTypes[i].isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    result[i] = f;
                } else {
                    allNamedFound = false;
                    break;
                }
            } catch (Throwable ignored) {
                allNamedFound = false;
                break;
            }
        }
        if (allNamedFound) {
            return result;
        }
        List<Field> stringFields = new ArrayList<>();
        Field listField = null;
        Field boolField = null;
        for (Field f : cls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            Class<?> t = f.getType();
            if (t == String.class) {
                stringFields.add(f);
            } else if (List.class.isAssignableFrom(t) && listField == null) {
                listField = f;
            } else if (t == boolean.class && boolField == null) {
                boolField = f;
            }
        }
        if (stringFields.size() != 4 || listField == null || boolField == null) {
            return null;
        }
        result[0] = stringFields.get(0);
        result[1] = stringFields.get(1);
        result[2] = stringFields.get(2);
        result[3] = listField;
        result[4] = stringFields.get(3);
        result[5] = boolField;
        for (Field f : result) {
            try {
                f.setAccessible(true);
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    private void applyAliasToWeakEntityList(List<WeakReference<Object>> refs, Object alias, String kind) {
        if (refs == null || alias == null) {
            return;
        }
        synchronized (refs) {
            Iterator<WeakReference<Object>> it = refs.iterator();
            while (it.hasNext()) {
                Object entity = it.next().get();
                if (entity == null) {
                    it.remove();
                    continue;
                }
                applyAliasToRecentEntity(entity, alias, kind);
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4b. Apple Music 7.1.0-1635 Library Artists Dynamic Re-sorting
    // -------------------------------------------------------------------------

    private void installLibraryArtistSortHooks(ClassLoader hostLoader) {
        Class<?> vmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_DETAILS_VIEW_MODEL);
        if (vmCls == null) {
            context.log("artist sort: LibraryDetailsViewModel not found", null);
            return;
        }

        Method createDsMethod = findLibraryDataSourceFactory(vmCls);
        if (createDsMethod == null) {
            context.log("artist sort: createDataSource(Ldbi,int,String,long,String) not found", null);
            return;
        }

        Class<?>[] params = createDsMethod.getParameterTypes();
        dbiBaseCls = params[0];
        r9bBaseCls = createDsMethod.getReturnType();
        dbiGetItemCountMethod = AmppReflect.findMethodInHierarchy(dbiBaseCls, "getItemCount", 0);
        dbiGetItemAtIndexMethod = AmppReflect.findMethodInHierarchy(dbiBaseCls, "getItemAtIndex", 1);
        dbiGetSectionsMethod = findUniqueZeroArgMethodReturning(dbiBaseCls, Vector.class);
        r9bBuildSectionHeadersMethod = findUniqueOneArgMethod(r9bBaseCls, Vector.class, ArrayList.class);
        if (r9bBuildSectionHeadersMethod == null) {
            r9bBuildSectionHeadersMethod = findUniqueOneArgMethod(r9bBaseCls, Vector.class, List.class);
        }
        r9bGetItemCountMethod = AmppReflect.findMethodInHierarchy(r9bBaseCls, "getItemCount", 0);
        r9bIsEnabledMethod = AmppReflect.findMethodInHierarchy(r9bBaseCls, "isEnabled", 0);

        if (dbiGetItemCountMethod == null
                || dbiGetItemAtIndexMethod == null
                || dbiGetSectionsMethod == null
                || r9bBuildSectionHeadersMethod == null
                || r9bGetItemCountMethod == null) {
            context.log(
                    "artist sort structural targets incomplete: count=" + (dbiGetItemCountMethod != null)
                            + ", itemAt=" + (dbiGetItemAtIndexMethod != null)
                            + ", sections=" + (dbiGetSectionsMethod != null)
                            + ", buildHeaders=" + (r9bBuildSectionHeadersMethod != null)
                            + ", r9bCount=" + (r9bGetItemCountMethod != null),
                    null
            );
            return;
        }

        if (registerIntercept(dbiGetSectionsMethod, PluginHooks.PRIORITY_HIGH, this::interceptDbiGetSections)) {
            libraryHookCount++;
        }

        if (registerIntercept(createDsMethod, PluginHooks.PRIORITY_HIGH, chain -> {
            ArtistSortState preparedState = null;
            try {
                ScopeConfig cfg = configRef.get();
                Object[] args = chain.getArgs();
                if (cfg.optimizeArtistSorting
                        && args != null
                        && args.length == 5
                        && args[0] != null
                        && dbiBaseCls.isInstance(args[0])
                        && args[1] instanceof Integer
                        && ((Integer) args[1]).intValue() == ARTIST_PAGE_CONTENT_TYPE) {
                    Object vm = chain.getThisObject();
                    boolean showAlbumsList = vm != null
                            && libDetailsVmIsShowAlbumsListMethod != null
                            && Boolean.TRUE.equals(invokeSafe(libDetailsVmIsShowAlbumsListMethod, vm));
                    if (!showAlbumsList) {
                        preparedState = prepareArtistSortStateBeforeDataSource(args[0], cfg);
                    }
                }
            } catch (Throwable err) {
                context.log("artist sort prepare error", err);
            }

            Object ds = chain.proceed();

            try {
                if (preparedState != null && ds != null && r9bBaseCls.isInstance(ds)) {
                    preparedState.dataSourceRef = new WeakReference<>(ds);
                    artistSortStatesByDataSource.put(ds, preparedState);
                    resolveSectionedDataSourceMeta(ds, preparedState.sectionsVector, preparedState.itemCount);
                }
            } catch (Throwable err) {
                context.log("artist sort post-createDataSource error", err);
            }
            return ds;
        })) {
            libraryHookCount++;
        }
    }

    private Object interceptDbiGetSections(PluginChain chain) throws Throwable {
        if (!Boolean.TRUE.equals(bypassArtistSort.get())) {
            ArtistSortState state = artistSortStatesByDbi.get(chain.getThisObject());
            if (state != null && state.active && state.sortingEnabled) {
                Vector<Object> vec = state.sectionsVector;
                if (vec != null && !vec.isEmpty()) {
                    return new Vector<>(vec);
                }
            }
        }
        return chain.proceed();
    }

    private Method findLibraryDataSourceFactory(Class<?> vmCls) {
        for (Method m : AmppReflect.findAllMethodsByName(vmCls, "createDataSource")) {
            Class<?>[] params = m.getParameterTypes();
            if (params.length != 5) {
                continue;
            }
            if (params[1] == int.class
                    && params[2] == String.class
                    && params[3] == long.class
                    && params[4] == String.class
                    && !params[0].isPrimitive()
                    && !params[0].getName().contains("MediaApiSearchResultsResponse")
                    && !m.getReturnType().isPrimitive()
                    && m.getReturnType() != Object.class) {
                return m;
            }
        }
        return null;
    }

    private static Method findUniqueZeroArgMethodReturning(Class<?> owner, Class<?> returnType) {
        if (owner == null || returnType == null) {
            return null;
        }
        Method match = null;
        Class<?> current = owner;
        while (current != null && current != Object.class) {
            for (Method m : current.getDeclaredMethods()) {
                if (m.isBridge() || m.isSynthetic() || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (m.getParameterCount() == 0 && returnType.equals(m.getReturnType())) {
                    if (match != null && !match.getName().equals(m.getName())) {
                        return null;
                    }
                    if (match == null) {
                        m.setAccessible(true);
                        match = m;
                    }
                }
            }
            if (match != null) {
                return match;
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private static Method findUniqueOneArgMethod(Class<?> owner, Class<?> argType, Class<?> returnType) {
        if (owner == null || argType == null || returnType == null) {
            return null;
        }
        Method match = null;
        Class<?> current = owner;
        while (current != null && current != Object.class) {
            for (Method m : current.getDeclaredMethods()) {
                if (m.isBridge() || m.isSynthetic() || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (m.getParameterCount() == 1
                        && argType.equals(m.getParameterTypes()[0])
                        && returnType.equals(m.getReturnType())) {
                    if (match != null && !match.getName().equals(m.getName())) {
                        return null;
                    }
                    if (match == null) {
                        m.setAccessible(true);
                        match = m;
                    }
                }
            }
            if (match != null) {
                return match;
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private ArtistSortState prepareArtistSortStateBeforeDataSource(Object dbi, ScopeConfig cfg) {
        int itemCount = invokeInt(dbiGetItemCountMethod, dbi, -1);
        if (itemCount <= 0 || itemCount > MAX_ARTIST_SORT_ITEMS) {
            return null;
        }

        String[] rawNames;
        String[] catalogIds;
        String[] displayNames;
        List<ArtistSectionSorter.SectionSpec> nativeSpecs;
        BridgeHandles handles = bridgeHandles;

        Boolean prevBypass = bypassArtistSort.get();
        bypassArtistSort.set(Boolean.TRUE);
        try {
            Object item0 = invokeSafe(dbiGetItemAtIndexMethod, dbi, Integer.valueOf(0));
            if (item0 == null || modelArtistItemCls == null || !modelArtistItemCls.isInstance(item0)) {
                return null;
            }
            Object rawSectionsObj = invokeSafe(dbiGetSectionsMethod, dbi);
            if (!(rawSectionsObj instanceof Vector<?>) || ((Vector<?>) rawSectionsObj).isEmpty()) {
                return null;
            }
            Vector<?> nativeSections = (Vector<?>) rawSectionsObj;
            if (!ensureSectionModelMeta(nativeSections, itemCount)) {
                return null;
            }
            nativeSpecs = snapshotSectionSpecs(nativeSections);
            if (nativeSpecs.isEmpty()) {
                return null;
            }

            rawNames = new String[itemCount];
            catalogIds = new String[itemCount];
            displayNames = new String[itemCount];
            for (int i = 0; i < itemCount; i++) {
                Object item = (i == 0) ? item0 : invokeSafe(dbiGetItemAtIndexMethod, dbi, Integer.valueOf(i));
                if (item == null) {
                    rawNames[i] = "";
                    catalogIds[i] = null;
                    displayNames[i] = "";
                    continue;
                }
                String raw = invokeString(itemGetArtistNameMethod, item);
                if (isBlank(raw)) {
                    raw = invokeString(itemGetTitleMethod, item);
                }
                raw = raw != null ? raw : "";
                String catId = resolveContentItemCatalogMediaId(handles, item);
                rawNames[i] = raw;
                catalogIds[i] = catId;
                displayNames[i] = resolveArtistDisplayName(handles, cfg, catId, raw);
            }
        } finally {
            if (prevBypass == null) {
                bypassArtistSort.remove();
            } else {
                bypassArtistSort.set(prevBypass);
            }
        }

        List<ArtistSectionSorter.ArtistEntry> entries = new ArrayList<>(itemCount);
        for (int i = 0; i < itemCount; i++) {
            entries.add(new ArtistSectionSorter.ArtistEntry(i, rawNames[i], displayNames[i]));
        }
        ArtistSectionSorter.LocaleBucketizer bucketizer =
                ArtistSectionSorter.createDefaultBucketizer(Locale.getDefault());
        ArtistSectionSorter.SortResult result = ArtistSectionSorter.sort(entries, bucketizer);
        Vector<Object> sortedSections = buildLkbiVector(result.sections);
        if (sortedSections == null || sortedSections.isEmpty()) {
            return null;
        }

        if (!ensureArtistDbiHooksInstalled(dbi.getClass())) {
            return null;
        }

        ArtistSortState state = new ArtistSortState(
                dbi,
                itemCount,
                rawNames,
                catalogIds,
                displayNames,
                result.sortedToNative,
                result.sections,
                sortedSections,
                nativeSpecs
        );
        artistSortStatesByDbi.put(dbi, state);
        return state;
    }

    private boolean ensureArtistDbiHooksInstalled(Class<?> dbiCls) {
        if (dbiCls == null) {
            return false;
        }
        if (!hookedArtistDbiClasses.add(dbiCls)) {
            return true;
        }
        Method getItemMethod = AmppReflect.findMethodInHierarchy(dbiCls, "getItemAtIndex", 1);
        if (getItemMethod == null || Modifier.isAbstract(getItemMethod.getModifiers())) {
            hookedArtistDbiClasses.remove(dbiCls);
            return false;
        }
        boolean hooked = registerIntercept(getItemMethod, PluginHooks.PRIORITY_HIGH, chain -> {
            int reqIdx = -1;
            int nativeIdx = -1;
            Object[] modifiedArgs = null;
            ArtistSortState state = null;
            try {
                if (!Boolean.TRUE.equals(bypassArtistSort.get())) {
                    state = artistSortStatesByDbi.get(chain.getThisObject());
                    if (state != null && state.active && state.sortingEnabled) {
                        Object[] args = chain.getArgs();
                        if (args != null && args.length == 1 && args[0] instanceof Integer) {
                            reqIdx = ((Integer) args[0]).intValue();
                            int[] map = state.sortedToNative;
                            nativeIdx = (map != null && reqIdx >= 0 && reqIdx < map.length) ? map[reqIdx] : reqIdx;
                            if (nativeIdx != reqIdx) {
                                modifiedArgs = new Object[]{Integer.valueOf(nativeIdx)};
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            Object item = (modifiedArgs != null) ? chain.proceed(modifiedArgs) : chain.proceed();

            try {
                if (item != null && state != null && state.active && state.sortingEnabled) {
                    String[] disp = state.resolvedDisplayNames;
                    String[] raw = state.rawNames;
                    if (disp != null && raw != null && nativeIdx >= 0 && nativeIdx < disp.length) {
                        String target = disp[nativeIdx];
                        if (!isBlank(target) && !target.equals(raw[nativeIdx])) {
                            applyArtistDisplayNameToItem(item, target);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return item;
        });
        if (!hooked) {
            hookedArtistDbiClasses.remove(dbiCls);
            return false;
        }
        libraryHookCount++;

        if (dbiGetSectionsMethod != null) {
            Method concreteSections = findUniqueZeroArgMethodReturning(dbiCls, Vector.class);
            if (concreteSections != null
                    && !Modifier.isAbstract(concreteSections.getModifiers())
                    && !concreteSections.getDeclaringClass().equals(dbiGetSectionsMethod.getDeclaringClass())) {
                if (registerIntercept(concreteSections, PluginHooks.PRIORITY_HIGH, this::interceptDbiGetSections)) {
                    libraryHookCount++;
                }
            }
        }
        return true;
    }

    private boolean ensureSectionModelMeta(Vector<?> nativeSections, int totalItems) {
        if (sectionModelCls != null
                && sectionTitleField != null
                && sectionLocationField != null
                && sectionCountField != null) {
            return true;
        }
        Object s0 = null;
        Object s1 = null;
        for (Object elem : nativeSections) {
            if (elem == null) {
                continue;
            }
            if (s0 == null) {
                s0 = elem;
            } else {
                s1 = elem;
                break;
            }
        }
        if (s0 == null) {
            return false;
        }
        Class<?> cls = s0.getClass();
        Constructor<?> ctor = null;
        try {
            ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable ignored) {
        }

        Field titleF = null;
        List<Field> longFields = new ArrayList<>(2);
        for (Field f : cls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            if (f.getType() == String.class && titleF == null) {
                f.setAccessible(true);
                titleF = f;
            } else if (f.getType() == long.class) {
                f.setAccessible(true);
                longFields.add(f);
            }
        }
        if (titleF == null || longFields.size() != 2) {
            return false;
        }

        Field locF = null;
        Field cntF = null;
        Field f0 = longFields.get(0);
        Field f1 = longFields.get(1);
        try {
            long s0f0 = f0.getLong(s0);
            long s0f1 = f1.getLong(s0);
            if (s1 != null) {
                long s1f0 = f0.getLong(s1);
                long s1f1 = f1.getLong(s1);
                if (s0f0 == 0L && s1f0 == s0f1) {
                    locF = f0;
                    cntF = f1;
                } else if (s0f1 == 0L && s1f1 == s0f0) {
                    locF = f1;
                    cntF = f0;
                }
            } else if (totalItems > 0) {
                if (s0f0 == 0L && s0f1 == totalItems) {
                    locF = f0;
                    cntF = f1;
                } else if (s0f1 == 0L && s0f0 == totalItems) {
                    locF = f1;
                    cntF = f0;
                }
            }
            if (locF == null || cntF == null) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }

        sectionModelCls = cls;
        sectionModelCtor = ctor;
        sectionTitleField = titleF;
        sectionLocationField = locF;
        sectionCountField = cntF;
        return true;
    }

    private List<ArtistSectionSorter.SectionSpec> snapshotSectionSpecs(Vector<?> sections) {
        if (sections == null || sectionTitleField == null || sectionLocationField == null || sectionCountField == null) {
            return Collections.emptyList();
        }
        List<ArtistSectionSorter.SectionSpec> specs = new ArrayList<>(sections.size());
        for (Object sec : sections) {
            if (sec == null) {
                continue;
            }
            try {
                String title = (String) sectionTitleField.get(sec);
                long start = sectionLocationField.getLong(sec);
                long count = sectionCountField.getLong(sec);
                specs.add(new ArtistSectionSorter.SectionSpec(title, start, count));
            } catch (Throwable ignored) {
            }
        }
        return specs;
    }

    static Object allocateSectionModel(Class<?> cls) {
        if (cls == null) {
            return null;
        }
        try {
            Constructor<?> ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable ignored) {
        }

        initZeroArgAllocators();
        if (unsafeInstance != null && unsafeAllocateInstanceMethod != null) {
            try {
                return unsafeAllocateInstanceMethod.invoke(unsafeInstance, cls);
            } catch (Throwable ignored) {
            }
        }
        if (oisNewInstanceMethod != null) {
            try {
                return oisNewInstanceMethod.invoke(null, cls, Object.class);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void initZeroArgAllocators() {
        if (!ALLOCATOR_INIT.compareAndSet(false, true)) {
            return;
        }
        try {
            Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeCls.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object inst = theUnsafe.get(null);
            Method alloc = unsafeCls.getMethod("allocateInstance", Class.class);
            if (inst != null && alloc != null) {
                unsafeInstance = inst;
                unsafeAllocateInstanceMethod = alloc;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method oisNew = java.io.ObjectInputStream.class.getDeclaredMethod(
                    "newInstance", Class.class, Class.class);
            oisNew.setAccessible(true);
            oisNewInstanceMethod = oisNew;
        } catch (Throwable ignored) {
        }
    }

    private Vector<Object> buildLkbiVector(List<ArtistSectionSorter.SectionSpec> specs) {
        if (specs == null
                || specs.isEmpty()
                || sectionModelCls == null
                || sectionTitleField == null
                || sectionLocationField == null
                || sectionCountField == null) {
            return null;
        }
        Vector<Object> vec = new Vector<>(specs.size());
        for (ArtistSectionSorter.SectionSpec spec : specs) {
            Object obj = null;
            if (sectionModelCtor != null) {
                try {
                    obj = sectionModelCtor.newInstance();
                } catch (Throwable ignored) {
                }
            }
            if (obj == null) {
                obj = allocateSectionModel(sectionModelCls);
            }
            if (obj == null) {
                return null;
            }
            try {
                sectionTitleField.set(obj, spec.title);
                sectionLocationField.setLong(obj, spec.startIndex);
                sectionCountField.setLong(obj, spec.count);
                vec.add(obj);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return vec;
    }

    private void resolveSectionedDataSourceMeta(Object ds, Vector<?> sections, int dbiCount) {
        if (ds == null || sections == null || sections.isEmpty() || r9bBaseCls == null) {
            return;
        }
        if (r9bHeaderMapField != null && r9bHeaderPositionsField != null && r9bSectionCountField != null) {
            return;
        }

        Field dbiF = r9bDbiField;
        Field headerMapF = r9bHeaderMapField;
        List<Integer> expectedHeaderPositions = null;
        int minHeaderKey = -1;
        List<Field> intCandidates = new ArrayList<>();
        List<Field> lruFields = new ArrayList<>();
        List<Method> lruClearMethods = new ArrayList<>();
        List<Field> listFields = new ArrayList<>();

        Class<?> current = r9bBaseCls;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                f.setAccessible(true);
                try {
                    if (f.getType() == int.class) {
                        if (!Modifier.isFinal(f.getModifiers()) && f.getInt(ds) == sections.size()) {
                            intCandidates.add(f);
                        }
                        continue;
                    }
                    Object val = f.get(ds);
                    if (val == null) {
                        continue;
                    }
                    if (dbiF == null && dbiBaseCls != null && dbiBaseCls.isInstance(val)) {
                        dbiF = f;
                    }
                    if (val instanceof Map<?, ?>) {
                        Map<?, ?> map = (Map<?, ?>) val;
                        if (headerMapF == null
                                && commonHeaderItemCls != null
                                && containsCommonHeaderValue(map)) {
                            headerMapF = f;
                            List<Integer> keys = new ArrayList<>();
                            for (Object k : map.keySet()) {
                                if (k instanceof Integer) {
                                    keys.add((Integer) k);
                                }
                            }
                            Collections.sort(keys);
                            expectedHeaderPositions = keys;
                            minHeaderKey = keys.isEmpty() ? -1 : keys.get(0).intValue();
                            continue;
                        }
                    }
                    if (val instanceof List<?>) {
                        listFields.add(f);
                        continue;
                    }
                    Method clearM = findZeroArgClearMethod(val.getClass());
                    if (clearM != null) {
                        lruFields.add(f);
                        lruClearMethods.add(clearM);
                    }
                } catch (Throwable ignored) {
                }
            }
            current = current.getSuperclass();
        }

        if (headerMapF == null) {
            return;
        }
        if (expectedHeaderPositions == null) {
            try {
                Object mapObj = headerMapF.get(ds);
                if (mapObj instanceof Map<?, ?>) {
                    List<Integer> keys = new ArrayList<>();
                    for (Object k : ((Map<?, ?>) mapObj).keySet()) {
                        if (k instanceof Integer) {
                            keys.add((Integer) k);
                        }
                    }
                    Collections.sort(keys);
                    expectedHeaderPositions = keys;
                    minHeaderKey = keys.isEmpty() ? -1 : keys.get(0).intValue();
                }
            } catch (Throwable ignored) {
            }
        }

        Field headerPosF = r9bHeaderPositionsField;
        if (headerPosF == null && expectedHeaderPositions != null) {
            for (Field lf : listFields) {
                try {
                    List<?> list = (List<?>) lf.get(ds);
                    if (list != null && list.size() == sections.size() && list.equals(expectedHeaderPositions)) {
                        headerPosF = lf;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        Field sectionCountF = r9bSectionCountField;
        if (sectionCountF == null) {
            if (intCandidates.size() == 1) {
                sectionCountF = intCandidates.get(0);
            } else if (intCandidates.size() > 1) {
                int baseItemCount = invokeInt(r9bGetItemCountMethod, ds, -1);
                for (Field f : intCandidates) {
                    try {
                        int orig = f.getInt(ds);
                        if (minHeaderKey > 0 && orig == minHeaderKey) {
                            continue;
                        }
                        if (baseItemCount >= 0 && r9bIsEnabledMethod != null) {
                            try {
                                f.setInt(ds, 0);
                                boolean stillEnabled = Boolean.TRUE.equals(invokeSafe(r9bIsEnabledMethod, ds));
                                int probedCount = invokeInt(r9bGetItemCountMethod, ds, -1);
                                if (stillEnabled && probedCount == baseItemCount - orig) {
                                    sectionCountF = f;
                                    break;
                                }
                            } finally {
                                f.setInt(ds, orig);
                            }
                        } else if (orig != dbiCount) {
                            sectionCountF = f;
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        // Remove headerMapF from lruFields if it happened to be added before discovery.
        List<Field> cleanLruFields = new ArrayList<>();
        List<Method> cleanLruClears = new ArrayList<>();
        for (int i = 0; i < lruFields.size(); i++) {
            if (!lruFields.get(i).equals(headerMapF)) {
                cleanLruFields.add(lruFields.get(i));
                cleanLruClears.add(lruClearMethods.get(i));
            }
        }

        if (dbiF != null) {
            r9bDbiField = dbiF;
        }
        r9bHeaderMapField = headerMapF;
        if (headerPosF != null) {
            r9bHeaderPositionsField = headerPosF;
        }
        if (sectionCountF != null) {
            r9bSectionCountField = sectionCountF;
        }
        if (!cleanLruFields.isEmpty()) {
            r9bLruCacheFields = cleanLruFields.toArray(new Field[0]);
            r9bLruClearMethods = cleanLruClears.toArray(new Method[0]);
        }
    }

    private boolean containsCommonHeaderValue(Map<?, ?> map) {
        if (map.isEmpty() || commonHeaderItemCls == null) {
            return false;
        }
        for (Object v : map.values()) {
            if (v != null && commonHeaderItemCls.isInstance(v)) {
                return true;
            }
        }
        return false;
    }

    private static Method findZeroArgClearMethod(Class<?> cls) {
        if (cls == null || cls == Object.class) {
            return null;
        }
        Method clearM = AmppReflect.findMethodInHierarchy(cls, "clear", 0);
        if (clearM != null && clearM.getReturnType() == void.class) {
            return clearM;
        }
        Method evictM = AmppReflect.findMethodInHierarchy(cls, "evictAll", 0);
        if (evictM != null && evictM.getReturnType() == void.class) {
            return evictM;
        }
        return null;
    }

    private String resolveArtistDisplayName(
            BridgeHandles handles,
            ScopeConfig cfg,
            String catalogId,
            String rawName
    ) {
        String fallback = rawName != null ? rawName : "";
        if (cfg == null) {
            return fallback;
        }
        if (handles != null) {
            if (isPositiveDigits(catalogId)) {
                Object eff = handles.effectiveAlias(catalogId);
                String resolved = extractAllowedArtistName(cfg, eff, rawName);
                if (!isBlank(resolved)) {
                    return resolved;
                }
                if (handles.storeOriginalMetadataMap != null) {
                    Object stored = handles.storeOriginalMetadataMap.get(catalogId);
                    resolved = extractAllowedArtistName(cfg, stored, rawName);
                    if (!isBlank(resolved)) {
                        return resolved;
                    }
                }
            }
            Object shared = handles.lookupSharedOriginalArtistAlias(catalogId, rawName);
            String resolved = extractAllowedArtistName(cfg, shared, rawName);
            if (!isBlank(resolved)) {
                return resolved;
            }
            if (isPositiveDigits(catalogId)) {
                Object memArtist = handles.cachedOriginalEntityInMemory(
                        handles.localizedEntityArtist, catalogId, null);
                resolved = extractAllowedArtistName(cfg, memArtist, rawName);
                if (!isBlank(resolved)) {
                    return resolved;
                }
            }
        }
        String indexed = searchIndex.findCorrectedArtistByRawName(rawName);
        if (!isBlank(indexed) && cfg.isAliasAllowed(null, null, indexed)) {
            if (ScopeConfig.containsKana(rawName) || ScopeConfig.containsHangul(rawName)) {
                if (!ScopeConfig.containsCjkKanaOrHangul(indexed)) {
                    return fallback;
                }
            } else if (ScopeConfig.containsHan(rawName) && !ScopeConfig.containsCjkKanaOrHangul(indexed)) {
                if (!ScopeConfig.isWesternRestorationAlias(null, indexed, null, rawName)) {
                    return fallback;
                }
            }
            return indexed.trim();
        }
        return fallback;
    }

    private String extractAllowedArtistName(ScopeConfig cfg, Object alias, String rawName) {
        if (alias == null || !isAliasObjectAllowedFast(cfg, alias)) {
            return null;
        }
        if (!isAllowedForWesternGuard(alias, rawName, rawName)) {
            return null;
        }
        String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        if (isBlank(artist)) {
            artist = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        }
        return !isBlank(artist) ? artist.trim() : null;
    }

    private void applyArtistDisplayNameToItem(Object item, String displayName) {
        if (item == null || isBlank(displayName)) {
            return;
        }
        String curArtist = invokeString(itemGetArtistNameMethod, item);
        if (!displayName.equals(curArtist)) {
            invokeSafe(itemSetArtistNameMethod, item, displayName);
        }
        String curTitle = invokeString(itemGetTitleMethod, item);
        if (!displayName.equals(curTitle)) {
            invokeSafe(itemSetTitleMethod, item, displayName);
        }
    }

    private ArtistSortState findArtistSortStateForSession(LibraryDetailsSession session) {
        if (session == null || r9bBaseCls == null) {
            return null;
        }
        ViewGroup rv = session.recyclerViewRef.get();
        if (rv != null && recyclerGetAdapterMethod != null) {
            Object adapter = invokeSafe(recyclerGetAdapterMethod, rv);
            if (adapter != null) {
                Object ds = resolveDataSourceFromAdapter(adapter);
                if (ds != null) {
                    ArtistSortState state = artistSortStatesByDataSource.get(ds);
                    if (state != null) {
                        return state;
                    }
                }
            }
        }
        Object fragment = session.fragmentRef.get();
        if (fragment != null && libFragFastScrollerField != null) {
            Object fastScroller = AmppReflect.getFieldFast(libFragFastScrollerField, fragment);
            if (fastScroller != null) {
                Object ds = resolveDataSourceFromHolder(fastScroller, true);
                if (ds != null) {
                    return artistSortStatesByDataSource.get(ds);
                }
            }
        }
        return null;
    }

    private Object resolveDataSourceFromAdapter(Object adapter) {
        return resolveDataSourceFromHolder(adapter, false);
    }

    private Object resolveDataSourceFromHolder(Object holder, boolean isFastScroller) {
        if (holder == null || r9bBaseCls == null) {
            return null;
        }
        Field cached = isFastScroller ? fastScrollerDataSourceField : adapterDataSourceField;
        if (cached != null) {
            Object val = AmppReflect.getFieldFast(cached, holder);
            if (val != null && r9bBaseCls.isInstance(val)) {
                return val;
            }
        }
        Class<?> current = holder.getClass();
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                    continue;
                }
                f.setAccessible(true);
                Object val = AmppReflect.getFieldFast(f, holder);
                if (val != null && r9bBaseCls.isInstance(val)) {
                    if (isFastScroller) {
                        fastScrollerDataSourceField = f;
                    } else {
                        adapterDataSourceField = f;
                    }
                    return val;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private void notifyArtistAliasUpdated(
            LibraryDetailsSession session,
            String mediaId,
            String rawArtist,
            String rawTitle,
            Object alias
    ) {
        if (session == null || session.destroyed || alias == null) {
            return;
        }
        ArtistSortState state = findArtistSortStateForSession(session);
        if (state == null || !state.active || !state.sortingEnabled) {
            return;
        }
        String corrected = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        if (isBlank(corrected)) {
            corrected = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        }
        if (isBlank(corrected)) {
            return;
        }
        corrected = corrected.trim();

        String matchKey = normalizedArtistNameKey(!isBlank(rawArtist) ? rawArtist : rawTitle);
        String[] disp = state.resolvedDisplayNames;
        boolean updated = false;
        for (int i = 0; i < state.itemCount; i++) {
            boolean matchesId = isPositiveDigits(mediaId) && mediaId.equals(state.catalogIds[i]);
            boolean matchesName = !matchKey.isEmpty() && matchKey.equals(normalizedArtistNameKey(state.rawNames[i]));
            if (matchesId || matchesName) {
                if (disp != null && i < disp.length && !corrected.equals(disp[i])) {
                    disp[i] = corrected;
                    updated = true;
                }
            }
        }
        if (updated) {
            scheduleArtistResort(session, state, ARTIST_RESORT_DEBOUNCE_MS);
        }
    }

    private void scheduleArtistResort(LibraryDetailsSession session, ArtistSortState state, long delayMs) {
        if (state == null || !state.active) {
            return;
        }
        if (!state.resortScheduled.compareAndSet(false, true)) {
            return;
        }
        getMainHandler().postDelayed(() -> {
            state.resortScheduled.set(false);
            try {
                executeArtistResort(session, state);
            } catch (Throwable err) {
                context.log("executeArtistResort error", err);
            }
        }, delayMs);
    }

    private void executeArtistResort(LibraryDetailsSession session, ArtistSortState state) {
        if (state == null || !state.active) {
            return;
        }
        ScopeConfig cfg = configRef.get();
        if (!cfg.optimizeArtistSorting) {
            return;
        }
        if (session != null && (session.destroyed || session.scrollState != 0)) {
            state.resortPending.set(true);
            return;
        }
        BridgeHandles handles = bridgeHandles;
        String[] newDisplayNames = new String[state.itemCount];
        List<ArtistSectionSorter.ArtistEntry> entries = new ArrayList<>(state.itemCount);
        for (int i = 0; i < state.itemCount; i++) {
            String resolved = resolveArtistDisplayName(handles, cfg, state.catalogIds[i], state.rawNames[i]);
            newDisplayNames[i] = resolved;
            entries.add(new ArtistSectionSorter.ArtistEntry(i, state.rawNames[i], resolved));
        }
        ArtistSectionSorter.SortResult result = ArtistSectionSorter.sort(
                entries,
                ArtistSectionSorter.createDefaultBucketizer(Locale.getDefault()),
                state.sortedToNative,
                state.sectionSpecs
        );
        if (result.orderChanged) {
            applySortedStateToDataSource(
                    state, session, result.sortedToNative, result.sections, newDisplayNames, true);
        } else {
            state.resolvedDisplayNames = newDisplayNames;
        }
    }

    private void applyArtistSortConfigChange(
            ArtistSortState state,
            List<LibraryDetailsSession> sessions,
            boolean enabled
    ) {
        if (state == null || !state.active) {
            return;
        }
        LibraryDetailsSession matchedSession = null;
        if (sessions != null) {
            for (LibraryDetailsSession s : sessions) {
                if (s != null && !s.destroyed && findArtistSortStateForSession(s) == state) {
                    matchedSession = s;
                    break;
                }
            }
        }
        if (enabled) {
            ScopeConfig cfg = configRef.get();
            BridgeHandles handles = bridgeHandles;
            String[] newDisplayNames = new String[state.itemCount];
            List<ArtistSectionSorter.ArtistEntry> entries = new ArrayList<>(state.itemCount);
            for (int i = 0; i < state.itemCount; i++) {
                String resolved = resolveArtistDisplayName(handles, cfg, state.catalogIds[i], state.rawNames[i]);
                newDisplayNames[i] = resolved;
                entries.add(new ArtistSectionSorter.ArtistEntry(i, state.rawNames[i], resolved));
            }
            ArtistSectionSorter.SortResult result = ArtistSectionSorter.sort(
                    entries,
                    ArtistSectionSorter.createDefaultBucketizer(Locale.getDefault())
            );
            applySortedStateToDataSource(
                    state, matchedSession, result.sortedToNative, result.sections, newDisplayNames, true);
        } else {
            int[] identity = new int[state.itemCount];
            for (int i = 0; i < state.itemCount; i++) {
                identity[i] = i;
            }
            applySortedStateToDataSource(
                    state, matchedSession, identity, state.nativeSectionsSnapshot, state.rawNames.clone(), false);
        }
    }

    private void applySortedStateToDataSource(
            ArtistSortState state,
            LibraryDetailsSession session,
            int[] newOrder,
            List<ArtistSectionSorter.SectionSpec> newSpecs,
            String[] newDisplayNames,
            boolean sortingEnabled
    ) {
        Vector<Object> newSections = buildLkbiVector(newSpecs);
        if (newSections == null || newSections.isEmpty()) {
            return;
        }
        state.resolvedDisplayNames = newDisplayNames;
        state.sortedToNative = newOrder;
        state.sectionSpecs = newSpecs;
        state.sectionsVector = newSections;
        state.sortingEnabled = sortingEnabled;

        Object ds = state.dataSourceRef != null ? state.dataSourceRef.get() : null;
        if (ds != null) {
            resolveSectionedDataSourceMeta(ds, newSections, state.itemCount);
            try {
                if (r9bHeaderMapField != null) {
                    Object mapObj = r9bHeaderMapField.get(ds);
                    if (mapObj instanceof Map<?, ?>) {
                        ((Map<?, ?>) mapObj).clear();
                    }
                }
                if (r9bBuildSectionHeadersMethod != null) {
                    Object builtPositions = r9bBuildSectionHeadersMethod.invoke(ds, newSections);
                    if (builtPositions instanceof List<?> && r9bHeaderPositionsField != null) {
                        r9bHeaderPositionsField.set(ds, builtPositions);
                    }
                }
                if (r9bSectionCountField != null) {
                    r9bSectionCountField.setInt(ds, newSections.size());
                }
                Field[] lruFields = r9bLruCacheFields;
                Method[] lruClears = r9bLruClearMethods;
                if (lruFields != null && lruClears != null) {
                    for (int i = 0; i < lruFields.length && i < lruClears.length; i++) {
                        Object cache = lruFields[i].get(ds);
                        if (cache != null) {
                            invokeSafe(lruClears[i], cache);
                        }
                    }
                }
            } catch (Throwable err) {
                context.log("artist sort update dataSource error", err);
            }
        }

        if (session != null && !session.destroyed) {
            Object fragment = session.fragmentRef.get();
            if (fragment != null && libFragFastScrollerField != null && fastScrollerSetSectionsDataMethod != null) {
                Object scroller = AmppReflect.getFieldFast(libFragFastScrollerField, fragment);
                if (scroller != null) {
                    invokeSafe(fastScrollerSetSectionsDataMethod, scroller, new Vector<>(newSections));
                }
            }
            fallbackNotifyLibraryFragment(session, session.recyclerViewRef.get());
        }
    }

    static String normalizedArtistNameKey(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static int invokeInt(Method m, Object target, int fallback) {
        Object res = invokeSafe(m, target);
        return res instanceof Integer ? ((Integer) res).intValue() : fallback;
    }

    // -------------------------------------------------------------------------
    // 5. Apple Music 7.1.0-1635 Library Search Reverse Lookup
    // -------------------------------------------------------------------------

    private void installLibrarySearchHooks(ClassLoader hostLoader) {
        Class<?> svNativeCls = AmppReflect.loadClassOrNull(hostLoader, CLS_SV_MEDIA_LIBRARY_NATIVE);
        Class<?> vecCls = AmppReflect.loadClassOrNull(hostLoader, CLS_SV_QUERY_RESULTS_VECTOR);
        Class<?> companionCls = AmppReflect.loadClassOrNull(hostLoader, CLS_SEARCH_SESSION_COMPANION);
        Class<?> respCls = AmppReflect.loadClassOrNull(hostLoader, CLS_SEARCH_RESULTS_RESPONSE);
        Class<?> sectionCls = AmppReflect.loadClassOrNull(hostLoader, CLS_SEARCH_SECTION_RESULT);

        if (svNativeCls == null || vecCls == null || companionCls == null || respCls == null || sectionCls == null) {
            context.log(
                    "library search targets missing: sv=" + (svNativeCls != null)
                            + ", vec=" + (vecCls != null)
                            + ", comp=" + (companionCls != null)
                            + ", resp=" + (respCls != null)
                            + ", sec=" + (sectionCls != null),
                    null
            );
            return;
        }

        Method searchPatternM = AmppReflect.findMethod(svNativeCls, "searchForPattern", 3);
        Method vecSizeM = AmppReflect.findMethodInHierarchy(vecCls, "size", 0);
        Method vecClearM = AmppReflect.findMethodInHierarchy(vecCls, "clear", 0);
        Method vecDeallocM = AmppReflect.findMethodInHierarchy(vecCls, "deallocate", 0);
        Method transformM = AmppReflect.findMethod(companionCls, "transformSearchResultsToMediaApi", 1);

        if (searchPatternM == null || vecSizeM == null || transformM == null) {
            context.log("library search methods missing", null);
            return;
        }

        Class<?> holderCls = transformM.getParameterTypes()[0];
        Field patternF = null;
        Field vectorF = null;
        for (Field f : holderCls.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            if (patternF == null && f.getType() == String.class) {
                f.setAccessible(true);
                patternF = f;
            } else if (vectorF == null && vecCls.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                vectorF = f;
            }
        }

        Method secGetDataM = AmppReflect.findMethodInHierarchy(sectionCls, "getData", 0);
        Method secSetDataM = AmppReflect.findMethodInHierarchy(sectionCls, "setData", 1);
        java.lang.reflect.Constructor<?> secCtor = null;
        try {
            secCtor = sectionCls.getDeclaredConstructor();
            secCtor.setAccessible(true);
        } catch (Throwable ignored) {
        }

        String[] sectionSpecs = new String[]{
                "getTop", "setTop",
                "getArtist", "setArtist",
                "getAlbum", "setAlbum",
                "getSong", "setSong",
                "getMusic_video", "setMusic_video",
                "getPlaylist", "setPlaylist",
                "getComposer", "setComposer",
                "getGenre", "setGenre",
                "getEpisode", "setEpisode",
                "getTv_movies", "setTv_movies"
        };
        List<SectionAccessor> accessors = new ArrayList<>();
        for (int i = 0; i < sectionSpecs.length; i += 2) {
            Method g = AmppReflect.findMethodInHierarchy(respCls, sectionSpecs[i], 0);
            Method s = AmppReflect.findMethodInHierarchy(respCls, sectionSpecs[i + 1], 1);
            if (g != null && s != null) {
                accessors.add(new SectionAccessor(sectionSpecs[i], g, s));
            }
        }

        if (patternF == null || vectorF == null || secGetDataM == null || secSetDataM == null || accessors.isEmpty()) {
            context.log("library search field/section resolution incomplete", null);
            return;
        }

        this.svSearchForPatternMethod = searchPatternM;
        this.svVectorSizeMethod = vecSizeM;
        this.svVectorClearMethod = vecClearM;
        this.svVectorDeallocateMethod = vecDeallocM;
        this.searchTransformMethod = transformM;
        this.searchHolderPatternField = patternF;
        this.searchHolderVectorField = vectorF;
        this.sectionGetDataMethod = secGetDataM;
        this.sectionSetDataMethod = secSetDataM;
        this.sectionDefaultCtor = secCtor;
        this.searchSectionAccessors = accessors.toArray(new SectionAccessor[0]);

        if (registerObserve(searchPatternM, new PluginObserver() {
            @Override
            public void after(PluginObservation call) {
                if (Boolean.TRUE.equals(inExtraLibrarySearch.get())) {
                    return;
                }
                try {
                    if (call.getThrowable() != null || !configRef.get().optimizeLibrarySearch) {
                        return;
                    }
                    Object primaryVec = call.getResult();
                    Object nativeLib = call.getReceiver();
                    Object[] args = call.getArguments();
                    if (primaryVec == null || nativeLib == null || args == null || args.length < 3) {
                        return;
                    }
                    String pattern = args[0] instanceof String ? (String) args[0] : null;
                    if (!LibrarySearchIndex.isEligibleQuery(pattern)) {
                        return;
                    }
                    BridgeHandles handles = bridgeHandles;
                    List<LibrarySearchIndex.LiveCandidate> liveCandidates =
                            collectLiveSearchCandidates(handles, configRef.get());
                    LibrarySearchIndex.QueryPlan plan =
                            searchIndex.buildQueryPlan(pattern, MAX_EXTRA_SEARCH_TERMS, liveCandidates);
                    if (plan.altPatterns.isEmpty()) {
                        return;
                    }

                    List<Object> extraVectors = new ArrayList<>(plan.altPatterns.size());
                    inExtraLibrarySearch.set(Boolean.TRUE);
                    try {
                        for (String altPattern : plan.altPatterns) {
                            Object extraVec = invokeSafe(
                                    svSearchForPatternMethod,
                                    nativeLib,
                                    altPattern,
                                    args[1],
                                    args[2]
                            );
                            if (extraVec == null) {
                                continue;
                            }
                            if (getNativeVectorSize(extraVec) > 0L) {
                                extraVectors.add(extraVec);
                            } else {
                                releaseNativeVector(extraVec);
                            }
                        }
                    } finally {
                        inExtraLibrarySearch.remove();
                    }

                    if (!extraVectors.isEmpty()) {
                        putPendingExtraSearch(primaryVec, new PendingExtraSearch(
                                System.currentTimeMillis(),
                                plan,
                                extraVectors
                        ));
                    }
                } catch (Throwable err) {
                    context.log("searchForPattern observe error", err);
                }
            }
        })) {
            searchHookCount++;
        }

        if (registerObserve(transformM, new PluginObserver() {
            @Override
            public void after(PluginObservation call) {
                if (Boolean.TRUE.equals(inExtraTransform.get())) {
                    return;
                }
                PendingExtraSearch pending = null;
                try {
                    if (call.getThrowable() != null) {
                        return;
                    }
                    Object companion = call.getReceiver();
                    Object primaryResp = call.getResult();
                    Object[] args = call.getArguments();
                    Object holder = (args != null && args.length > 0) ? args[0] : null;
                    if (companion == null || primaryResp == null || holder == null) {
                        return;
                    }
                    Object primaryVec = AmppReflect.getFieldFast(searchHolderVectorField, holder);
                    pending = removePendingExtraSearch(primaryVec);

                    BridgeHandles handles = bridgeHandles;
                    ScopeConfig cfg = configRef.get();
                    if (handles != null) {
                        indexSearchResultsResponse(primaryResp, handles, cfg);
                    }

                    if (pending == null || pending.extraVectors.isEmpty() || !cfg.optimizeLibrarySearch) {
                        return;
                    }

                    String savedPattern = AmppReflect.getStringFieldFast(searchHolderPatternField, holder);
                    List<Object> extraResponses = new ArrayList<>(pending.extraVectors.size());
                    inExtraTransform.set(Boolean.TRUE);
                    try {
                        for (int i = 0; i < pending.extraVectors.size(); i++) {
                            Object extraVec = pending.extraVectors.get(i);
                            pending.extraVectors.set(i, null);
                            if (extraVec == null) {
                                continue;
                            }
                            try {
                                searchHolderVectorField.set(holder, extraVec);
                                Object extraResp = invokeSafe(searchTransformMethod, companion, holder);
                                if (extraResp != null) {
                                    extraResponses.add(extraResp);
                                }
                            } finally {
                                searchHolderVectorField.set(holder, primaryVec);
                                releaseNativeVector(extraVec);
                            }
                        }
                    } finally {
                        inExtraTransform.remove();
                        if (savedPattern != null) {
                            try {
                                searchHolderPatternField.set(holder, savedPattern);
                            } catch (Throwable ignored) {
                            }
                        }
                    }

                    for (Object extraResp : extraResponses) {
                        if (handles != null) {
                            indexSearchResultsResponse(extraResp, handles, cfg);
                        }
                    }
                    int mergedCount = mergeSearchResponses(primaryResp, extraResponses, pending.plan, handles);
                    if (mergedCount > 0) {
                        searchHitCount.addAndGet(mergedCount);
                    }
                } catch (Throwable err) {
                    context.log("transformSearchResultsToMediaApi observe error", err);
                } finally {
                    if (pending != null) {
                        releasePendingExtraSearch(pending);
                    }
                }
            }
        })) {
            searchHookCount++;
        }
    }

    private String invokeString(Method method, Object target) {
        if (method == null || target == null) {
            return null;
        }
        Object res = invokeSafe(method, target);
        return res instanceof String ? (String) res : null;
    }

    private void recordAliasInSearchIndex(
            String mediaId,
            String rawTitle,
            String rawArtist,
            String rawAlbum,
            Object alias
    ) {
        if (mediaId == null || alias == null) {
            return;
        }
        String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
        searchIndex.record(mediaId, rawTitle, rawArtist, rawAlbum, aliasTitle, aliasArtist, aliasAlbum);
    }

    private String[] captureLibraryItemRawMeta(BridgeHandles handles, Object item, String mediaId) {
        String[] accountRaw = handles != null ? handles.accountMetadata(mediaId) : null;
        String rawTitle = (accountRaw != null && !isBlank(accountRaw[0]))
                ? accountRaw[0]
                : invokeString(itemGetTitleMethod, item);
        String rawArtist = (accountRaw != null && accountRaw.length > 1 && !isBlank(accountRaw[1]))
                ? accountRaw[1]
                : invokeString(itemGetArtistNameMethod, item);
        String rawAlbum = invokeString(itemGetCollectionNameMethod, item);
        if (isBlank(rawTitle) && isBlank(rawArtist) && isBlank(rawAlbum)) {
            return null;
        }
        return new String[]{rawTitle, rawArtist, rawAlbum};
    }

    private void seedSearchIndexFromBridgeAsync(final BridgeHandles handles, final ScopeConfig cfg) {
        if (handles == null) {
            return;
        }
        searchIndex.runBackground(() -> {
            Set<String> seededIds = new LinkedHashSet<>();
            if (handles.storeOriginalMetadataMap != null) {
                for (Map.Entry<?, ?> entry : handles.storeOriginalMetadataMap.entrySet()) {
                    if (!(entry.getKey() instanceof String) || entry.getValue() == null) {
                        continue;
                    }
                    String mediaId = (String) entry.getKey();
                    Object alias = entry.getValue();
                    if (!isAliasObjectAllowedFast(cfg, alias)) {
                        continue;
                    }
                    String[] accountRaw = handles.accountMetadata(mediaId);
                    if (accountRaw == null) {
                        continue;
                    }
                    String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
                    String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
                    String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
                    if (isBlank(aliasArtist) && handles.storeOriginalArtistMap != null) {
                        Object artistAlias = handles.storeOriginalArtistMap.get(mediaId);
                        if (artistAlias != null && isAliasObjectAllowedFast(cfg, artistAlias)) {
                            aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, artistAlias);
                        }
                    }
                    searchIndex.record(mediaId, accountRaw[0], accountRaw[1], null, aliasTitle, aliasArtist, aliasAlbum);
                    seededIds.add(mediaId);
                }
            }
            if (handles.storeOriginalArtistMap != null) {
                for (Map.Entry<?, ?> entry : handles.storeOriginalArtistMap.entrySet()) {
                    if (!(entry.getKey() instanceof String) || entry.getValue() == null) {
                        continue;
                    }
                    String mediaId = (String) entry.getKey();
                    if (seededIds.contains(mediaId)) {
                        continue;
                    }
                    Object artistAlias = entry.getValue();
                    if (!isAliasObjectAllowedFast(cfg, artistAlias)) {
                        continue;
                    }
                    String[] accountRaw = handles.accountMetadata(mediaId);
                    if (accountRaw == null) {
                        continue;
                    }
                    String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, artistAlias);
                    searchIndex.record(mediaId, accountRaw[0], accountRaw[1], null, null, aliasArtist, null);
                }
            }
        });
    }

    private List<LibrarySearchIndex.LiveCandidate> collectLiveSearchCandidates(BridgeHandles handles, ScopeConfig cfg) {
        if (handles == null) {
            return Collections.emptyList();
        }
        List<LibrarySearchIndex.LiveCandidate> out = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();

        if (handles.storeOriginalMetadataMap != null) {
            for (Map.Entry<?, ?> entry : handles.storeOriginalMetadataMap.entrySet()) {
                if (!(entry.getKey() instanceof String) || entry.getValue() == null) {
                    continue;
                }
                String mediaId = (String) entry.getKey();
                Object alias = entry.getValue();
                if (!isAliasObjectAllowedFast(cfg, alias)) {
                    continue;
                }
                String[] raw = handles.accountMetadata(mediaId);
                String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
                String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
                String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
                if (isBlank(aliasArtist) && handles.storeOriginalArtistMap != null) {
                    Object artAlias = handles.storeOriginalArtistMap.get(mediaId);
                    if (artAlias != null && isAliasObjectAllowedFast(cfg, artAlias)) {
                        aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, artAlias);
                    }
                }
                out.add(new LibrarySearchIndex.LiveCandidate(
                        mediaId,
                        raw != null ? raw[0] : "",
                        raw != null ? raw[1] : "",
                        "",
                        aliasTitle,
                        aliasArtist,
                        aliasAlbum,
                        raw == null
                ));
                seenIds.add(mediaId);
            }
        }

        if (handles.storeOriginalArtistMap != null) {
            for (Map.Entry<?, ?> entry : handles.storeOriginalArtistMap.entrySet()) {
                if (!(entry.getKey() instanceof String) || entry.getValue() == null) {
                    continue;
                }
                String mediaId = (String) entry.getKey();
                if (seenIds.contains(mediaId)) {
                    continue;
                }
                Object artAlias = entry.getValue();
                if (!isAliasObjectAllowedFast(cfg, artAlias)) {
                    continue;
                }
                String[] raw = handles.accountMetadata(mediaId);
                if (raw == null) {
                    continue;
                }
                out.add(new LibrarySearchIndex.LiveCandidate(
                        mediaId,
                        raw[0],
                        raw[1],
                        "",
                        "",
                        AmppReflect.getStringFieldFast(aliasArtistField, artAlias),
                        "",
                        false
                ));
                seenIds.add(mediaId);
            }
        }

        if (handles.originalCacheMemoryMap != null) {
            List<Map.Entry<String, Object>> snapshot = new ArrayList<>();
            synchronized (handles.originalCacheMemoryMap) {
                for (Map.Entry<?, ?> entry : handles.originalCacheMemoryMap.entrySet()) {
                    if (entry.getKey() instanceof String && entry.getValue() != null) {
                        snapshot.add(new java.util.AbstractMap.SimpleImmutableEntry<>(
                                (String) entry.getKey(),
                                entry.getValue()
                        ));
                    }
                }
            }
            for (Map.Entry<String, Object> entry : snapshot) {
                String mediaId = extractMediaIdFromCacheKey(entry.getKey());
                if (mediaId == null || seenIds.contains(mediaId) || searchIndex.get(mediaId) != null) {
                    continue;
                }
                Object alias = entry.getValue();
                if (!isAliasObjectAllowedFast(cfg, alias)) {
                    continue;
                }
                String[] raw = handles.accountMetadata(mediaId);
                out.add(new LibrarySearchIndex.LiveCandidate(
                        mediaId,
                        raw != null ? raw[0] : "",
                        raw != null ? raw[1] : "",
                        "",
                        AmppReflect.getStringFieldFast(aliasTitleField, alias),
                        AmppReflect.getStringFieldFast(aliasArtistField, alias),
                        AmppReflect.getStringFieldFast(aliasAlbumField, alias),
                        raw == null
                ));
                seenIds.add(mediaId);
            }
        }

        return out;
    }

    private static String extractMediaIdFromCacheKey(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        int lastColon = key.lastIndexOf(':');
        String tail = lastColon >= 0 ? key.substring(lastColon + 1) : key;
        return isDigits(tail) ? tail.trim() : null;
    }

    private long getNativeVectorSize(Object vec) {
        Object res = invokeSafe(svVectorSizeMethod, vec);
        return res instanceof Number ? ((Number) res).longValue() : 0L;
    }

    private void releaseNativeVector(Object vec) {
        if (vec == null) {
            return;
        }
        if (svVectorClearMethod != null) {
            invokeSafe(svVectorClearMethod, vec);
        }
        if (svVectorDeallocateMethod != null) {
            invokeSafe(svVectorDeallocateMethod, vec);
        }
    }

    private void putPendingExtraSearch(Object primaryVec, PendingExtraSearch pending) {
        if (primaryVec == null || pending == null) {
            return;
        }
        List<PendingExtraSearch> toRelease = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (pendingSearchLock) {
            Iterator<Map.Entry<IdentityKey, PendingExtraSearch>> it = pendingExtraSearches.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<IdentityKey, PendingExtraSearch> entry = it.next();
                if (now - entry.getValue().createdAtMs > PENDING_EXTRA_SEARCH_TTL_MS) {
                    toRelease.add(entry.getValue());
                    it.remove();
                }
            }
            while (pendingExtraSearches.size() >= MAX_PENDING_EXTRA_SEARCHES) {
                Iterator<Map.Entry<IdentityKey, PendingExtraSearch>> oldestIt = pendingExtraSearches.entrySet().iterator();
                if (!oldestIt.hasNext()) {
                    break;
                }
                toRelease.add(oldestIt.next().getValue());
                oldestIt.remove();
            }
            PendingExtraSearch prev = pendingExtraSearches.put(new IdentityKey(primaryVec), pending);
            if (prev != null) {
                toRelease.add(prev);
            }
        }
        for (PendingExtraSearch old : toRelease) {
            releasePendingExtraSearch(old);
        }
    }

    private PendingExtraSearch removePendingExtraSearch(Object primaryVec) {
        if (primaryVec == null) {
            return null;
        }
        synchronized (pendingSearchLock) {
            return pendingExtraSearches.remove(new IdentityKey(primaryVec));
        }
    }

    private void releaseAllPendingSearches() {
        List<PendingExtraSearch> drained;
        synchronized (pendingSearchLock) {
            if (pendingExtraSearches.isEmpty()) {
                return;
            }
            drained = new ArrayList<>(pendingExtraSearches.values());
            pendingExtraSearches.clear();
        }
        for (PendingExtraSearch item : drained) {
            releasePendingExtraSearch(item);
        }
    }

    private void releasePendingExtraSearch(PendingExtraSearch pending) {
        if (pending == null || pending.extraVectors == null) {
            return;
        }
        for (int i = 0; i < pending.extraVectors.size(); i++) {
            Object vec = pending.extraVectors.get(i);
            pending.extraVectors.set(i, null);
            releaseNativeVector(vec);
        }
    }

    private void indexSearchResultsResponse(Object resp, BridgeHandles handles, ScopeConfig cfg) {
        if (resp == null || searchSectionAccessors == null || sectionGetDataMethod == null) {
            return;
        }
        for (SectionAccessor accessor : searchSectionAccessors) {
            Object section = invokeSafe(accessor.getter, resp);
            if (section == null) {
                continue;
            }
            Object listObj = invokeSafe(sectionGetDataMethod, section);
            if (!(listObj instanceof List<?>)) {
                continue;
            }
            for (Object entity : (List<?>) listObj) {
                if (entity == null) {
                    continue;
                }
                String mediaId = resolveEntityMediaId(handles, entity);
                if (mediaId == null) {
                    continue;
                }
                Object eff = handles.effectiveAlias(mediaId);
                if (eff == null || !isAliasObjectAllowedFast(cfg, eff)) {
                    continue;
                }
                Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
                String[] snap = handles.attributeSnapshot(attrs);
                String rawName = snap != null && !isBlank(snap[0])
                        ? snap[0]
                        : invokeString(attributesGetNameMethod, attrs);
                String rawArtist = snap != null && !isBlank(snap[1])
                        ? snap[1]
                        : invokeString(attributesGetArtistNameMethod, attrs);
                String rawAlbum = snap != null && !isBlank(snap[2])
                        ? snap[2]
                        : invokeString(attributesGetAlbumNameMethod, attrs);
                String entityType = invokeString(mediaEntityGetTypeMethod, entity);
                boolean isAlbumEntity = entityType != null && entityType.toLowerCase(Locale.ROOT).contains("album");
                boolean isArtistEntity = entityType != null && entityType.toLowerCase(Locale.ROOT).contains("artist");
                if (isArtistEntity) {
                    searchIndex.record(
                            mediaId,
                            null,
                            rawName,
                            null,
                            null,
                            AmppReflect.getStringFieldFast(aliasArtistField, eff),
                            null
                    );
                } else if (isAlbumEntity) {
                    recordAliasInSearchIndex(mediaId, rawName, rawArtist, rawName, eff);
                } else {
                    recordAliasInSearchIndex(mediaId, rawName, rawArtist, rawAlbum, eff);
                }
            }
        }
    }

    private int mergeSearchResponses(
            Object primaryResp,
            List<Object> extraResponses,
            LibrarySearchIndex.QueryPlan plan,
            BridgeHandles handles
    ) {
        if (primaryResp == null || extraResponses == null || extraResponses.isEmpty() || searchSectionAccessors == null) {
            return 0;
        }
        int totalMerged = 0;
        SectionAccessor topAccessor = null;
        List<Object> fallbackTopCandidates = new ArrayList<>();

        for (SectionAccessor accessor : searchSectionAccessors) {
            if ("getTop".equals(accessor.name)) {
                topAccessor = accessor;
            }
            Object primarySection = invokeSafe(accessor.getter, primaryResp);
            List<Object> primaryList = null;
            if (primarySection != null) {
                Object rawList = invokeSafe(sectionGetDataMethod, primarySection);
                if (rawList instanceof List<?>) {
                    @SuppressWarnings("unchecked")
                    List<Object> cast = (List<Object>) rawList;
                    primaryList = cast;
                }
            }

            Set<String> seenKeys = new LinkedHashSet<>();
            List<Object> mergedList = new ArrayList<>();
            if (primaryList != null) {
                for (Object item : primaryList) {
                    if (item == null) {
                        continue;
                    }
                    String key = buildEntityDedupKey(item, handles);
                    if (seenKeys.add(key)) {
                        mergedList.add(item);
                    }
                }
            }

            int addedInSection = 0;
            for (Object extraResp : extraResponses) {
                Object extraSection = invokeSafe(accessor.getter, extraResp);
                if (extraSection == null) {
                    continue;
                }
                Object extraRawList = invokeSafe(sectionGetDataMethod, extraSection);
                if (!(extraRawList instanceof List<?>)) {
                    continue;
                }
                for (Object item : (List<?>) extraRawList) {
                    if (item == null) {
                        continue;
                    }
                    if (!shouldIncludeMergedEntity(item, plan, handles)) {
                        continue;
                    }
                    String key = buildEntityDedupKey(item, handles);
                    if (seenKeys.add(key)) {
                        mergedList.add(item);
                        addedInSection++;
                        if (!"getTop".equals(accessor.name)
                                && ("getArtist".equals(accessor.name)
                                    || "getAlbum".equals(accessor.name)
                                    || "getSong".equals(accessor.name)
                                    || "getMusic_video".equals(accessor.name)
                                    || "getPlaylist".equals(accessor.name))) {
                            fallbackTopCandidates.add(item);
                        }
                    }
                }
            }

            if (addedInSection > 0) {
                totalMerged += addedInSection;
                if (primarySection == null && sectionDefaultCtor != null) {
                    try {
                        primarySection = sectionDefaultCtor.newInstance();
                        invokeSafe(accessor.setter, primaryResp, primarySection);
                    } catch (Throwable ignored) {
                        primarySection = null;
                    }
                }
                if (primarySection != null) {
                    invokeSafe(sectionSetDataMethod, primarySection, mergedList);
                }
            }
        }

        if (totalMerged > 0 && topAccessor != null && !fallbackTopCandidates.isEmpty()) {
            Object topSection = invokeSafe(topAccessor.getter, primaryResp);
            Object topListObj = topSection != null ? invokeSafe(sectionGetDataMethod, topSection) : null;
            boolean topEmpty = !(topListObj instanceof List<?>) || ((List<?>) topListObj).isEmpty();
            if (topEmpty) {
                List<Object> topItems = new ArrayList<>(6);
                Set<String> topKeys = new LinkedHashSet<>();
                for (Object candidate : fallbackTopCandidates) {
                    if (topItems.size() >= 6) {
                        break;
                    }
                    String key = buildEntityDedupKey(candidate, handles);
                    if (topKeys.add(key)) {
                        topItems.add(candidate);
                    }
                }
                if (!topItems.isEmpty()) {
                    if (topSection == null && sectionDefaultCtor != null) {
                        try {
                            topSection = sectionDefaultCtor.newInstance();
                            invokeSafe(topAccessor.setter, primaryResp, topSection);
                        } catch (Throwable ignored) {
                            topSection = null;
                        }
                    }
                    if (topSection != null) {
                        invokeSafe(sectionSetDataMethod, topSection, topItems);
                    }
                }
            }
        }
        return totalMerged;
    }

    private boolean shouldIncludeMergedEntity(
            Object entity,
            LibrarySearchIndex.QueryPlan plan,
            BridgeHandles handles
    ) {
        if (plan == null || plan.normalizedQuery.isEmpty()) {
            return true;
        }
        String mediaId = handles != null ? resolveEntityMediaId(handles, entity) : null;
        if (mediaId != null && plan.matchedMediaIds.contains(mediaId)) {
            return true;
        }
        if (handles != null && mediaId != null) {
            Object eff = handles.effectiveAlias(mediaId);
            if (eff != null) {
                String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, eff);
                String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, eff);
                String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, eff);
                if (LibrarySearchIndex.matchesQuery(aliasTitle, plan.normalizedQuery)
                        || LibrarySearchIndex.matchesQuery(aliasArtist, plan.normalizedQuery)
                        || LibrarySearchIndex.matchesQuery(aliasAlbum, plan.normalizedQuery)) {
                    return true;
                }
            }
        }
        if (mediaId != null) {
            LibrarySearchIndex.Entry indexed = searchIndex.get(mediaId);
            if (indexed != null) {
                if (LibrarySearchIndex.matchesQuery(indexed.aliasTitle, plan.normalizedQuery)
                        || LibrarySearchIndex.matchesQuery(indexed.aliasArtist, plan.normalizedQuery)
                        || LibrarySearchIndex.matchesQuery(indexed.aliasAlbum, plan.normalizedQuery)) {
                    return true;
                }
            }
        }

        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        String[] snap = handles != null ? handles.attributeSnapshot(attrs) : null;
        String rawName = snap != null && !isBlank(snap[0]) ? snap[0] : invokeString(attributesGetNameMethod, attrs);
        String rawArtist = snap != null && !isBlank(snap[1]) ? snap[1] : invokeString(attributesGetArtistNameMethod, attrs);
        String rawAlbum = snap != null && !isBlank(snap[2]) ? snap[2] : invokeString(attributesGetAlbumNameMethod, attrs);

        if (LibrarySearchIndex.matchesQuery(rawName, plan.normalizedQuery)
                || LibrarySearchIndex.matchesQuery(rawArtist, plan.normalizedQuery)
                || LibrarySearchIndex.matchesQuery(rawAlbum, plan.normalizedQuery)) {
            return true;
        }
        String normName = LibrarySearchIndex.normalizeSearchText(rawName);
        String normArtist = LibrarySearchIndex.normalizeSearchText(rawArtist);
        String normAlbum = LibrarySearchIndex.normalizeSearchText(rawAlbum);
        if (!normName.isEmpty() && (plan.matchedRawTitles.contains(normName) || plan.matchedRawAlbums.contains(normName) || plan.matchedRawArtists.contains(normName))) {
            return true;
        }
        if (!normArtist.isEmpty() && plan.matchedRawArtists.contains(normArtist)) {
            return true;
        }
        return !normAlbum.isEmpty() && plan.matchedRawAlbums.contains(normAlbum);
    }

    private String buildEntityDedupKey(Object entity, BridgeHandles handles) {
        if (handles != null) {
            String mediaId = resolveEntityMediaId(handles, entity);
            if (mediaId != null) {
                return "id:" + mediaId;
            }
        }
        if (mediaEntityGetPersistentIdMethod != null) {
            Object pidObj = invokeSafe(mediaEntityGetPersistentIdMethod, entity);
            if (pidObj instanceof Long && ((Long) pidObj).longValue() > 0L) {
                return "pid:" + pidObj;
            }
        }
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        String name = invokeString(attributesGetNameMethod, attrs);
        String artist = invokeString(attributesGetArtistNameMethod, attrs);
        String album = invokeString(attributesGetAlbumNameMethod, attrs);
        String type = invokeString(mediaEntityGetTypeMethod, entity);
        return "raw:" + (type == null ? "" : type) + "|" + (name == null ? "" : name) + "|" + (artist == null ? "" : artist) + "|" + (album == null ? "" : album);
    }

    private static final class SectionAccessor {
        final String name;
        final Method getter;
        final Method setter;

        SectionAccessor(String name, Method getter, Method setter) {
            this.name = name;
            this.getter = getter;
            this.setter = setter;
        }
    }

    private static final class PendingExtraSearch {
        final long createdAtMs;
        final LibrarySearchIndex.QueryPlan plan;
        final List<Object> extraVectors;

        PendingExtraSearch(long createdAtMs, LibrarySearchIndex.QueryPlan plan, List<Object> extraVectors) {
            this.createdAtMs = createdAtMs;
            this.plan = plan;
            this.extraVectors = extraVectors;
        }
    }

    private static final class IdentityKey {
        final Object obj;

        IdentityKey(Object obj) {
            this.obj = obj;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof IdentityKey && ((IdentityKey) other).obj == obj;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(obj);
        }
    }

    private static final class BridgeHandles {
        final Object resolutionCoordinator;
        final Object mediaApiMetadataCoordinator;
        final Object librarySurfaceHooks;
        final Object artistSurfaceHooks;
        final Method artistRefreshComposeProfilesMethod;
        final Object surfaceRuntime;
        final Object metadataStore;
        final Object contentItemHooks;
        final Object metadataRegistrationCoordinator;
        final Object metadataApplier;
        final Object dataBindingHooks;
        final Method dataBindingRefreshMethod;
        final Handler mainHandler;

        final Method resScheduleMethod;
        final Method resEnsureOverrideMethod;
        final Method resEffectiveAliasMethod;
        final Method resShouldRequestOverrideMethod;
        final Method resRememberLangMethod;
        final Method resResolveOriginalEntityMethod;
        final Method mediaEntityCatalogIdMethod;
        final Method mediaRegisterLibraryEntityMethod;
        final Method libEnrichEntitiesMethod;
        final Method libApplyAliasMethod;
        final Method libRefreshComposeStatesMethod;
        final Method libEntityMediaIdMethod;
        final Method libAttrBindingMediaIdMethod;
        final Method surfaceMarkVisibleMethod;
        final Method storeHasOriginalMethod;
        final Method storeOriginalMetadataMethod;
        final Method storeRememberOriginalMetadataMethod;
        final Method storeMergeLookupIdsMethod;
        final Method storeIsOriginalResolvedMethod;
        final Method storeResetOriginalResolutionStateMethod;
        final Method storeMarkCatalogContentMethod;
        final Method storeAssociatedArtistIdsMethod;
        final Method contentItemMediaIdMethod;
        final Method regRegisterPlaybackItemMethod;
        final Method applierApplyPlaybackItemMethod;

        final ConcurrentHashMap<?, ?> storeOriginalMetadataMap;
        final ConcurrentHashMap<?, ?> storeOriginalArtistMap;
        final ConcurrentHashMap<?, ?> storeSharedOriginalArtistMap;
        final ConcurrentHashMap<?, ?> storeOriginalLanguageMap;
        final ConcurrentHashMap<?, ?> storeAccountMetadataMap;
        final Object persistentOriginalCache;
        final Method originalCacheCachedMethod;
        final Method originalCachePutMethod;
        final Method originalCacheRemoveMethod;
        final Map<?, ?> originalCacheMemoryMap;
        final Constructor<?> aliasCtor;
        final Constructor<?> accountMetaCtor;
        final Field accountTitleField;
        final Field accountArtistField;
        final Object attributeSnapshotsInstance;
        final Method attributeSnapshotsGetMethod;
        final Field snapshotNameField;
        final Field snapshotArtistField;
        final Field snapshotAlbumField;

        final Object catalogResolver;
        final Method catalogCachedArtistRegionMethod;
        final Method catalogCachedOriginalEntityMethod;
        final Method resResolveCachedOriginalEntityMethod;
        final Object priorityActivePage;
        final Object priorityVisible;
        final Object modeOriginalFirst;
        final Object kindSong;
        final Object kindAlbum;
        final Object kindArtist;
        final Object localizedEntitySong;
        final Object localizedEntityAlbum;
        final Object localizedEntityArtist;

        private BridgeHandles(
                Object resolutionCoordinator,
                Object mediaApiMetadataCoordinator,
                Object librarySurfaceHooks,
                Object artistSurfaceHooks,
                Method artistRefreshComposeProfilesMethod,
                Object surfaceRuntime,
                Object metadataStore,
                Object contentItemHooks,
                Object metadataRegistrationCoordinator,
                Object metadataApplier,
                Object dataBindingHooks,
                Method dataBindingRefreshMethod,
                Handler mainHandler,
                Method resScheduleMethod,
                Method resEnsureOverrideMethod,
                Method resEffectiveAliasMethod,
                Method resShouldRequestOverrideMethod,
                Method resRememberLangMethod,
                Method resResolveOriginalEntityMethod,
                Method mediaEntityCatalogIdMethod,
                Method mediaRegisterLibraryEntityMethod,
                Method libEnrichEntitiesMethod,
                Method libApplyAliasMethod,
                Method libRefreshComposeStatesMethod,
                Method libEntityMediaIdMethod,
                Method libAttrBindingMediaIdMethod,
                Method surfaceMarkVisibleMethod,
                Method storeHasOriginalMethod,
                Method storeOriginalMetadataMethod,
                Method storeRememberOriginalMetadataMethod,
                Method storeMergeLookupIdsMethod,
                Method storeIsOriginalResolvedMethod,
                Method storeResetOriginalResolutionStateMethod,
                Method storeMarkCatalogContentMethod,
                Method storeAssociatedArtistIdsMethod,
                Method contentItemMediaIdMethod,
                Method regRegisterPlaybackItemMethod,
                Method applierApplyPlaybackItemMethod,
                ConcurrentHashMap<?, ?> storeOriginalMetadataMap,
                ConcurrentHashMap<?, ?> storeOriginalArtistMap,
                ConcurrentHashMap<?, ?> storeSharedOriginalArtistMap,
                ConcurrentHashMap<?, ?> storeOriginalLanguageMap,
                ConcurrentHashMap<?, ?> storeAccountMetadataMap,
                Object persistentOriginalCache,
                Method originalCacheCachedMethod,
                Method originalCachePutMethod,
                Method originalCacheRemoveMethod,
                Map<?, ?> originalCacheMemoryMap,
                Constructor<?> aliasCtor,
                Constructor<?> accountMetaCtor,
                Field accountTitleField,
                Field accountArtistField,
                Object attributeSnapshotsInstance,
                Method attributeSnapshotsGetMethod,
                Field snapshotNameField,
                Field snapshotArtistField,
                Field snapshotAlbumField,
                Object catalogResolver,
                Method catalogCachedArtistRegionMethod,
                Method catalogCachedOriginalEntityMethod,
                Method resResolveCachedOriginalEntityMethod,
                Object priorityActivePage,
                Object priorityVisible,
                Object modeOriginalFirst,
                Object kindSong,
                Object kindAlbum,
                Object kindArtist,
                Object localizedEntitySong,
                Object localizedEntityAlbum,
                Object localizedEntityArtist
        ) {
            this.resolutionCoordinator = resolutionCoordinator;
            this.mediaApiMetadataCoordinator = mediaApiMetadataCoordinator;
            this.librarySurfaceHooks = librarySurfaceHooks;
            this.artistSurfaceHooks = artistSurfaceHooks;
            this.artistRefreshComposeProfilesMethod = artistRefreshComposeProfilesMethod;
            this.surfaceRuntime = surfaceRuntime;
            this.metadataStore = metadataStore;
            this.contentItemHooks = contentItemHooks;
            this.metadataRegistrationCoordinator = metadataRegistrationCoordinator;
            this.metadataApplier = metadataApplier;
            this.dataBindingHooks = dataBindingHooks;
            this.dataBindingRefreshMethod = dataBindingRefreshMethod;
            this.mainHandler = mainHandler;
            this.resScheduleMethod = resScheduleMethod;
            this.resEnsureOverrideMethod = resEnsureOverrideMethod;
            this.resEffectiveAliasMethod = resEffectiveAliasMethod;
            this.resShouldRequestOverrideMethod = resShouldRequestOverrideMethod;
            this.resRememberLangMethod = resRememberLangMethod;
            this.resResolveOriginalEntityMethod = resResolveOriginalEntityMethod;
            this.mediaEntityCatalogIdMethod = mediaEntityCatalogIdMethod;
            this.mediaRegisterLibraryEntityMethod = mediaRegisterLibraryEntityMethod;
            this.libEnrichEntitiesMethod = libEnrichEntitiesMethod;
            this.libApplyAliasMethod = libApplyAliasMethod;
            this.libRefreshComposeStatesMethod = libRefreshComposeStatesMethod;
            this.libEntityMediaIdMethod = libEntityMediaIdMethod;
            this.libAttrBindingMediaIdMethod = libAttrBindingMediaIdMethod;
            this.surfaceMarkVisibleMethod = surfaceMarkVisibleMethod;
            this.storeHasOriginalMethod = storeHasOriginalMethod;
            this.storeOriginalMetadataMethod = storeOriginalMetadataMethod;
            this.storeRememberOriginalMetadataMethod = storeRememberOriginalMetadataMethod;
            this.storeMergeLookupIdsMethod = storeMergeLookupIdsMethod;
            this.storeIsOriginalResolvedMethod = storeIsOriginalResolvedMethod;
            this.storeResetOriginalResolutionStateMethod = storeResetOriginalResolutionStateMethod;
            this.storeMarkCatalogContentMethod = storeMarkCatalogContentMethod;
            this.storeAssociatedArtistIdsMethod = storeAssociatedArtistIdsMethod;
            this.contentItemMediaIdMethod = contentItemMediaIdMethod;
            this.regRegisterPlaybackItemMethod = regRegisterPlaybackItemMethod;
            this.applierApplyPlaybackItemMethod = applierApplyPlaybackItemMethod;
            this.storeOriginalMetadataMap = storeOriginalMetadataMap;
            this.storeOriginalArtistMap = storeOriginalArtistMap;
            this.storeSharedOriginalArtistMap = storeSharedOriginalArtistMap;
            this.storeOriginalLanguageMap = storeOriginalLanguageMap;
            this.storeAccountMetadataMap = storeAccountMetadataMap;
            this.persistentOriginalCache = persistentOriginalCache;
            this.originalCacheCachedMethod = originalCacheCachedMethod;
            this.originalCachePutMethod = originalCachePutMethod;
            this.originalCacheRemoveMethod = originalCacheRemoveMethod;
            this.originalCacheMemoryMap = originalCacheMemoryMap;
            this.aliasCtor = aliasCtor;
            this.accountMetaCtor = accountMetaCtor;
            this.accountTitleField = accountTitleField;
            this.accountArtistField = accountArtistField;
            this.attributeSnapshotsInstance = attributeSnapshotsInstance;
            this.attributeSnapshotsGetMethod = attributeSnapshotsGetMethod;
            this.snapshotNameField = snapshotNameField;
            this.snapshotArtistField = snapshotArtistField;
            this.snapshotAlbumField = snapshotAlbumField;
            this.catalogResolver = catalogResolver;
            this.catalogCachedArtistRegionMethod = catalogCachedArtistRegionMethod;
            this.catalogCachedOriginalEntityMethod = catalogCachedOriginalEntityMethod;
            this.resResolveCachedOriginalEntityMethod = resResolveCachedOriginalEntityMethod;
            this.priorityActivePage = priorityActivePage;
            this.priorityVisible = priorityVisible;
            this.modeOriginalFirst = modeOriginalFirst;
            this.kindSong = kindSong;
            this.kindAlbum = kindAlbum;
            this.kindArtist = kindArtist;
            this.localizedEntitySong = localizedEntitySong;
            this.localizedEntityAlbum = localizedEntityAlbum;
            this.localizedEntityArtist = localizedEntityArtist;
        }

        static BridgeHandles create(Object bridge, PluginContext context) {
            try {
                Class<?> bridgeCls = bridge.getClass();
                ClassLoader amppLoader = bridgeCls.getClassLoader();

                Object resCoord = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "resolutionCoordinator"), bridge);
                Object mediaCoord = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "mediaApiMetadataCoordinator"), bridge);
                Object libHooks = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "librarySurfaceHooks"), bridge);
                Object artistHooks = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "artistSurfaceHooks"), bridge);
                Method artistRefreshComposeM = artistHooks != null
                        ? AmppReflect.findMethodInHierarchy(artistHooks.getClass(), "refreshComposeProfiles", 1)
                        : null;
                Object surfRt = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "surfaceRuntime"), bridge);
                Object store = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "metadataStore"), bridge);
                Object itemHooks = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "contentItemHooks"), bridge);
                Object regCoord = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "metadataRegistrationCoordinator"), bridge);
                Object applier = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "metadataApplier"), bridge);
                Object runtimeObj = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "runtime"), bridge);

                if (resCoord == null || mediaCoord == null || libHooks == null || surfRt == null || store == null) {
                    return null;
                }

                Method contentItemMediaIdM = null;
                if (itemHooks != null) {
                    contentItemMediaIdM = AmppReflect.findMethodInHierarchy(itemHooks.getClass(), "mediaId", 2);
                    if (contentItemMediaIdM == null) {
                        contentItemMediaIdM = AmppReflect.findMethodInHierarchy(itemHooks.getClass(), "mediaId", 1);
                    }
                }
                Method regPlaybackM = regCoord != null
                        ? AmppReflect.findMethodInHierarchy(regCoord.getClass(), "registerPlaybackItem", 4)
                        : null;
                Method applierPlaybackM = applier != null
                        ? AmppReflect.findMethodInHierarchy(applier.getClass(), "applyAliasToPlaybackItem", 3)
                        : null;
                Object dataBindingHooksObj = applier != null
                        ? AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(applier.getClass(), "dataBindingHooks"), applier)
                        : null;
                Method dataBindingRefreshM = dataBindingHooksObj != null
                        ? AmppReflect.findMethodInHierarchy(dataBindingHooksObj.getClass(), "refreshDataBindings", 2)
                        : null;

                Handler handler = null;
                if (runtimeObj != null) {
                    Method getMainHandlerM = AmppReflect.findMethodInHierarchy(
                            runtimeObj.getClass(), "getMainHandler", 0
                    );
                    Object hObj = getMainHandlerM != null ? invokeSafe(getMainHandlerM, runtimeObj) : null;
                    if (!(hObj instanceof Handler)) {
                        hObj = AmppReflect.getFieldFast(
                                AmppReflect.findFieldInHierarchy(runtimeObj.getClass(), "mainHandler"), runtimeObj
                        );
                    }
                    if (hObj instanceof Handler) {
                        handler = (Handler) hObj;
                    }
                }
                if (handler == null) {
                    handler = new Handler(Looper.getMainLooper());
                }

                Class<?> prioCls = AmppReflect.loadClassOrNull(amppLoader, CLS_REQUEST_PRIORITY);
                Class<?> modeCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ORIGINAL_RESOLUTION_MODE);
                Class<?> kindCls = AmppReflect.loadClassOrNull(amppLoader, CLS_LIBRARY_ENTITY_KIND);
                Class<?> entityTypeCls = AmppReflect.loadClassOrNull(amppLoader, CLS_LOCALIZED_ENTITY_TYPE);

                Object resolverObj = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "catalogResolver"), bridge);
                Object persistentOriginalCacheObj = resolverObj != null
                        ? AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(resolverObj.getClass(), "persistentOriginalCache"), resolverObj)
                        : null;
                Method origCacheCachedM = persistentOriginalCacheObj != null
                        ? AmppReflect.findMethodInHierarchy(persistentOriginalCacheObj.getClass(), "cached", 1)
                        : null;
                Method origCachePutM = persistentOriginalCacheObj != null
                        ? AmppReflect.findMethodInHierarchy(persistentOriginalCacheObj.getClass(), "put", 2)
                        : null;
                Method origCacheRemoveM = persistentOriginalCacheObj != null
                        ? AmppReflect.findMethodInHierarchy(persistentOriginalCacheObj.getClass(), "remove", 1)
                        : null;
                Object memCacheObj = persistentOriginalCacheObj != null
                        ? AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(persistentOriginalCacheObj.getClass(), "memoryCache"), persistentOriginalCacheObj)
                        : null;
                Map<?, ?> origCacheMemMap = memCacheObj instanceof Map<?, ?> ? (Map<?, ?>) memCacheObj : null;

                Class<?> aliasCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ALIAS);
                Constructor<?> aliasCtor = null;
                if (aliasCls != null) {
                    try {
                        aliasCtor = aliasCls.getDeclaredConstructor(String.class, String.class, String.class, String.class);
                        aliasCtor.setAccessible(true);
                    } catch (Throwable ignored) {
                    }
                }

                Class<?> accountMetaCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ACCOUNT_METADATA);
                Constructor<?> accCtor = null;
                if (accountMetaCls != null) {
                    try {
                        accCtor = accountMetaCls.getDeclaredConstructor(String.class, String.class);
                        accCtor.setAccessible(true);
                    } catch (Throwable ignored) {
                    }
                }
                Field accTitleF = accountMetaCls != null ? AmppReflect.findFieldInHierarchy(accountMetaCls, "title") : null;
                Field accArtistF = accountMetaCls != null ? AmppReflect.findFieldInHierarchy(accountMetaCls, "artist") : null;

                Class<?> snapshotsCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ATTR_SNAPSHOTS);
                Object snapshotsInst = snapshotsCls != null
                        ? AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(snapshotsCls, "INSTANCE"), null)
                        : null;
                Method snapshotsGetM = snapshotsCls != null
                        ? AmppReflect.findMethodInHierarchy(snapshotsCls, "get", 1)
                        : null;
                Class<?> snapshotCls = snapshotsGetM != null ? snapshotsGetM.getReturnType() : null;
                Field snapNameF = (snapshotCls != null && snapshotCls != Object.class)
                        ? AmppReflect.findFieldInHierarchy(snapshotCls, "name")
                        : null;
                Field snapArtistF = (snapshotCls != null && snapshotCls != Object.class)
                        ? AmppReflect.findFieldInHierarchy(snapshotCls, "artistName")
                        : null;
                Field snapAlbumF = (snapshotCls != null && snapshotCls != Object.class)
                        ? AmppReflect.findFieldInHierarchy(snapshotCls, "albumName")
                        : null;

                return new BridgeHandles(
                        resCoord,
                        mediaCoord,
                        libHooks,
                        artistHooks,
                        artistRefreshComposeM,
                        surfRt,
                        store,
                        itemHooks,
                        regCoord,
                        applier,
                        dataBindingHooksObj,
                        dataBindingRefreshM,
                        handler,
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "schedule", 3),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "ensureOverride", 4),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "effectiveAlias", 1),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "shouldRequestOverride", 1),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "rememberOriginalLanguageForArtist", 2),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "resolveOriginalEntityForInApp", 5),
                        AmppReflect.findMethodInHierarchy(mediaCoord.getClass(), "entityCatalogId", 2),
                        AmppReflect.findMethodInHierarchy(mediaCoord.getClass(), "registerLibraryEntity", 6),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "enrichEntitiesForResolution", 1),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "applyAliasToEntityRefs", 2),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "refreshComposeStates", 2),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "entityMediaId", 1),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "attributeBindingMediaId", 1),
                        AmppReflect.findMethodInHierarchy(surfRt.getClass(), "markVisible", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "hasOriginalMetadata", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "originalMetadata", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "rememberOriginalMetadata", 3),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "mergeLookupIds", 2),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "isOriginalResolved", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "resetOriginalResolutionState", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "markCatalogContent", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "associatedArtistIds", 1),
                        contentItemMediaIdM,
                        regPlaybackM,
                        applierPlaybackM,
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalMetadataOverrides"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalArtistOverrides"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "sharedOriginalArtistOverrides"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalLanguageByArtistKey"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "accountMetadataValues"), store)),
                        persistentOriginalCacheObj,
                        origCacheCachedM,
                        origCachePutM,
                        origCacheRemoveM,
                        origCacheMemMap,
                        aliasCtor,
                        accCtor,
                        accTitleF,
                        accArtistF,
                        snapshotsInst,
                        snapshotsGetM,
                        snapNameF,
                        snapArtistF,
                        snapAlbumF,
                        resolverObj,
                        resolverObj != null
                                ? AmppReflect.findMethodInHierarchy(resolverObj.getClass(), "cachedOriginalArtistRegion", 1)
                                : null,
                        resolverObj != null
                                ? AmppReflect.findMethodInHierarchy(resolverObj.getClass(), "cachedOriginalEntity", 3)
                                : null,
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "resolveCachedOriginalEntity", 4),
                        AmppReflect.enumConstant(prioCls, "ACTIVE_PAGE"),
                        AmppReflect.enumConstant(prioCls, "VISIBLE"),
                        AmppReflect.enumConstant(modeCls, "ORIGINAL_FIRST"),
                        AmppReflect.enumConstant(kindCls, "SONG"),
                        AmppReflect.enumConstant(kindCls, "ALBUM"),
                        AmppReflect.enumConstant(kindCls, "ARTIST"),
                        AmppReflect.enumConstant(entityTypeCls, "SONG"),
                        AmppReflect.enumConstant(entityTypeCls, "ALBUM"),
                        AmppReflect.enumConstant(entityTypeCls, "ARTIST")
                );
            } catch (Throwable err) {
                context.log("Failed to create BridgeHandles", err);
                return null;
            }
        }

        private static ConcurrentHashMap<?, ?> asConcurrentMap(Object obj) {
            return obj instanceof ConcurrentHashMap<?, ?> ? (ConcurrentHashMap<?, ?>) obj : null;
        }

        String[] accountMetadata(String mediaId) {
            if (storeAccountMetadataMap == null || mediaId == null || accountTitleField == null || accountArtistField == null) {
                return null;
            }
            Object meta = storeAccountMetadataMap.get(mediaId);
            if (meta == null) {
                return null;
            }
            String title = AmppReflect.getStringFieldFast(accountTitleField, meta);
            String artist = AmppReflect.getStringFieldFast(accountArtistField, meta);
            if (isBlank(title) && isBlank(artist)) {
                return null;
            }
            return new String[]{title, artist};
        }

        String[] attributeSnapshot(Object attrs) {
            if (attributeSnapshotsInstance == null || attributeSnapshotsGetMethod == null || attrs == null) {
                return null;
            }
            Object snap = invokeSafe(attributeSnapshotsGetMethod, attributeSnapshotsInstance, attrs);
            if (snap == null) {
                return null;
            }
            String name = AmppReflect.getStringFieldFast(snapshotNameField, snap);
            String artist = AmppReflect.getStringFieldFast(snapshotArtistField, snap);
            String album = AmppReflect.getStringFieldFast(snapshotAlbumField, snap);
            if (isBlank(name) && isBlank(artist) && isBlank(album)) {
                return null;
            }
            return new String[]{name, artist, album};
        }

        String contentItemMediaId(Object item) {
            if (contentItemHooks == null || contentItemMediaIdMethod == null || item == null) {
                return null;
            }
            Object res = contentItemMediaIdMethod.getParameterCount() == 2
                    ? invokeSafe(contentItemMediaIdMethod, contentItemHooks, item, false)
                    : invokeSafe(contentItemMediaIdMethod, contentItemHooks, item);
            return res instanceof String ? (String) res : null;
        }

        void registerPlaybackItem(String mediaId, Object item, boolean notifyChange, boolean analyzeMetadata) {
            if (metadataRegistrationCoordinator == null || regRegisterPlaybackItemMethod == null) {
                return;
            }
            invokeSafe(
                    regRegisterPlaybackItemMethod,
                    metadataRegistrationCoordinator,
                    mediaId,
                    item,
                    notifyChange,
                    analyzeMetadata
            );
        }

        void applyAliasToPlaybackItem(Object item, Object alias, boolean notifyChange) {
            if (metadataApplier == null || applierApplyPlaybackItemMethod == null) {
                return;
            }
            invokeSafe(applierApplyPlaybackItemMethod, metadataApplier, item, alias, notifyChange);
        }

        String entityCatalogId(Object entity, Object knownAttributes) {
            Object res = invokeSafe(mediaEntityCatalogIdMethod, mediaApiMetadataCoordinator, entity, knownAttributes);
            return res instanceof String ? (String) res : null;
        }

        void registerLibraryEntity(
                String mediaId,
                Object entity,
                Object kind,
                Object knownAttributes,
                boolean requestResolution,
                boolean retainEntityRef
        ) {
            if (kind == null) {
                return;
            }
            invokeSafe(
                    mediaRegisterLibraryEntityMethod,
                    mediaApiMetadataCoordinator,
                    mediaId,
                    entity,
                    kind,
                    knownAttributes,
                    requestResolution,
                    retainEntityRef
            );
        }

        Object effectiveAlias(String mediaId) {
            return invokeSafe(resEffectiveAliasMethod, resolutionCoordinator, mediaId);
        }

        boolean shouldRequestOverride(String mediaId) {
            if (resShouldRequestOverrideMethod == null) {
                return true;
            }
            Object res = invokeSafe(resShouldRequestOverrideMethod, resolutionCoordinator, mediaId);
            return !(res instanceof Boolean) || ((Boolean) res).booleanValue();
        }

        void markVisible(Collection<String> mediaIds) {
            invokeSafe(surfaceMarkVisibleMethod, surfaceRuntime, mediaIds);
        }

        void enrichLibraryEntitiesForResolution(Collection<String> mediaIds) {
            invokeSafe(libEnrichEntitiesMethod, librarySurfaceHooks, mediaIds);
        }

        void schedule(Collection<String> mediaIds, Object priority, Object mode) {
            if (priority == null || mode == null) {
                return;
            }
            invokeSafe(resScheduleMethod, resolutionCoordinator, mediaIds, priority, mode);
        }

        void applyAliasToEntityRefs(String mediaId, Object alias) {
            invokeSafe(libApplyAliasMethod, librarySurfaceHooks, mediaId, alias);
        }

        int refreshComposeStates(String mediaId, Object alias) {
            if (librarySurfaceHooks == null || libRefreshComposeStatesMethod == null || isBlank(mediaId)) {
                return 0;
            }
            Object res = invokeSafe(libRefreshComposeStatesMethod, librarySurfaceHooks, mediaId, alias);
            return res instanceof Integer ? ((Integer) res).intValue() : 0;
        }

        int refreshArtistComposeProfiles(String mediaId) {
            if (artistSurfaceHooks == null || artistRefreshComposeProfilesMethod == null || isBlank(mediaId)) {
                return 0;
            }
            Object res = invokeSafe(artistRefreshComposeProfilesMethod, artistSurfaceHooks, mediaId);
            return res instanceof Integer ? ((Integer) res).intValue() : 0;
        }

        boolean hasOriginalMetadata(String mediaId) {
            if (mediaId == null) {
                return false;
            }
            if (storeOriginalMetadataMap != null && storeOriginalMetadataMap.containsKey(mediaId)) {
                return true;
            }
            return Boolean.TRUE.equals(invokeSafe(storeHasOriginalMethod, metadataStore, mediaId));
        }

        Object originalMetadata(String mediaId) {
            if (mediaId == null) {
                return null;
            }
            if (storeOriginalMetadataMap != null) {
                Object fast = storeOriginalMetadataMap.get(mediaId);
                if (fast != null) {
                    return fast;
                }
            }
            return invokeSafe(storeOriginalMetadataMethod, metadataStore, mediaId);
        }

        void rememberOriginalMetadata(String mediaId, Object alias, boolean confirmed) {
            if (storeRememberOriginalMetadataMethod != null && mediaId != null && alias != null) {
                invokeSafe(storeRememberOriginalMetadataMethod, metadataStore, mediaId, alias, Boolean.valueOf(confirmed));
            }
        }

        void removeOriginalMetadata(String mediaId) {
            if (storeOriginalMetadataMap != null && mediaId != null) {
                storeOriginalMetadataMap.remove(mediaId);
            }
        }

        Object createAlias(String title, String artist, String language, String album) {
            if (aliasCtor == null) {
                return null;
            }
            try {
                return aliasCtor.newInstance(
                        title == null ? "" : title,
                        artist == null ? "" : artist,
                        language == null ? "" : language,
                        album == null ? "" : album
                );
            } catch (Throwable ignored) {
                return null;
            }
        }

        void putPersistentOriginalEntity(String entityKind, String mediaId, Object alias) {
            if (persistentOriginalCache == null
                    || originalCachePutMethod == null
                    || alias == null
                    || isBlank(entityKind)
                    || !isPositiveDigits(mediaId)) {
                return;
            }
            String key = formatOriginalEntityCacheKey(entityKind, mediaId);
            if (key == null) {
                return;
            }
            invokeSafe(originalCachePutMethod, persistentOriginalCache, key, alias);
        }

        void removePersistentOriginalEntity(String entityKind, String mediaId) {
            if (persistentOriginalCache == null
                    || originalCacheRemoveMethod == null
                    || isBlank(entityKind)
                    || !isPositiveDigits(mediaId)) {
                return;
            }
            String key = formatOriginalEntityCacheKey(entityKind, mediaId);
            if (key == null) {
                return;
            }
            invokeSafe(originalCacheRemoveMethod, persistentOriginalCache, key);
        }

        void evictPersistentOriginalEntity(String entityKind, String mediaId) {
            if (persistentOriginalCache == null
                    || originalCacheRemoveMethod == null
                    || isBlank(entityKind)
                    || !isPositiveDigits(mediaId)) {
                return;
            }
            String trimmedId = mediaId.trim();
            String directKey = formatOriginalEntityCacheKey(entityKind, trimmedId);
            if (directKey != null) {
                invokeSafe(originalCacheRemoveMethod, persistentOriginalCache, directKey);
            }
            String normKind = entityKind.trim().toUpperCase(Locale.ROOT);
            String legacyType = null;
            if ("ALBUM".equals(normKind) || "ENTITY_ALBUM".equals(normKind)) {
                legacyType = "ALBUM";
            } else if ("ARTIST".equals(normKind) || "ENTITY_ARTIST".equals(normKind)) {
                legacyType = "ARTIST";
            } else if ("SONG".equals(normKind) || "ENTITY_SONG".equals(normKind) || "VERIFIED_SONG".equals(normKind)) {
                legacyType = "SONG";
            }
            if (legacyType != null) {
                String[] legacyLangs = new String[]{
                        "en-US", "en-us", "ja-JP", "ja-jp", "ko-KR", "ko-kr",
                        "zh-Hans-CN", "zh-CN", "zh-cn", "zh-hans-cn"
                };
                for (String lang : legacyLangs) {
                    invokeSafe(originalCacheRemoveMethod, persistentOriginalCache,
                            "V2:" + legacyType + ":" + lang + ":" + trimmedId);
                }
            }
        }

        Collection<String> associatedArtistIds(String mediaId) {
            if (metadataStore == null || storeAssociatedArtistIdsMethod == null || isBlank(mediaId)) {
                return Collections.emptyList();
            }
            Object res = invokeSafe(storeAssociatedArtistIdsMethod, metadataStore, mediaId.trim());
            if (!(res instanceof Collection<?>)) {
                return Collections.emptyList();
            }
            List<String> out = null;
            for (Object item : (Collection<?>) res) {
                if (item instanceof String && !isBlank((String) item)) {
                    if (out == null) {
                        out = new ArrayList<>();
                    }
                    out.add(((String) item).trim());
                }
            }
            return out != null ? out : Collections.emptyList();
        }

        void refreshDataBindings(String mediaId, Object alias) {
            if (dataBindingHooks == null || dataBindingRefreshMethod == null || isBlank(mediaId) || alias == null) {
                return;
            }
            invokeSafe(dataBindingRefreshMethod, dataBindingHooks, mediaId.trim(), alias);
        }

        void mergeLookupIds(String mediaId, Collection<String> lookupIds) {
            if (storeMergeLookupIdsMethod != null && mediaId != null && lookupIds != null && !lookupIds.isEmpty()) {
                invokeSafe(storeMergeLookupIdsMethod, metadataStore, mediaId, lookupIds);
            }
        }

        boolean isOriginalResolved(String mediaId) {
            if (storeIsOriginalResolvedMethod == null || mediaId == null) {
                return false;
            }
            return Boolean.TRUE.equals(invokeSafe(storeIsOriginalResolvedMethod, metadataStore, mediaId));
        }

        void resetOriginalResolutionState(String mediaId) {
            if (storeResetOriginalResolutionStateMethod != null && mediaId != null) {
                invokeSafe(storeResetOriginalResolutionStateMethod, metadataStore, mediaId);
            }
        }

        String libraryEntityMediaId(Object entity) {
            if (librarySurfaceHooks == null || libEntityMediaIdMethod == null || entity == null) {
                return null;
            }
            Object res = invokeSafe(libEntityMediaIdMethod, librarySurfaceHooks, entity);
            return (res instanceof String && isPositiveDigits((String) res)) ? ((String) res).trim() : null;
        }

        String attributeBindingMediaId(Object attrs) {
            if (librarySurfaceHooks == null || libAttrBindingMediaIdMethod == null || attrs == null) {
                return null;
            }
            Object res = invokeSafe(libAttrBindingMediaIdMethod, librarySurfaceHooks, attrs);
            return (res instanceof String && isPositiveDigits((String) res)) ? ((String) res).trim() : null;
        }

        void markCatalogContent(String mediaId) {
            if (metadataStore != null && storeMarkCatalogContentMethod != null && mediaId != null) {
                invokeSafe(storeMarkCatalogContentMethod, metadataStore, mediaId);
            }
        }

        Object cachedOriginalSongInMemory(String mediaId) {
            if (persistentOriginalCache == null || originalCacheCachedMethod == null || !isPositiveDigits(mediaId)) {
                return null;
            }
            String trimmed = mediaId.trim();
            Object verified = invokeSafe(originalCacheCachedMethod, persistentOriginalCache, "V2:VERIFIED_SONG:" + trimmed);
            if (verified != null) {
                return verified;
            }
            return invokeSafe(originalCacheCachedMethod, persistentOriginalCache, "V2:ENTITY_SONG:" + trimmed);
        }

        @SuppressWarnings("unchecked")
        boolean replaceAccountMetadata(String mediaId, String title, String artist) {
            if (storeAccountMetadataMap == null || accountMetaCtor == null || isBlank(mediaId) || isBlank(title)) {
                return false;
            }
            try {
                Object created = accountMetaCtor.newInstance(title, isBlank(artist) ? null : artist);
                ConcurrentHashMap<Object, Object> rawMap = (ConcurrentHashMap<Object, Object>) storeAccountMetadataMap;
                rawMap.put(mediaId, created);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        void rememberOriginalLanguageForArtist(String mediaId, String language) {
            invokeSafe(resRememberLangMethod, resolutionCoordinator, mediaId, language);
        }

        Object cachedOriginalEntityInMemory(String entityKind, String mediaId) {
            if (persistentOriginalCache == null
                    || originalCacheCachedMethod == null
                    || isBlank(entityKind)
                    || !isPositiveDigits(mediaId)) {
                return null;
            }
            String key = formatOriginalEntityCacheKey(entityKind, mediaId);
            if (key == null) {
                return null;
            }
            return invokeSafe(originalCacheCachedMethod, persistentOriginalCache, key);
        }

        Object cachedOriginalEntityInMemory(
                Object entityType,
                String mediaId,
                Collection<String> lookupIds
        ) {
            if (entityType == null || !isPositiveDigits(mediaId)) {
                return null;
            }
            String trimmed = mediaId.trim();
            if (catalogResolver != null && catalogCachedOriginalEntityMethod != null) {
                Collection<String> ids = lookupIds != null ? lookupIds : Collections.emptyList();
                Object viaResolver = invokeSafe(
                        catalogCachedOriginalEntityMethod, catalogResolver, trimmed, entityType, ids);
                if (viaResolver != null) {
                    return viaResolver;
                }
            }
            if (entityType instanceof Enum<?>) {
                String name = ((Enum<?>) entityType).name();
                if ("SONG".equals(name)) {
                    Object verified = cachedOriginalEntityInMemory("VERIFIED_SONG", trimmed);
                    if (verified != null) {
                        return verified;
                    }
                }
                return cachedOriginalEntityInMemory(name, trimmed);
            }
            return null;
        }

        boolean resolveCachedOriginalEntity(
                String mediaId,
                Object entityType,
                boolean preBind,
                Object priority
        ) {
            if (resResolveCachedOriginalEntityMethod == null
                    || resolutionCoordinator == null
                    || entityType == null
                    || !isPositiveDigits(mediaId)
                    || priority == null) {
                return false;
            }
            invokeSafe(
                    resResolveCachedOriginalEntityMethod,
                    resolutionCoordinator,
                    mediaId.trim(),
                    entityType,
                    Boolean.valueOf(preBind),
                    priority
            );
            return true;
        }

        String lookupKnownOriginalLanguage(String artistId, String rawArtist) {
            List<String> keys = new ArrayList<>(3);
            String trimmedId = isPositiveDigits(artistId) ? artistId.trim() : null;
            if (trimmedId != null) {
                keys.add("id:" + trimmedId);
            }
            String normName = normalizedArtistNameKey(rawArtist);
            if (!normName.isEmpty()) {
                keys.add("name:" + normName);
            }
            if (keys.isEmpty()) {
                return null;
            }
            if (storeOriginalLanguageMap != null) {
                for (String key : keys) {
                    Object val = storeOriginalLanguageMap.get(key);
                    if (val instanceof String && !isBlank((String) val)) {
                        return ((String) val).trim();
                    }
                }
                if (trimmedId != null) {
                    Object rawVal = storeOriginalLanguageMap.get(trimmedId);
                    if (rawVal instanceof String && !isBlank((String) rawVal)) {
                        return ((String) rawVal).trim();
                    }
                }
            }
            if (catalogResolver != null && catalogCachedArtistRegionMethod != null) {
                Object res = invokeSafe(catalogCachedArtistRegionMethod, catalogResolver, keys);
                if (res instanceof String && !isBlank((String) res)) {
                    return ((String) res).trim();
                }
            }
            return null;
        }

        Object lookupSharedOriginalArtistAlias(String artistId, String rawArtist) {
            String trimmedId = isPositiveDigits(artistId) ? artistId.trim() : null;
            String normName = normalizedArtistNameKey(rawArtist);
            if (storeSharedOriginalArtistMap != null) {
                if (trimmedId != null) {
                    Object byRaw = storeSharedOriginalArtistMap.get(trimmedId);
                    if (byRaw != null) {
                        return byRaw;
                    }
                    Object byKey = storeSharedOriginalArtistMap.get("id:" + trimmedId);
                    if (byKey != null) {
                        return byKey;
                    }
                }
                if (!normName.isEmpty()) {
                    Object byName = storeSharedOriginalArtistMap.get("name:" + normName);
                    if (byName != null) {
                        return byName;
                    }
                }
            }
            if (trimmedId != null) {
                if (storeOriginalArtistMap != null) {
                    Object byArtist = storeOriginalArtistMap.get(trimmedId);
                    if (byArtist != null) {
                        return byArtist;
                    }
                }
                if (storeOriginalMetadataMap != null) {
                    Object byMeta = storeOriginalMetadataMap.get(trimmedId);
                    if (byMeta != null) {
                        return byMeta;
                    }
                }
            }
            return null;
        }

        boolean resolveOriginalEntityForInApp(String mediaId, String language, boolean preBind, Object priority) {
            return resolveOriginalEntityForInApp(mediaId, localizedEntityAlbum, language, preBind, priority);
        }

        boolean resolveOriginalEntityForInApp(
                String mediaId,
                Object entityType,
                String language,
                boolean preBind,
                Object priority
        ) {
            if (resResolveOriginalEntityMethod == null
                    || entityType == null
                    || mediaId == null
                    || language == null
                    || priority == null) {
                return false;
            }
            invokeSafe(
                    resResolveOriginalEntityMethod,
                    resolutionCoordinator,
                    mediaId,
                    entityType,
                    language,
                    preBind,
                    priority
            );
            return true;
        }

        void ensureOverride(String mediaId, boolean preBind, Object priority, Object mode) {
            if (priority == null || mode == null) {
                return;
            }
            invokeSafe(resEnsureOverrideMethod, resolutionCoordinator, mediaId, preBind, priority, mode);
        }
    }
}
