package dev.amenhancer.plugin.titlescope;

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
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Installs AM++ internal metadata hooks using ONLY low-frequency policy/source boundaries,
 * collection2 album ViewModel observers, and LibraryDetailsPageFragment visible-row scans.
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

    // Apple Music host classes (7.1.0-1635 collection2 + MediaApi models + LibraryDetailsPageFragment)
    private static final String CLS_COLLECTION2_BASE_VM =
            "com.apple.android.music.collection2.viewmodel.BaseCollectionViewModel";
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
    private static final String CLS_MODEL_ARTIST_ITEM =
            "com.apple.android.music.model.ArtistCollectionItem";
    private static final String CLS_MODEL_MUSIC_VIDEO =
            "com.apple.android.music.model.MusicVideo";

    private static final long REFRESH_DEBOUNCE_MS = 200L;
    private static final int MAX_BRIDGE_CAPTURE_ATTEMPTS = 8;
    private static final long LIBRARY_SCAN_DEBOUNCE_MS = 160L;
    private static final long LIBRARY_SCAN_MAX_WAIT_MS = 450L;
    private static final long LIBRARY_REBIND_DEBOUNCE_MS = 120L;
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
    private Method mediaEntityGetIdMethod;
    private Method mediaEntityCatalogIdMethod;
    private Method mediaEntityGetTypeMethod;
    private Method mediaEntityGetPersistentIdMethod;
    private Method mediaEntityGetMetaMethod;
    private Method mediaEntityGetLibraryAttributesMethod;
    private Method mediaEntityGetRelationshipsMethod;
    private Method mediaEntityGetAttributesMethod;
    private Method metaGetFormerIdsMethod;
    private Method metaGetCatalogIdsMethod;
    private Method albumLibAttrsGetStoreIdMethod;
    private Method itemLibAttrsGetAssetAdamIdMethod;
    private Method itemLibAttrsGetPlaybackIdMethod;
    private Method relationshipGetEntitiesMethod;
    private Method relationshipSetEntitiesMethod;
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

    // Pre-cached host class handles (7.1.0-1635 LibraryDetailsPageFragment + ViewDataBinding + Song)
    private Field libFragRecyclerField;
    private Method libFragRefreshAdapterMethod;
    private Class<?> viewDataBindingCls;
    private Method vdbGetBindingMethod;
    private Method vdbInvalidateAllMethod;
    private Method vdbExecutePendingMethod;
    private Class<?> collectionItemViewCls;
    private Class<?> modelSongCls;
    private Class<?> modelAlbumCls;
    private Class<?> modelArtistItemCls;
    private Class<?> modelMusicVideoCls;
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
    private final Set<String> loggedNoBridgeWarning = ConcurrentHashMap.newKeySet();

    // Apple Music 7.1.0 LibraryDetailsPageFragment (资料库 - 歌曲 等) tracking
    private final Map<Object, LibraryDetailsSession> librarySessionsByFragment =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<ViewGroup, LibraryDetailsSession> librarySessionsByRecyclerView =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, WeakReference<LibraryDetailsSession>> librarySessionByMediaId =
            new ConcurrentHashMap<>();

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
        return langHookCount + cacheHookCount + albumHookCount + libraryHookCount + searchHookCount;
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
        BridgeHandles handles = bridgeHandles;
        if (handles != null) {
            purgeLockFreeStoreMaps(handles, configRef.get());
        }
        synchronized (librarySessionsByFragment) {
            for (LibraryDetailsSession session : librarySessionsByFragment.values()) {
                if (session != null && !session.destroyed) {
                    session.lastScheduledAtMs.clear();
                    session.scheduleAttempts.clear();
                    session.lastVisibleKeepAliveAtMs = 0L;
                    session.lastAppliedSignatureByBinding.clear();
                    session.lastAppliedSignatureByMediaId.clear();
                    session.lastAppliedSignatureByItem.clear();
                    session.pendingRebindMediaIds.clear();
                }
            }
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
        installLibrarySearchHooks(hostLoader);

        context.log(
                "TitleScopeHooks v1.3.0 (SDK v" + PluginContext.API_VERSION
                        + ") installed total=" + getInstalledHookCount()
                        + " (core=" + corePolicyHookCount
                        + ", lang=" + langHookCount
                        + ", cache=" + cacheHookCount
                        + ", album=" + albumHookCount
                        + ", lib=" + libraryHookCount
                        + ", search=" + searchHookCount
                        + ", vdbGet=" + (vdbGetBindingMethod != null)
                        + ", vdbInv=" + (vdbInvalidateAllMethod != null)
                        + ", vdbExec=" + (vdbExecutePendingMethod != null)
                        + ", libRv=" + (libFragRecyclerField != null)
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

        Class<?> entityCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ENTITY);
        if (entityCls != null) {
            mediaEntityGetIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "getId", 0);
            mediaEntityCatalogIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "catalogId", 0);
            mediaEntityGetTypeMethod = AmppReflect.findMethodInHierarchy(entityCls, "getType", 0);
            mediaEntityGetPersistentIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "getPersistentId", 0);
            mediaEntityGetMetaMethod = AmppReflect.findMethodInHierarchy(entityCls, "getMeta", 0);
            mediaEntityGetLibraryAttributesMethod = AmppReflect.findMethodInHierarchy(entityCls, "getLibraryAttributes", 0);
            mediaEntityGetRelationshipsMethod = AmppReflect.findMethodInHierarchy(entityCls, "getRelationships", 0);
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

        Class<?> itemLibCls = AmppReflect.loadClassOrNull(hostLoader, CLS_ITEM_LIBRARY_ATTRIBUTES);
        if (itemLibCls != null) {
            itemLibAttrsGetAssetAdamIdMethod = AmppReflect.findMethodInHierarchy(itemLibCls, "getAssetAdamId", 0);
            itemLibAttrsGetPlaybackIdMethod = AmppReflect.findMethodInHierarchy(itemLibCls, "getPlaybackId", 0);
        }

        Class<?> relCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_RELATIONSHIP);
        if (relCls != null) {
            relationshipGetEntitiesMethod = AmppReflect.findMethodInHierarchy(relCls, "getEntities", 0);
            relationshipSetEntitiesMethod = AmppReflect.findMethodInHierarchy(relCls, "setEntities", 1);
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
        }

        Class<?> recyclerViewCls = AmppReflect.loadClassOrNull(hostLoader, CLS_RECYCLER_VIEW);
        Class<?> libFragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_DETAILS_PAGE_FRAGMENT);
        if (libFragCls != null) {
            libFragRecyclerField = findRecyclerFieldOnFragment(libFragCls, recyclerViewCls);
            libFragRefreshAdapterMethod = AmppReflect.findMethodInHierarchy(libFragCls, "refreshAdapter", 1);
        }

        viewDataBindingCls = AmppReflect.loadClassOrNull(hostLoader, CLS_VIEW_DATA_BINDING);
        if (viewDataBindingCls != null) {
            vdbGetBindingMethod = findViewDataBindingGetter(viewDataBindingCls);
            vdbInvalidateAllMethod = findViewDataBindingInvalidateAll(viewDataBindingCls);
            vdbExecutePendingMethod = findViewDataBindingExecutePending(viewDataBindingCls);
        }

        collectionItemViewCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COLLECTION_ITEM_VIEW);
        Class<?> baseContentItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_BASE_CONTENT_ITEM);
        Class<?> basePlaybackItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_BASE_PLAYBACK_ITEM);
        modelSongCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_SONG);
        modelAlbumCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_ALBUM);
        modelArtistItemCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_ARTIST_ITEM);
        modelMusicVideoCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MODEL_MUSIC_VIDEO);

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
        if (method == null) {
            return false;
        }
        PluginRegistration reg = context.getHooks().observe(method, PluginHooks.PRIORITY_DEFAULT, observer);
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
                    try {
                        Object arg0 = chain.getArg(0);
                        genre = arg0 instanceof String ? (String) arg0 : null;
                        catalogGenresObj = chain.getArg(1);
                        Object arg2 = chain.getArg(2);
                        isrc = arg2 instanceof String ? (String) arg2 : null;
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
                            if (cfg.allowEnglish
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
                        if (cfg.allowEnglish) {
                            Object alias = chain.getArg(0);
                            if (alias != null) {
                                String lang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
                                if (ScopeConfig.isEnglishLanguage(lang)) {
                                    String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
                                    String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
                                    String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
                                    Object rawLocTitle = chain.getArg(1);
                                    Object rawLocArtist = chain.getArg(2);
                                    String localizedTitle = rawLocTitle instanceof String ? (String) rawLocTitle : null;
                                    String localizedArtist = rawLocArtist instanceof String ? (String) rawLocArtist : null;
                                    accepted = ScopeConfig.isConfidentEnglishSongAlias(
                                            aliasTitle, aliasArtist, aliasAlbum, localizedTitle, localizedArtist
                                    );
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
                                if (!cfg.shouldProbeEnglishCandidate(title, artist, genre, isAlbumWestern)) {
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

        // Read-only observe on AppleMetadataOverrideApplicationCoordinator.apply(8)
        Class<?> appCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_APP_COORDINATOR);
        if (appCoordCls != null) {
            for (Method m : AmppReflect.findMethods(appCoordCls, "apply", 8)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void after(PluginObservation call) {
                        try {
                            if (!bridgeCaptured) {
                                Object receiver = call.getReceiver();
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
                            ScopeConfig currentCfg = configRef.get();
                            if (call.getThrowable() != null
                                    || (!currentCfg.optimizeAlbumPage && !currentCfg.optimizeLibrarySongs)) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 5) {
                                return;
                            }
                            String mediaId = args[0] instanceof String ? (String) args[0] : null;
                            Object alias = args[1];
                            boolean originalMetadata = Boolean.TRUE.equals(args[4]);
                            if (mediaId == null || alias == null || !originalMetadata) {
                                return;
                            }
                            if (!isAliasObjectAllowedFast(configRef.get(), alias)) {
                                return;
                            }
                            onOriginalOverrideApplied(mediaId, alias);
                        } catch (Throwable err) {
                            context.log("apply observe error", err);
                        }
                    }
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
                if (albumAlias != null) {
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
        } catch (Throwable err) {
            context.log("preApplyCachedAliasesSync error", err);
        }
        return anyApplied;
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

        if (albumMediaId != null) {
            if (!albumAltIds.isEmpty()) {
                handles.mergeLookupIds(albumMediaId, albumAltIds);
                for (String altId : albumAltIds) {
                    aliasIdToPrimary.put(altId, albumMediaId);
                    registeredLookupIds.add(altId);
                }
            }
            handles.registerLibraryEntity(albumMediaId, albumEntity, handles.kindAlbum, albumAttrs, false, true);
            allIds.add(albumMediaId);
            Object albumAlias = lookupCachedAlbumAlias(handles, cfg, albumMediaId, albumAltIds, true);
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

        int sampledMetaCount = 0;
        for (Object track : tracks) {
            if (track == null) {
                continue;
            }
            Object trackAttrs = invokeSafe(mediaEntityGetAttributesMethod, track);
            if (trackAttrs != null && sampledMetaCount < 8) {
                sampledMetaCount++;
                collectAttributesGenres(trackAttrs, genres);
                if (attributesGetIsrcMethod != null) {
                    Object isrcObj = invokeSafe(attributesGetIsrcMethod, trackAttrs);
                    if (isrcObj instanceof String && !isBlank((String) isrcObj)) {
                        isrcs.add(((String) isrcObj).trim());
                    }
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
                boolean candidateWestern = cfg.allowEnglish
                        && !hasCjkOrAsianGenre(null, genres)
                        && !ScopeConfig.containsKana(rawTrackTitle)
                        && !ScopeConfig.containsHangul(rawTrackTitle)
                        && !ScopeConfig.containsKana(rawTrackArtist)
                        && !ScopeConfig.containsHangul(rawTrackArtist)
                        && (ScopeConfig.containsHan(rawTrackTitle)
                            || ScopeConfig.containsHan(rawTrackArtist)
                            || ScopeConfig.containsHan(albumName)
                            || ScopeConfig.containsHan(albumArtist));
                if (cfg.shouldCorrectTitle(rawTrackTitle) || candidateWestern) {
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
        boolean westernAlbumCandidate = cfg.allowEnglish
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
                westernAlbumCandidate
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
        if (anyPreCachedApplied || preAppliedAny) {
            scheduleCollection2Refresh(handles, session, 120L);
        }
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
        for (String lookupId : session.registeredLookupIds) {
            WeakReference<Collection2AlbumSession> current = collection2SessionByMediaId.get(lookupId);
            if (current != null && current.get() == session) {
                collection2SessionByMediaId.remove(lookupId, current);
            }
        }
        if (session.hasWesternTrackMark) {
            westernAlbumTrackIds.removeAll(session.trackEntitiesById.keySet());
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
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        String id = handles != null ? handles.entityCatalogId(entity, attrs) : null;
        if (isPositiveDigits(id)) {
            return id.trim();
        }
        if (mediaEntityCatalogIdMethod != null) {
            Object catId = invokeSafe(mediaEntityCatalogIdMethod, entity);
            if (catId instanceof String && isPositiveDigits((String) catId)) {
                return ((String) catId).trim();
            }
        }
        Object rawId = invokeSafe(mediaEntityGetIdMethod, entity);
        if (rawId instanceof String && isPositiveDigits((String) rawId)) {
            return ((String) rawId).trim();
        }
        if (handles != null) {
            String libId = handles.libraryEntityMediaId(entity);
            if (libId != null) {
                return libId;
            }
            String attrBindingId = handles.attributeBindingMediaId(attrs);
            if (attrBindingId != null) {
                return attrBindingId;
            }
        }
        if (mediaEntityGetLibraryAttributesMethod != null) {
            Object libAttrs = invokeSafe(mediaEntityGetLibraryAttributesMethod, entity);
            if (libAttrs != null) {
                if (albumLibAttrsGetStoreIdMethod != null
                        && albumLibAttrsGetStoreIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object storeId = invokeSafe(albumLibAttrsGetStoreIdMethod, libAttrs);
                    if (storeId instanceof String && isPositiveDigits((String) storeId)) {
                        return ((String) storeId).trim();
                    }
                }
                if (itemLibAttrsGetAssetAdamIdMethod != null
                        && itemLibAttrsGetAssetAdamIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object adamObj = invokeSafe(itemLibAttrsGetAssetAdamIdMethod, libAttrs);
                    if (adamObj instanceof Long && ((Long) adamObj).longValue() > 0L) {
                        return String.valueOf(adamObj);
                    }
                }
                if (itemLibAttrsGetPlaybackIdMethod != null
                        && itemLibAttrsGetPlaybackIdMethod.getDeclaringClass().isInstance(libAttrs)) {
                    Object pbObj = invokeSafe(itemLibAttrsGetPlaybackIdMethod, libAttrs);
                    if (pbObj instanceof String && isPositiveDigits((String) pbObj)) {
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
        }
        if (cfg.optimizeLibrarySongs) {
            onLibraryOriginalOverrideApplied(handles, cfg, mediaId, alias);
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

        if (canonicalId != null && !canonicalId.equals(mediaId)) {
            if ((!isAlbum && aliasHasSongTitle(alias)) || (isAlbum && aliasHasAlbumTitle(alias))) {
                if (!handles.hasOriginalMetadata(targetId)) {
                    handles.rememberOriginalMetadata(targetId, alias, true);
                }
            }
        }

        if (isAlbum) {
            recordAliasInSearchIndex(targetId, session.rawAlbumName, session.rawAlbumArtist, session.rawAlbumName, alias);
            if (aliasHasAlbumTitle(alias)) {
                session.albumDirectAliasApplied.set(true);
            }
        } else {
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
            Object entity = isAlbum
                    ? session.albumEntityRef.get()
                    : (session.trackEntitiesById.get(targetId) != null
                        ? session.trackEntitiesById.get(targetId).get()
                        : null);
            if (entity != null) {
                applyAliasToEntityAttributes(entity, alias, isAlbum);
            }
            handles.applyAliasToEntityRefs(targetId, alias);
            if (!targetId.equals(mediaId)) {
                handles.applyAliasToEntityRefs(mediaId, alias);
            }
            session.lastAppliedSignatureById.put(targetId, sig);
            albumTriggerCount.incrementAndGet();
            scheduleCollection2Refresh(handles, session, REFRESH_DEBOUNCE_MS);
        }

        if (!isAlbum) {
            if (!session.albumDirectAliasApplied.get()) {
                Object albumEntity = session.albumEntityRef.get();
                if (albumEntity != null && applyTrackAliasToAlbumEntity(albumEntity, alias, configRef.get())) {
                    albumTriggerCount.incrementAndGet();
                    scheduleCollection2Refresh(handles, session, REFRESH_DEBOUNCE_MS);
                }
            }
            triggerAlbumHeaderResolution(handles, session, alias);
        }
    }

    private void triggerAlbumHeaderResolution(BridgeHandles handles, Collection2AlbumSession session, Object trackAlias) {
        if (session.albumMediaId == null || !session.headerTriggered.compareAndSet(false, true)) {
            return;
        }
        if (handles.hasOriginalMetadata(session.albumMediaId)) {
            return;
        }
        String language = AmppReflect.getStringFieldFast(aliasLanguageField, trackAlias);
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
    // 4. Apple Music 7.1.0-1635 Library Details (资料库 - 歌曲 等) Optimization
    // -------------------------------------------------------------------------

    private void installLibraryDetailsHooks(ClassLoader hostLoader) {
        Class<?> libFragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_DETAILS_PAGE_FRAGMENT);
        if (libFragCls == null) {
            context.log("LibraryDetailsPageFragment not found", null);
            return;
        }

        Method onResumeMethod = AmppReflect.findMethodInHierarchy(libFragCls, "onResume", 0);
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

        Method onDestroyViewMethod = AmppReflect.findMethodInHierarchy(libFragCls, "onDestroyView", 0);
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
                        if (call.getThrowable() != null || !configRef.get().optimizeLibrarySongs) {
                            return;
                        }
                        Object receiver = call.getReceiver();
                        if (!(receiver instanceof ViewGroup)) {
                            return;
                        }
                        LibraryDetailsSession session = librarySessionsByRecyclerView.get(receiver);
                        if (session == null || session.destroyed || session.isRebinding) {
                            return;
                        }
                        Object[] args = call.getArguments();
                        int state = (args != null && args.length > 0 && args[0] instanceof Integer)
                                ? ((Integer) args[0]).intValue()
                                : -1;
                        requestLibraryScan(session, state != 0);
                    } catch (Throwable ignored) {
                    }
                }
            })) {
                libraryHookCount++;
            }
        }
    }

    private Handler getMainHandler() {
        BridgeHandles handles = bridgeHandles;
        if (handles != null && handles.mainHandler != null) {
            return handles.mainHandler;
        }
        return fallbackMainHandler;
    }

    private void attachAndTriggerLibraryScan(Object fragment) {
        if (fragment == null || libFragRecyclerField == null) {
            return;
        }
        Object rvObj = AmppReflect.getFieldFast(libFragRecyclerField, fragment);
        if (!(rvObj instanceof ViewGroup)) {
            return;
        }
        ViewGroup recyclerView = (ViewGroup) rvObj;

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
            if (alias != null && isAliasObjectAllowedFast(cfg, alias)) {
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
                invokeSafe(libFragRefreshAdapterMethod, session.fragmentRef.get(), -1);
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
        if (rawItemMeta != null && targetAlias != null && isAliasObjectAllowedFast(cfg, targetAlias)) {
            recordAliasInSearchIndex(
                    mediaId,
                    rawItemMeta[0],
                    rawItemMeta[1],
                    rawItemMeta.length > 2 ? rawItemMeta[2] : null,
                    targetAlias
            );
        }
        String sig = aliasSignature(targetAlias);
        if (!sig.equals(session.lastAppliedSignatureByMediaId.get(mediaId))) {
            session.pendingRebindMediaIds.add(mediaId);
            scheduleLibraryRebind(handles, session, LIBRARY_REBIND_DEBOUNCE_MS);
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
                Object eff = handles.effectiveAlias(id);
                if (eff != null && isAliasObjectAllowedFast(cfg, eff)) {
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
                Object eff = handles.effectiveAlias(mediaId);
                if (eff == null || !isAliasObjectAllowedFast(cfg, eff)) {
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
            invokeSafe(libFragRefreshAdapterMethod, session.fragmentRef.get(), -1);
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
        if (modelAlbumCls != null && modelAlbumCls.isInstance(item)) {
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
        Object assetObj = invokeSafe(itemGetAssetAdamIdMethod, item);
        long assetAdamId = assetObj instanceof Long ? ((Long) assetObj).longValue() : 0L;
        Object reportingObj = invokeSafe(itemGetReportingAdamIdMethod, item);
        long reportingAdamId = reportingObj instanceof Long ? ((Long) reportingObj).longValue() : 0L;
        Object persistentObj = invokeSafe(itemGetPersistentIdMethod, item);
        long persistentId = persistentObj instanceof Long ? ((Long) persistentObj).longValue() : 0L;

        String direct = selectCatalogMediaIdCandidate(
                subStoreId, rawId, assetAdamId, reportingAdamId, persistentId, null
        );
        if (direct != null) {
            return direct;
        }
        String hostMediaId = handles != null ? handles.contentItemMediaId(item) : null;
        return selectCatalogMediaIdCandidate(
                subStoreId, rawId, assetAdamId, reportingAdamId, persistentId, hostMediaId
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
        } else if (modelAlbumCls != null && modelAlbumCls.isInstance(item)) {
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
        if ((vmRefreshStateMethod == null && vmRefreshDataMethod == null)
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
        };
        session.pendingRefreshRunnable = task;
        handles.mainHandler.postDelayed(task, delayMs);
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
        return true;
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
        final AtomicBoolean scanScheduled = new AtomicBoolean(false);
        final AtomicBoolean rebindScheduled = new AtomicBoolean(false);
        volatile long firstDeferredScanAtMs = 0L;
        volatile long lastVisibleKeepAliveAtMs = 0L;
        volatile int bridgeRetryCount = 0;
        volatile int emptyChildrenRetryCount = 0;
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
        final AtomicBoolean refreshScheduled = new AtomicBoolean(false);
        final AtomicBoolean headerTriggered = new AtomicBoolean(false);
        final AtomicBoolean albumDirectAliasApplied;
        final boolean hasWesternTrackMark;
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
                boolean hasWesternTrackMark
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
        }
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
        final Object surfaceRuntime;
        final Object metadataStore;
        final Object contentItemHooks;
        final Object metadataRegistrationCoordinator;
        final Object metadataApplier;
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
        final Map<?, ?> originalCacheMemoryMap;
        final Constructor<?> accountMetaCtor;
        final Field accountTitleField;
        final Field accountArtistField;
        final Object attributeSnapshotsInstance;
        final Method attributeSnapshotsGetMethod;
        final Field snapshotNameField;
        final Field snapshotArtistField;
        final Field snapshotAlbumField;

        final Object priorityActivePage;
        final Object priorityVisible;
        final Object modeOriginalFirst;
        final Object kindSong;
        final Object kindAlbum;
        final Object localizedEntityAlbum;

        private BridgeHandles(
                Object resolutionCoordinator,
                Object mediaApiMetadataCoordinator,
                Object librarySurfaceHooks,
                Object surfaceRuntime,
                Object metadataStore,
                Object contentItemHooks,
                Object metadataRegistrationCoordinator,
                Object metadataApplier,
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
                Map<?, ?> originalCacheMemoryMap,
                Constructor<?> accountMetaCtor,
                Field accountTitleField,
                Field accountArtistField,
                Object attributeSnapshotsInstance,
                Method attributeSnapshotsGetMethod,
                Field snapshotNameField,
                Field snapshotArtistField,
                Field snapshotAlbumField,
                Object priorityActivePage,
                Object priorityVisible,
                Object modeOriginalFirst,
                Object kindSong,
                Object kindAlbum,
                Object localizedEntityAlbum
        ) {
            this.resolutionCoordinator = resolutionCoordinator;
            this.mediaApiMetadataCoordinator = mediaApiMetadataCoordinator;
            this.librarySurfaceHooks = librarySurfaceHooks;
            this.surfaceRuntime = surfaceRuntime;
            this.metadataStore = metadataStore;
            this.contentItemHooks = contentItemHooks;
            this.metadataRegistrationCoordinator = metadataRegistrationCoordinator;
            this.metadataApplier = metadataApplier;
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
            this.originalCacheMemoryMap = originalCacheMemoryMap;
            this.accountMetaCtor = accountMetaCtor;
            this.accountTitleField = accountTitleField;
            this.accountArtistField = accountArtistField;
            this.attributeSnapshotsInstance = attributeSnapshotsInstance;
            this.attributeSnapshotsGetMethod = attributeSnapshotsGetMethod;
            this.snapshotNameField = snapshotNameField;
            this.snapshotArtistField = snapshotArtistField;
            this.snapshotAlbumField = snapshotAlbumField;
            this.priorityActivePage = priorityActivePage;
            this.priorityVisible = priorityVisible;
            this.modeOriginalFirst = modeOriginalFirst;
            this.kindSong = kindSong;
            this.kindAlbum = kindAlbum;
            this.localizedEntityAlbum = localizedEntityAlbum;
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
                Object memCacheObj = persistentOriginalCacheObj != null
                        ? AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(persistentOriginalCacheObj.getClass(), "memoryCache"), persistentOriginalCacheObj)
                        : null;
                Map<?, ?> origCacheMemMap = memCacheObj instanceof Map<?, ?> ? (Map<?, ?>) memCacheObj : null;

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
                        surfRt,
                        store,
                        itemHooks,
                        regCoord,
                        applier,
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
                        origCacheMemMap,
                        accCtor,
                        accTitleF,
                        accArtistF,
                        snapshotsInst,
                        snapshotsGetM,
                        snapNameF,
                        snapArtistF,
                        snapAlbumF,
                        AmppReflect.enumConstant(prioCls, "ACTIVE_PAGE"),
                        AmppReflect.enumConstant(prioCls, "VISIBLE"),
                        AmppReflect.enumConstant(modeCls, "ORIGINAL_FIRST"),
                        AmppReflect.enumConstant(kindCls, "SONG"),
                        AmppReflect.enumConstant(kindCls, "ALBUM"),
                        AmppReflect.enumConstant(entityTypeCls, "ALBUM")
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

        boolean resolveOriginalEntityForInApp(String mediaId, String language, boolean preBind, Object priority) {
            if (resResolveOriginalEntityMethod == null
                    || localizedEntityAlbum == null
                    || mediaId == null
                    || language == null
                    || priority == null) {
                return false;
            }
            invokeSafe(
                    resResolveOriginalEntityMethod,
                    resolutionCoordinator,
                    mediaId,
                    localizedEntityAlbum,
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
