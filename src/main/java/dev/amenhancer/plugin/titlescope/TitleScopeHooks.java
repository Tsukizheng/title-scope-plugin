package dev.amenhancer.plugin.titlescope;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import dev.amenhancer.plugin.api.AmppPlugin;
import dev.amenhancer.plugin.api.PluginCall;
import dev.amenhancer.plugin.api.PluginContext;
import dev.amenhancer.plugin.api.PluginHook;
import dev.amenhancer.plugin.api.PluginObservation;
import dev.amenhancer.plugin.api.PluginObserver;
import dev.amenhancer.plugin.api.PluginRegistration;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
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

    // Apple Music host classes (7.1.0-1629 collection2 + MediaApi models + LibraryDetailsPageFragment)
    private static final String CLS_COLLECTION2_BASE_VM =
            "com.apple.android.music.collection2.viewmodel.BaseCollectionViewModel";
    private static final String CLS_MEDIA_ENTITY =
            "com.apple.android.music.mediaapi.models.MediaEntity";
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
    private static final Field[] EMPTY_FIELDS = new Field[0];

    private final PluginContext context;
    private final AtomicReference<ScopeConfig> configRef;
    private final List<PluginRegistration> registrations = new ArrayList<>();
    private final Handler fallbackMainHandler = new Handler(Looper.getMainLooper());

    // Pre-cached Alias fields
    private Field aliasLanguageField;
    private Field aliasTitleField;
    private Field aliasArtistField;
    private Field aliasAlbumField;

    // Pre-cached host class methods (7.1.0-1629 collection2)
    private Method vmRefreshDataMethod;
    private Method vmPublishHeaderMethod;
    private Method vmGetDataMethod;
    private Method mediaEntityGetIdMethod;
    private Method mediaEntityCatalogIdMethod;
    private Method mediaEntityGetRelationshipsMethod;
    private Method mediaEntityGetAttributesMethod;
    private Method relationshipGetEntitiesMethod;
    private Method relationshipSetEntitiesMethod;
    private Method attributesGetNameMethod;
    private Method attributesSetNameMethod;
    private Method attributesGetArtistNameMethod;
    private Method attributesSetArtistNameMethod;
    private Method attributesSetAlbumNameMethod;
    private Method attributesGetIsrcMethod;
    private Method attributesGetGenreNamesMethod;
    private Method attributesGetGenreNameMethod;

    // Pre-cached host class handles (7.1.0-1629 LibraryDetailsPageFragment + ViewDataBinding + Song)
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

    // Diagnostics counters
    private volatile int langHookCount = 0;
    private volatile int cacheHookCount = 0;
    private volatile int albumHookCount = 0;
    private volatile int libraryHookCount = 0;
    private final AtomicLong blockedCount = new AtomicLong(0L);
    private final AtomicLong albumTriggerCount = new AtomicLong(0L);
    private final AtomicLong libraryTriggerCount = new AtomicLong(0L);

    TitleScopeHooks(PluginContext context, AtomicReference<ScopeConfig> configRef) {
        this.context = context;
        this.configRef = configRef;
    }

    int getInstalledHookCount() {
        return langHookCount + cacheHookCount + albumHookCount + libraryHookCount;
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

        initPreCachedHandles(amppLoader, hostLoader);
        installScopePolicyHooks(amppLoader);
        installSelfClosingBridgeCapture(amppLoader);
        installCollection2AlbumHooks(amppLoader, hostLoader);
        installLibraryDetailsHooks(hostLoader);

        context.log(
                "TitleScopeHooks v1.2.7 installed total=" + getInstalledHookCount()
                        + " (lang=" + langHookCount
                        + ", cache=" + cacheHookCount
                        + ", album=" + albumHookCount
                        + ", lib=" + libraryHookCount
                        + ", vdbGet=" + (vdbGetBindingMethod != null)
                        + ", vdbInv=" + (vdbInvalidateAllMethod != null)
                        + ", vdbExec=" + (vdbExecutePendingMethod != null)
                        + ", libRv=" + (libFragRecyclerField != null)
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
        collection2SessionsByVm.clear();
        collection2SessionByMediaId.clear();
        westernAlbumTrackIds.clear();
        bindingCandidateFieldsCache.clear();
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
            vmPublishHeaderMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "publishHeader", 0);
            vmGetDataMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "getData", 0);
        }

        Class<?> entityCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ENTITY);
        if (entityCls != null) {
            mediaEntityGetIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "getId", 0);
            mediaEntityCatalogIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "catalogId", 0);
            mediaEntityGetRelationshipsMethod = AmppReflect.findMethodInHierarchy(entityCls, "getRelationships", 0);
            mediaEntityGetAttributesMethod = AmppReflect.findMethodInHierarchy(entityCls, "getAttributes", 0);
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
            attributesSetAlbumNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setAlbumName", 1);
            attributesGetIsrcMethod = AmppReflect.findMethodInHierarchy(attrCls, "getIsrc", 0);
            attributesGetGenreNamesMethod = AmppReflect.findMethodInHierarchy(attrCls, "getGenreNames", 0);
            attributesGetGenreNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getGenreName", 0);
        }

        Class<?> libFragCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LIBRARY_DETAILS_PAGE_FRAGMENT);
        if (libFragCls != null) {
            libFragRecyclerField = findRecyclerFieldOnFragment(libFragCls);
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
            itemGetIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getId", 0);
            itemGetAssetAdamIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getAssetAdamId", 0);
            itemGetReportingAdamIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getReportingAdamId", 0);
            itemGetPersistentIdMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "getPersistentId", 0);
            itemSetTitleMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "setTitle", 1);
            itemSetArtistNameMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "setArtistName", 1);
            itemSetSubTitleMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "setSubTitle", 1);
            itemNotifyChangeMethod = AmppReflect.findMethodInHierarchy(baseContentItemCls, "notifyChange", 0);
        }
        if (itemSetSubTitleMethod == null && collectionItemViewCls != null) {
            itemSetSubTitleMethod = AmppReflect.findMethodInHierarchy(collectionItemViewCls, "setSubTitle", 1);
        }
        if (modelSongCls != null) {
            songSubTitleField = AmppReflect.findFieldInHierarchy(modelSongCls, "subTitle");
        }
    }

    private static Field findRecyclerFieldOnFragment(Class<?> fragmentCls) {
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
                        && (typeName.endsWith("RecyclerView") || "L".equals(f.getName()))) {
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

    private boolean registerHook(Method method, PluginHook hook) {
        if (method == null) {
            return false;
        }
        PluginRegistration reg = context.getHooks().hook(method, false, hook);
        registrations.add(reg);
        return true;
    }

    private boolean registerObserve(Method method, PluginObserver observer) {
        if (method == null) {
            return false;
        }
        PluginRegistration reg = context.getHooks().observe(method, observer);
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
    // 1. Low-frequency Language & Cache Policy Hooks (5 hooks total)
    // -------------------------------------------------------------------------

    private void installScopePolicyHooks(ClassLoader amppLoader) {
        Class<?> companionCls = AmppReflect.loadClassOrNull(amppLoader, CLS_CATALOG_RESOLVER_COMPANION);
        if (companionCls != null) {
            // Hook 1: storefrontForOriginalLanguage(String)
            // Gatekeeper for supportedOriginalLanguageOrNull, canonicalCachedOriginalAlias,
            // AppleOriginalMetadataCache SQLite/SharedPreferences reads, and original entity queries.
            for (Method m : AmppReflect.findMethods(companionCls, "storefrontForOriginalLanguage", 1)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 1 || !(args[0] instanceof String)) {
                                return;
                            }
                            String lang = (String) args[0];
                            if (ScopeConfig.isEnglishLanguage(lang)) {
                                if (configRef.get().allowEnglish) {
                                    call.returnResult("us");
                                } else {
                                    blockedCount.incrementAndGet();
                                    call.returnResult(null);
                                }
                                return;
                            }
                            if (!configRef.get().isLanguageAllowed(lang)) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("storefrontForOriginalLanguage filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }

            // Hook 2: isAcceptableOriginalAlias(Alias, String)
            // Filters pre-warmed memoryCache entries in AppleOriginalMetadataCache.
            for (Method m : AmppReflect.findMethods(companionCls, "isAcceptableOriginalAlias", 2)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.filterCachedAliases) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 2) {
                                return;
                            }
                            Object alias = args[0];
                            String sourceLang = args[1] instanceof String ? (String) args[1] : null;
                            if ((sourceLang != null && !cfg.isLanguageAllowed(sourceLang))
                                    || (alias != null && !isAliasObjectAllowedFast(cfg, alias))) {
                                blockedCount.incrementAndGet();
                                call.returnResult(Boolean.FALSE);
                            }
                        } catch (Throwable err) {
                            context.log("isAcceptableOriginalAlias filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }

            // Hook 3: languageTagsForOriginalMetadata(4-arg)
            for (Method m : AmppReflect.findMethods(companionCls, "languageTagsForOriginalMetadata", 4)) {
                if (!List.class.isAssignableFrom(m.getReturnType())) {
                    continue;
                }
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null) {
                                return;
                            }
                            Object res = call.getResult();
                            if (!(res instanceof List<?>)) {
                                return;
                            }
                            List<?> rawList = (List<?>) res;
                            ScopeConfig cfg = configRef.get();
                            if (rawList.isEmpty()) {
                                Object[] args = call.getArguments();
                                if (cfg.allowEnglish && args != null && args.length >= 3) {
                                    String genre = args[0] instanceof String ? (String) args[0] : null;
                                    Object catalogGenresObj = args[1];
                                    String isrc = args[2] instanceof String ? (String) args[2] : null;
                                    if (ScopeConfig.isWesternIsrc(isrc)
                                            && !hasCjkOrAsianGenre(genre, catalogGenresObj)) {
                                        call.returnResult(Collections.singletonList("en-US"));
                                    }
                                }
                                return;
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
                                call.returnResult(filtered);
                            }
                        } catch (Throwable err) {
                            context.log("languageTagsForOriginalMetadata filter error", err);
                        }
                    }
                })) {
                    langHookCount++;
                }
            }

            // Hook 5: isConfidentOriginalSongAlias(Alias, String, String)
            // Accepts en-US aliases only when replacing Han artist/title with Latin letters.
            for (Method m : AmppReflect.findMethods(companionCls, "isConfidentOriginalSongAlias", 3)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.allowEnglish) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 3 || args[0] == null) {
                                return;
                            }
                            Object alias = args[0];
                            String lang = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
                            if (!ScopeConfig.isEnglishLanguage(lang)) {
                                return;
                            }
                            String aliasTitle = AmppReflect.getStringFieldFast(aliasTitleField, alias);
                            String aliasArtist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
                            String aliasAlbum = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
                            String localizedTitle = args[1] instanceof String ? (String) args[1] : null;
                            String localizedArtist = args[2] instanceof String ? (String) args[2] : null;
                            boolean accepted = ScopeConfig.isConfidentEnglishSongAlias(
                                    aliasTitle, aliasArtist, aliasAlbum, localizedTitle, localizedArtist
                            );
                            call.returnResult(Boolean.valueOf(accepted));
                        } catch (Throwable err) {
                            context.log("isConfidentOriginalSongAlias filter error", err);
                        }
                    }
                })) {
                    langHookCount++;
                }
            }
        } else {
            context.log("Target not found: " + CLS_CATALOG_RESOLVER_COMPANION, null);
        }

        // Hook 4: shouldProbeCjkOriginalMetadata(4-arg) - Romaji-only title check
        Class<?> policyCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ORIGINAL_POLICY);
        if (policyCls != null) {
            for (Method m : AmppReflect.findMethods(policyCls, "shouldProbeCjkOriginalMetadata", 4)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.romajiOnly) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 2) {
                                return;
                            }
                            String mediaId = args[0] instanceof String ? ((String) args[0]).trim() : null;
                            String title = args[1] instanceof String ? (String) args[1] : null;
                            if (title != null && ScopeConfig.containsCjkKanaOrHangul(title)) {
                                String artist = (args.length >= 3 && args[2] instanceof String)
                                        ? (String) args[2]
                                        : null;
                                String genre = (args.length >= 4 && args[3] instanceof String)
                                        ? (String) args[3]
                                        : null;
                                boolean isAlbumWestern = mediaId != null
                                        && !mediaId.isEmpty()
                                        && westernAlbumTrackIds.contains(mediaId);
                                if (cfg.shouldProbeEnglishCandidate(title, artist, genre, isAlbumWestern)) {
                                    return;
                                }
                                call.returnResult(Boolean.FALSE);
                            }
                        } catch (Throwable err) {
                            context.log("shouldProbeCjkOriginalMetadata filter error", err);
                        }
                    }
                })) {
                    langHookCount++;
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
                PluginRegistration reg = context.getHooks().observe(regEntity, new PluginObserver() {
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
                PluginRegistration reg = context.getHooks().observe(scheduleMethod, new PluginObserver() {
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
                PluginRegistration reg = context.getHooks().observe(regPlaybackMethod, new PluginObserver() {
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
    // 3. Apple Music 7.1.0-1629 collection2 Album Page Auto-Correction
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
                                Collection2AlbumSession existing = collection2SessionsByVm.get(vm);
                                if (existing != null && existing.albumEntityRef.get() == entity) {
                                    return;
                                }
                                BridgeHandles handles = bridgeHandles;
                                if (handles == null) {
                                    if (loggedNoBridgeWarning.add("no-bridge")) {
                                        context.log("collection2 setData before bridge ready", null);
                                    }
                                    return;
                                }
                                // Post off the synchronous setData frame so navigation stays 60fps
                                handles.mainHandler.post(() -> {
                                    try {
                                        onCollection2SetDataAsync(handles, vm, entity);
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

    private void onCollection2SetDataAsync(BridgeHandles handles, Object vm, Object albumEntity) {
        if (mediaEntityGetRelationshipsMethod == null) {
            return;
        }
        Collection2AlbumSession existing = collection2SessionsByVm.get(vm);
        if (existing != null && existing.albumEntityRef.get() == albumEntity) {
            return;
        }
        Object tracksObj = extractTracksArray(albumEntity);
        if (!(tracksObj instanceof Object[])) {
            return;
        }
        Object[] tracks = (Object[]) tracksObj;
        if (tracks.length == 0) {
            return;
        }

        ScopeConfig cfg = configRef.get();
        String albumMediaId = resolveEntityMediaId(handles, albumEntity);
        Object albumAttrs = invokeSafe(mediaEntityGetAttributesMethod, albumEntity);
        Object rawAlbumNameObj = albumAttrs != null ? invokeSafe(attributesGetNameMethod, albumAttrs) : null;
        String albumName = rawAlbumNameObj instanceof String ? (String) rawAlbumNameObj : null;
        Object rawAlbumArtistObj = albumAttrs != null ? invokeSafe(attributesGetArtistNameMethod, albumAttrs) : null;
        String albumArtist = rawAlbumArtistObj instanceof String ? (String) rawAlbumArtistObj : null;

        List<String> genres = new ArrayList<>();
        List<String> isrcs = new ArrayList<>();
        collectAttributesGenres(albumAttrs, genres);

        Map<String, WeakReference<Object>> trackMap = new LinkedHashMap<>();
        List<String> trackIds = new ArrayList<>(tracks.length);
        List<String> allIds = new ArrayList<>(tracks.length + 1);
        Map<String, String> signatures = new ConcurrentHashMap<>();
        boolean anyPreCachedApplied = false;
        boolean albumDirectApplied = false;
        Object fallbackTrackAlias = null;

        if (albumMediaId != null) {
            handles.registerLibraryEntity(albumMediaId, albumEntity, handles.kindAlbum, albumAttrs, false, true);
            allIds.add(albumMediaId);
            Object albumAlias = handles.effectiveAlias(albumMediaId);
            if (albumAlias != null && isAliasObjectAllowedFast(cfg, albumAlias)) {
                if (aliasHasAlbumTitle(albumAlias)) {
                    albumDirectApplied = true;
                }
                applyAliasToEntityAttributes(albumEntity, albumAlias, true);
                signatures.put(albumMediaId, aliasSignature(albumAlias));
                anyPreCachedApplied = true;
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
            handles.registerLibraryEntity(trackId, track, handles.kindSong, trackAttrs, false, true);
            trackMap.put(trackId, new WeakReference<>(track));
            trackIds.add(trackId);
            allIds.add(trackId);
            Object trackAlias = handles.effectiveAlias(trackId);
            if (trackAlias != null && isAliasObjectAllowedFast(cfg, trackAlias)) {
                if (fallbackTrackAlias == null
                        && !isBlank(AmppReflect.getStringFieldFast(aliasAlbumField, trackAlias))) {
                    fallbackTrackAlias = trackAlias;
                }
                applyAliasToEntityAttributes(track, trackAlias, false);
                signatures.put(trackId, aliasSignature(trackAlias));
                anyPreCachedApplied = true;
            }
        }

        if (!albumDirectApplied && fallbackTrackAlias != null
                && applyTrackAliasToAlbumEntity(albumEntity, fallbackTrackAlias, cfg)) {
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
                albumMediaId,
                trackMap,
                signatures,
                albumDirectApplied,
                westernAlbumCandidate
        );
        collection2SessionsByVm.put(vm, session);
        WeakReference<Collection2AlbumSession> sessionRef = new WeakReference<>(session);
        for (String id : allIds) {
            collection2SessionByMediaId.put(id, sessionRef);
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
        if (anyPreCachedApplied) {
            scheduleCollection2Refresh(handles, session, 120L);
        }
    }

    private void onCollection2Cleared(Object vm) {
        Collection2AlbumSession session = collection2SessionsByVm.remove(vm);
        if (session != null) {
            removeSessionIds(session);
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

    private boolean aliasHasAlbumTitle(Object alias) {
        if (alias == null) {
            return false;
        }
        return !isBlank(AmppReflect.getStringFieldFast(aliasAlbumField, alias))
                || !isBlank(AmppReflect.getStringFieldFast(aliasTitleField, alias));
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
        String id = handles.entityCatalogId(entity, attrs);
        if (isDigits(id)) {
            return id.trim();
        }
        if (mediaEntityCatalogIdMethod != null) {
            Object catId = invokeSafe(mediaEntityCatalogIdMethod, entity);
            if (catId instanceof String && isDigits((String) catId)) {
                return ((String) catId).trim();
            }
        }
        Object rawId = invokeSafe(mediaEntityGetIdMethod, entity);
        if (rawId instanceof String && isDigits((String) rawId)) {
            return ((String) rawId).trim();
        }
        return null;
    }

    private void onOriginalOverrideApplied(String mediaId, Object alias) {
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            return;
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
        if (session == null) {
            return;
        }
        Object vm = session.viewModelRef.get();
        if (vm == null) {
            return;
        }

        boolean isAlbum = mediaId.equals(session.albumMediaId);
        if (isAlbum && aliasHasAlbumTitle(alias)) {
            session.albumDirectAliasApplied.set(true);
        }
        String sig = aliasSignature(alias);
        String prevSig = session.lastAppliedSignatureById.get(mediaId);
        if (!sig.equals(prevSig)) {
            Object entity = isAlbum
                    ? session.albumEntityRef.get()
                    : (session.trackEntitiesById.get(mediaId) != null
                        ? session.trackEntitiesById.get(mediaId).get()
                        : null);
            if (entity != null) {
                applyAliasToEntityAttributes(entity, alias, isAlbum);
            }
            handles.applyAliasToEntityRefs(mediaId, alias);
            session.lastAppliedSignatureById.put(mediaId, sig);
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
    // 4. Apple Music 7.1.0-1629 Library Details (资料库 - 歌曲 等) Optimization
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

            if (!mediaId.equals(session.registeredItems.get(item))) {
                handles.registerPlaybackItem(mediaId, item, false, true);
                session.registeredItems.put(item, mediaId);
            }

            Object alias = handles.effectiveAlias(mediaId);
            if (alias != null && isAliasObjectAllowedFast(cfg, alias)) {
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
        if (vmRefreshDataMethod == null || handles.mainHandler == null) {
            return;
        }
        if (!session.refreshScheduled.compareAndSet(false, true)) {
            return;
        }
        handles.mainHandler.postDelayed(() -> {
            session.refreshScheduled.set(false);
            Object vm = session.viewModelRef.get();
            if (vm == null) {
                return;
            }
            Object albumEntity = session.albumEntityRef.get();
            if (albumEntity == null && vmGetDataMethod != null) {
                albumEntity = invokeSafe(vmGetDataMethod, vm);
            }
            if (albumEntity != null) {
                bumpTracksArrayReference(albumEntity);
            }
            try {
                vmRefreshDataMethod.invoke(vm);
            } catch (Throwable err) {
                context.log("collection2 refreshData invoke error", err);
            }
            if (vmPublishHeaderMethod != null) {
                try {
                    vmPublishHeaderMethod.invoke(vm);
                } catch (Throwable err) {
                    context.log("collection2 publishHeader invoke error", err);
                }
            }
        }, delayMs);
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

    private static final class Collection2AlbumSession {
        final WeakReference<Object> viewModelRef;
        final WeakReference<Object> albumEntityRef;
        final String albumMediaId;
        final Map<String, WeakReference<Object>> trackEntitiesById;
        final Map<String, String> lastAppliedSignatureById;
        final AtomicBoolean refreshScheduled = new AtomicBoolean(false);
        final AtomicBoolean headerTriggered = new AtomicBoolean(false);
        final AtomicBoolean albumDirectAliasApplied;
        final boolean hasWesternTrackMark;

        Collection2AlbumSession(
                Object viewModel,
                Object albumEntity,
                String albumMediaId,
                Map<String, WeakReference<Object>> trackEntitiesById,
                Map<String, String> lastAppliedSignatureById,
                boolean albumDirectAliasApplied,
                boolean hasWesternTrackMark
        ) {
            this.viewModelRef = new WeakReference<>(viewModel);
            this.albumEntityRef = new WeakReference<>(albumEntity);
            this.albumMediaId = albumMediaId;
            this.trackEntitiesById = trackEntitiesById;
            this.lastAppliedSignatureById = lastAppliedSignatureById;
            this.albumDirectAliasApplied = new AtomicBoolean(albumDirectAliasApplied);
            this.hasWesternTrackMark = hasWesternTrackMark;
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
        final Method surfaceMarkVisibleMethod;
        final Method storeHasOriginalMethod;
        final Method storeResetOriginalResolutionStateMethod;
        final Method contentItemMediaIdMethod;
        final Method regRegisterPlaybackItemMethod;
        final Method applierApplyPlaybackItemMethod;

        final ConcurrentHashMap<?, ?> storeOriginalMetadataMap;
        final ConcurrentHashMap<?, ?> storeOriginalArtistMap;
        final ConcurrentHashMap<?, ?> storeSharedOriginalArtistMap;
        final ConcurrentHashMap<?, ?> storeOriginalLanguageMap;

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
                Method surfaceMarkVisibleMethod,
                Method storeHasOriginalMethod,
                Method storeResetOriginalResolutionStateMethod,
                Method contentItemMediaIdMethod,
                Method regRegisterPlaybackItemMethod,
                Method applierApplyPlaybackItemMethod,
                ConcurrentHashMap<?, ?> storeOriginalMetadataMap,
                ConcurrentHashMap<?, ?> storeOriginalArtistMap,
                ConcurrentHashMap<?, ?> storeSharedOriginalArtistMap,
                ConcurrentHashMap<?, ?> storeOriginalLanguageMap,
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
            this.surfaceMarkVisibleMethod = surfaceMarkVisibleMethod;
            this.storeHasOriginalMethod = storeHasOriginalMethod;
            this.storeResetOriginalResolutionStateMethod = storeResetOriginalResolutionStateMethod;
            this.contentItemMediaIdMethod = contentItemMediaIdMethod;
            this.regRegisterPlaybackItemMethod = regRegisterPlaybackItemMethod;
            this.applierApplyPlaybackItemMethod = applierApplyPlaybackItemMethod;
            this.storeOriginalMetadataMap = storeOriginalMetadataMap;
            this.storeOriginalArtistMap = storeOriginalArtistMap;
            this.storeSharedOriginalArtistMap = storeSharedOriginalArtistMap;
            this.storeOriginalLanguageMap = storeOriginalLanguageMap;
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
                    Object hObj = AmppReflect.getFieldFast(
                            AmppReflect.findFieldInHierarchy(runtimeObj.getClass(), "mainHandler"), runtimeObj);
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
                        AmppReflect.findMethodInHierarchy(surfRt.getClass(), "markVisible", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "hasOriginalMetadata", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "resetOriginalResolutionState", 1),
                        contentItemMediaIdM,
                        regPlaybackM,
                        applierPlaybackM,
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalMetadataOverrides"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalArtistOverrides"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "sharedOriginalArtistOverrides"), store)),
                        asConcurrentMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalLanguageByArtistKey"), store)),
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
            return Boolean.TRUE.equals(invokeSafe(storeHasOriginalMethod, metadataStore, mediaId));
        }

        void resetOriginalResolutionState(String mediaId) {
            if (storeResetOriginalResolutionStateMethod != null && mediaId != null) {
                invokeSafe(storeResetOriginalResolutionStateMethod, metadataStore, mediaId);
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
