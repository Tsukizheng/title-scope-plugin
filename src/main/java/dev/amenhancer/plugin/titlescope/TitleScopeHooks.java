package dev.amenhancer.plugin.titlescope;

import android.os.Handler;
import android.os.Looper;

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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Installs AM++ internal metadata hooks to enforce user-defined title-correction scope
 * and optimize both legacy and Apple Music 7.1.0+ (collection2) album-page correction.
 *
 * <p>All reflected {@link Field} and {@link Method} handles are resolved once during
 * {@link #installAll()} or one-time {@link BridgeHandles} capture so hot hook callbacks
 * never scan declared class members.</p>
 */
final class TitleScopeHooks {
    private static final String CLS_SURFACE_BRIDGE =
            "dev.amenhancer.module.hook.HleMetadataSurfaceBridge";
    private static final String CLS_CATALOG_RESOLVER =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver";
    private static final String CLS_CATALOG_RESOLVER_COMPANION =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$Companion";
    private static final String CLS_ALIAS =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$Alias";
    private static final String CLS_REQUEST_PRIORITY =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$RequestPriority";
    private static final String CLS_ORIGINAL_POLICY =
            "com.juren233.hyperlyricsenhanced.common.lyric.AppleOriginalMetadataPolicy";
    private static final String CLS_METADATA_POLICIES_KT =
            "io.github.proify.lyricon.amprovider.xposed.AppleMetadataPoliciesKt";
    private static final String CLS_RESOLUTION_COORDINATOR =
            "io.github.proify.lyricon.amprovider.xposed.AppleInAppMetadataResolutionCoordinator";
    private static final String CLS_OVERRIDE_STORE =
            "io.github.proify.lyricon.amprovider.xposed.AppleMetadataOverrideStore";
    private static final String CLS_OVERRIDE_APP_COORDINATOR =
            "io.github.proify.lyricon.amprovider.xposed.AppleMetadataOverrideApplicationCoordinator";
    private static final String CLS_COLLECTION_SURFACE_HOOKS =
            "io.github.proify.lyricon.amprovider.xposed.AppleCollectionSurfaceHooks";
    private static final String CLS_LIBRARY_SURFACE_HOOKS =
            "io.github.proify.lyricon.amprovider.xposed.AppleLibrarySurfaceHooks";
    private static final String CLS_ORIGINAL_RESOLUTION_MODE =
            "io.github.proify.lyricon.amprovider.xposed.InAppOriginalResolutionMode";
    private static final String CLS_LIBRARY_ENTITY_KIND =
            "io.github.proify.lyricon.amprovider.xposed.InAppLibraryEntityKind";

    // Apple Music host classes (7.1.0-1629 collection2 + MediaApi models)
    private static final String CLS_COLLECTION2_BASE_VM =
            "com.apple.android.music.collection2.viewmodel.BaseCollectionViewModel";
    private static final String CLS_MEDIA_ENTITY =
            "com.apple.android.music.mediaapi.models.MediaEntity";
    private static final String CLS_MEDIA_RELATIONSHIP =
            "com.apple.android.music.mediaapi.models.internals.Relationship";
    private static final String CLS_MEDIA_ATTRIBUTES =
            "com.apple.android.music.mediaapi.models.internals.Attributes";
    private static final String CLS_LEGACY_ALBUM_CONTROLLER =
            "com.apple.android.music.collection.mediaapi.controller.AlbumPageController";

    private static final long ALBUM_ACTIVITY_WINDOW_MS = 15_000L;
    private static final long REFRESH_DEBOUNCE_MS = 180L;

    private final PluginContext context;
    private final AtomicReference<ScopeConfig> configRef;
    private final List<PluginRegistration> registrations = new ArrayList<>();

    // Pre-cached Alias fields (resolved once in installAll)
    private Field aliasLanguageField;
    private Field aliasTitleField;
    private Field aliasArtistField;
    private Field aliasAlbumField;

    // Pre-cached host class methods (resolved once in installAll)
    private Method vmRefreshDataMethod;
    private Method mediaEntityGetIdMethod;
    private Method mediaEntityGetRelationshipsMethod;
    private Method mediaEntityGetAttributesMethod;
    private Method relationshipGetEntitiesMethod;
    private Method attributesGetNameMethod;
    private Method attributesSetNameMethod;
    private Method attributesGetArtistNameMethod;
    private Method attributesSetArtistNameMethod;
    private Method attributesSetAlbumNameMethod;

    // Pre-cached AM++ helper fields (resolved once in installAll)
    private Field appCoordResolutionCoordField;
    private Field appCoordLibraryHooksField;
    private Field resolutionCoordHostField;
    private Field libraryHooksHostField;
    private Field collectionAlbumBuildDataField;
    private Field buildDataMediaIdField;

    // Live bridge capture (initialized once on first metadata activity)
    private final Object bridgeLock = new Object();
    private volatile boolean bridgeCaptured = false;
    private volatile BridgeHandles bridgeHandles = null;

    // Legacy album tracking
    private final Set<Object> attachedLegacyControllers =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final AtomicInteger activeLegacyControllerCount = new AtomicInteger(0);
    private final AtomicLong lastAlbumInteractionMs = new AtomicLong(0L);
    private final Map<String, String> legacyTrackToAlbumMediaId = new ConcurrentHashMap<>();
    private final Set<String> triggeredLegacyAlbumHeaderIds = ConcurrentHashMap.newKeySet();

    // Apple Music 7.1.0 collection2 album tracking
    private final Map<Object, Collection2AlbumSession> collection2SessionsByVm =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, WeakReference<Collection2AlbumSession>> collection2SessionByMediaId =
            new ConcurrentHashMap<>();
    private final Set<String> loggedNoBridgeWarning = ConcurrentHashMap.newKeySet();

    // Diagnostics counters
    private volatile int langHookCount = 0;
    private volatile int cacheHookCount = 0;
    private volatile int albumHookCount = 0;
    private final AtomicLong blockedCount = new AtomicLong(0L);
    private final AtomicLong albumTriggerCount = new AtomicLong(0L);

    TitleScopeHooks(PluginContext context, AtomicReference<ScopeConfig> configRef) {
        this.context = context;
        this.configRef = configRef;
    }

    int getInstalledHookCount() {
        return langHookCount + cacheHookCount + albumHookCount;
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

    long getBlockedCount() {
        return blockedCount.get();
    }

    long getAlbumTriggerCount() {
        return albumTriggerCount.get();
    }

    boolean isBridgeReady() {
        return bridgeCaptured && bridgeHandles != null;
    }

    void onConfigChanged() {
        BridgeHandles handles = bridgeHandles;
        if (handles != null) {
            purgeDisallowedCachedEntries(handles, configRef.get());
        }
    }

    void installAll() {
        ClassLoader amppLoader = AmppPlugin.class.getClassLoader();
        ClassLoader hostLoader = context.getHostClassLoader();

        initPreCachedHandles(amppLoader, hostLoader);
        installLanguageAllowlistHooks(amppLoader);
        installRomajiPolicyHooks(amppLoader);
        installWriteAndCacheFilterHooks(amppLoader);
        installAlbumOptimizationHooks(amppLoader, hostLoader);

        context.log(
                "TitleScopeHooks v1.1.0 installed total=" + getInstalledHookCount()
                        + " (lang=" + langHookCount
                        + ", cache=" + cacheHookCount
                        + ", album=" + albumHookCount + ")",
                null
        );
    }

    void closeAll() {
        for (int i = registrations.size() - 1; i >= 0; i--) {
            try {
                registrations.get(i).close();
            } catch (Throwable ignored) {
            }
        }
        registrations.clear();
        attachedLegacyControllers.clear();
        legacyTrackToAlbumMediaId.clear();
        triggeredLegacyAlbumHeaderIds.clear();
        collection2SessionsByVm.clear();
        collection2SessionByMediaId.clear();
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

        Class<?> colHooksCls = AmppReflect.loadClassOrNull(amppLoader, CLS_COLLECTION_SURFACE_HOOKS);
        if (colHooksCls != null) {
            collectionAlbumBuildDataField = AmppReflect.findFieldInHierarchy(colHooksCls, "albumPageBuildData");
        }

        Class<?> baseVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COLLECTION2_BASE_VM);
        if (baseVmCls != null) {
            vmRefreshDataMethod = AmppReflect.findMethodInHierarchy(baseVmCls, "refreshData", 0);
        }

        Class<?> entityCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ENTITY);
        if (entityCls != null) {
            mediaEntityGetIdMethod = AmppReflect.findMethodInHierarchy(entityCls, "getId", 0);
            mediaEntityGetRelationshipsMethod = AmppReflect.findMethodInHierarchy(entityCls, "getRelationships", 0);
            mediaEntityGetAttributesMethod = AmppReflect.findMethodInHierarchy(entityCls, "getAttributes", 0);
        }

        Class<?> relCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_RELATIONSHIP);
        if (relCls != null) {
            relationshipGetEntitiesMethod = AmppReflect.findMethodInHierarchy(relCls, "getEntities", 0);
        }

        Class<?> attrCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ATTRIBUTES);
        if (attrCls != null) {
            attributesGetNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getName", 0);
            attributesSetNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setName", 1);
            attributesGetArtistNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "getArtistName", 0);
            attributesSetArtistNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setArtistName", 1);
            attributesSetAlbumNameMethod = AmppReflect.findMethodInHierarchy(attrCls, "setAlbumName", 1);
        }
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

    private void installLanguageAllowlistHooks(ClassLoader amppLoader) {
        Class<?> companionCls = AmppReflect.loadClassOrNull(amppLoader, CLS_CATALOG_RESOLVER_COMPANION);
        if (companionCls == null) {
            context.log("Target not found: " + CLS_CATALOG_RESOLVER_COMPANION, null);
            return;
        }
        String[] methodNames = {
                "languageTagsForOriginalMetadata",
                "languageTagsForGenre"
        };
        for (String methodName : methodNames) {
            for (Method m : AmppReflect.findAllMethodsByName(companionCls, methodName)) {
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
                            if (rawList.isEmpty()) {
                                return;
                            }
                            ScopeConfig cfg = configRef.get();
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
                            context.log("Language allowlist filter error", err);
                        }
                    }
                })) {
                    langHookCount++;
                }
            }
        }
    }

    private void installRomajiPolicyHooks(ClassLoader amppLoader) {
        Class<?> policyCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ORIGINAL_POLICY);
        if (policyCls == null) {
            context.log("Target not found: " + CLS_ORIGINAL_POLICY, null);
            return;
        }
        for (Method m : AmppReflect.findMethods(policyCls, "shouldProbeCjkOriginalMetadata", 4)) {
            if (registerHook(m, new PluginHook() {
                @Override
                public void after(PluginCall call) {
                    try {
                        if (call.getThrowable() != null || !Boolean.TRUE.equals(call.getResult())) {
                            return;
                        }
                        Object[] args = call.getArguments();
                        if (args == null || args.length < 2) {
                            return;
                        }
                        String title = args[1] instanceof String ? (String) args[1] : null;
                        if (!configRef.get().shouldCorrectTitle(title)) {
                            call.returnResult(Boolean.FALSE);
                        }
                    } catch (Throwable err) {
                        context.log("Romaji policy filter error", err);
                    }
                }
            })) {
                langHookCount++;
            }
        }
    }

    private void installWriteAndCacheFilterHooks(ClassLoader amppLoader) {
        // 1. Capture live bridge cheaply on first registerEntity call (1 volatile read afterward)
        Class<?> libHooksCls = AmppReflect.loadClassOrNull(amppLoader, CLS_LIBRARY_SURFACE_HOOKS);
        if (libHooksCls != null) {
            for (Method m : AmppReflect.findMethods(libHooksCls, "registerEntity", 6)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        if (!bridgeCaptured) {
                            captureBridgeFromLibraryHooks(call.getReceiver());
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }
        }

        // 2. Block disallowed cached artist region reads
        Class<?> resolverCls = AmppReflect.loadClassOrNull(amppLoader, CLS_CATALOG_RESOLVER);
        if (resolverCls != null) {
            for (Method m : AmppReflect.findMethods(resolverCls, "cachedOriginalArtistRegion", 1)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null) {
                                return;
                            }
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.filterCachedAliases) {
                                return;
                            }
                            Object res = call.getResult();
                            if (res instanceof String && !cfg.isLanguageAllowed((String) res)) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("cachedOriginalArtistRegion filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }
        }

        // 3. Block disallowed writes into AppleMetadataOverrideStore (low-frequency write boundary)
        Class<?> storeCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_STORE);
        if (storeCls != null) {
            String[] twoArgAliasWriters = {
                    "rememberOriginalArtist",
                    "rememberOriginalArtistIfAbsent",
                    "rememberSharedOriginalArtist"
            };
            for (String writer : twoArgAliasWriters) {
                for (Method m : AmppReflect.findMethods(storeCls, writer, 2)) {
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
                                Object alias = args[1];
                                if (alias != null && !isAliasObjectAllowedFast(cfg, alias)) {
                                    blockedCount.incrementAndGet();
                                    if (call.getMethod() instanceof Method
                                            && ((Method) call.getMethod()).getReturnType() != Void.TYPE) {
                                        call.returnResult(alias);
                                    } else {
                                        call.returnResult(null);
                                    }
                                }
                            } catch (Throwable err) {
                                context.log("Store artist write filter error", err);
                            }
                        }
                    })) {
                        cacheHookCount++;
                    }
                }
            }

            for (Method m : AmppReflect.findMethods(storeCls, "rememberOriginalMetadata", 3)) {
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
                            Object alias = args[1];
                            if (alias != null && !isAliasObjectAllowedFast(cfg, alias)) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("Store metadata write filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }

            for (Method m : AmppReflect.findMethods(storeCls, "rememberOriginalLanguage", 2)) {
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
                            if (args[1] instanceof String && !cfg.isLanguageAllowed((String) args[1])) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("Store language write filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }
        }

        // 4. Single ultra-fast safety-net on effectiveAlias (zero reflection when result == null)
        Class<?> coordinatorCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_COORDINATOR);
        if (coordinatorCls != null) {
            for (Method m : AmppReflect.findMethods(coordinatorCls, "effectiveAlias", 1)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (!bridgeCaptured) {
                                captureBridgeFromResolutionCoordinator(call.getReceiver());
                            }
                            if (call.getThrowable() != null) {
                                return;
                            }
                            Object alias = call.getResult();
                            if (alias == null) {
                                return;
                            }
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.filterCachedAliases) {
                                return;
                            }
                            if (!isAliasObjectAllowedFast(cfg, alias)) {
                                blockedCount.incrementAndGet();
                                Object[] args = call.getArguments();
                                if (args != null && args.length > 0 && args[0] instanceof String) {
                                    evictSingleIdFromStore(bridgeHandles, (String) args[0]);
                                }
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("effectiveAlias filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }
        }
    }

    private void installAlbumOptimizationHooks(ClassLoader amppLoader, ClassLoader hostLoader) {
        // A. Apple Music 7.1.0-1629 collection2 AlbumPageFragment / BaseCollectionViewModel
        Class<?> baseVmCls = AmppReflect.loadClassOrNull(hostLoader, CLS_COLLECTION2_BASE_VM);
        Class<?> mediaEntityCls = AmppReflect.loadClassOrNull(hostLoader, CLS_MEDIA_ENTITY);
        if (baseVmCls != null && mediaEntityCls != null) {
            for (Method m : AmppReflect.findMethods(baseVmCls, "setData", 1)) {
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 1 && mediaEntityCls.isAssignableFrom(params[0])) {
                    if (registerHook(m, new PluginHook() {
                        @Override
                        public void after(PluginCall call) {
                            try {
                                if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                    return;
                                }
                                Object vm = call.getReceiver();
                                Object[] args = call.getArguments();
                                Object entity = (args != null && args.length > 0) ? args[0] : null;
                                if (vm != null && entity != null) {
                                    onCollection2SetData(vm, entity);
                                }
                            } catch (Throwable err) {
                                context.log("collection2 setData hook error", err);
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
            context.log("collection2 targets missing: baseVm=" + (baseVmCls != null) + ", mediaEntity=" + (mediaEntityCls != null), null);
        }

        // B. Override application coordinator: block disallowed writes & trigger collection2/legacy UI refresh
        Class<?> appCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_APP_COORDINATOR);
        if (appCoordCls != null) {
            for (Method m : AmppReflect.findMethods(appCoordCls, "apply", 8)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            if (!bridgeCaptured) {
                                captureBridgeFromAppCoordinator(call.getReceiver());
                            }
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.filterCachedAliases) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 5) {
                                return;
                            }
                            Object alias = args[1];
                            boolean originalMetadata = Boolean.TRUE.equals(args[4]);
                            if (originalMetadata && alias != null && !isAliasObjectAllowedFast(cfg, alias)) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("Override apply before filter error", err);
                        }
                    }

                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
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
                            ScopeConfig cfg = configRef.get();
                            if (!isAliasObjectAllowedFast(cfg, alias)) {
                                return;
                            }
                            onOriginalOverrideApplied(mediaId, alias);
                        } catch (Throwable err) {
                            context.log("Override apply after album optimize error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }

        // C. Lightweight legacy Epoxy collection & policy support (low-frequency paths)
        Class<?> policiesCls = AmppReflect.loadClassOrNull(amppLoader, CLS_METADATA_POLICIES_KT);
        if (policiesCls != null) {
            for (Method m : AmppReflect.findMethods(policiesCls, "shouldRefreshInAppSurface", 3)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            if (!Boolean.TRUE.equals(call.getResult()) && isLegacyAlbumRecentlyActive()) {
                                albumTriggerCount.incrementAndGet();
                                call.returnResult(Boolean.TRUE);
                            }
                        } catch (Throwable err) {
                            context.log("shouldRefreshInAppSurface hook error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }

            for (Method m : AmppReflect.findMethods(policiesCls, "shouldNotifyInAppModelChange", 3)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            if (!Boolean.TRUE.equals(call.getResult()) && isLegacyAlbumRecentlyActive()) {
                                albumTriggerCount.incrementAndGet();
                                call.returnResult(Boolean.TRUE);
                            }
                        } catch (Throwable err) {
                            context.log("shouldNotifyInAppModelChange hook error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }

        Class<?> coordinatorCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_COORDINATOR);
        Class<?> priorityEnumCls = AmppReflect.loadClassOrNull(amppLoader, CLS_REQUEST_PRIORITY);
        if (coordinatorCls != null && priorityEnumCls != null) {
            final Object activePageConst = AmppReflect.enumConstant(priorityEnumCls, "ACTIVE_PAGE");
            for (Method m : AmppReflect.findMethods(coordinatorCls, "schedule", 3)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            if (!bridgeCaptured) {
                                captureBridgeFromResolutionCoordinator(call.getReceiver());
                            }
                            if (!configRef.get().optimizeAlbumPage || activePageConst == null) {
                                return;
                            }
                            if (!isLegacyAlbumRecentlyActive()) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 2 || !(args[1] instanceof Enum<?>)) {
                                return;
                            }
                            if ("BACKGROUND".equals(((Enum<?>) args[1]).name())) {
                                args[1] = activePageConst;
                                albumTriggerCount.incrementAndGet();
                            }
                        } catch (Throwable err) {
                            context.log("Resolution schedule hook error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }

        Class<?> collectionCls = AmppReflect.loadClassOrNull(amppLoader, CLS_COLLECTION_SURFACE_HOOKS);
        if (collectionCls != null) {
            for (Method m : AmppReflect.findMethods(collectionCls, "schedulePageMetadataResolution", 3)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        try {
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 3 || !"album".equals(args[2])) {
                                return;
                            }
                            lastAlbumInteractionMs.set(System.currentTimeMillis());
                            albumTriggerCount.incrementAndGet();
                            String albumMediaId = resolveAlbumMediaIdFromCollectionHooks(call.getReceiver(), args[0]);
                            if (albumMediaId != null && args[1] instanceof Collection<?>) {
                                for (Object idObj : (Collection<?>) args[1]) {
                                    if (idObj != null) {
                                        legacyTrackToAlbumMediaId.put(idObj.toString(), albumMediaId);
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }

        Class<?> legacyAlbumControllerCls = AmppReflect.loadClassOrNull(hostLoader, CLS_LEGACY_ALBUM_CONTROLLER);
        if (legacyAlbumControllerCls != null) {
            for (Method m : AmppReflect.findMethods(legacyAlbumControllerCls, "onAttachedToRecyclerView", 1)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void after(PluginObservation call) {
                        Object controller = call.getReceiver();
                        if (controller != null && attachedLegacyControllers.add(controller)) {
                            activeLegacyControllerCount.set(attachedLegacyControllers.size());
                            lastAlbumInteractionMs.set(System.currentTimeMillis());
                            albumTriggerCount.incrementAndGet();
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
            for (Method m : AmppReflect.findMethods(legacyAlbumControllerCls, "onDetachedFromRecyclerView", 1)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        Object controller = call.getReceiver();
                        if (controller != null && attachedLegacyControllers.remove(controller)) {
                            activeLegacyControllerCount.set(attachedLegacyControllers.size());
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Apple Music 7.1.0-1629 collection2 Album Page handling
    // -------------------------------------------------------------------------

    private void onCollection2SetData(Object vm, Object albumEntity) {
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
        BridgeHandles handles = bridgeHandles;
        if (handles == null) {
            if (loggedNoBridgeWarning.add("no-bridge")) {
                context.log("collection2 setData observed before HleMetadataSurfaceBridge ready", null);
            }
            return;
        }

        ScopeConfig cfg = configRef.get();
        String albumMediaId = resolveEntityMediaId(handles, albumEntity);
        Map<String, WeakReference<Object>> trackMap = new LinkedHashMap<>();
        List<String> trackIds = new ArrayList<>(tracks.length);
        List<String> allIds = new ArrayList<>(tracks.length + 1);
        Map<String, String> signatures = new ConcurrentHashMap<>();
        boolean anyPreCachedApplied = false;

        if (albumMediaId != null) {
            Object albumAttrs = invokeSafe(mediaEntityGetAttributesMethod, albumEntity);
            handles.registerLibraryEntity(albumMediaId, albumEntity, handles.kindAlbum, albumAttrs, false, true);
            allIds.add(albumMediaId);
            Object albumAlias = handles.effectiveAlias(albumMediaId);
            if (albumAlias != null && isAliasObjectAllowedFast(cfg, albumAlias)) {
                if (applyAliasToEntityAttributes(albumEntity, albumAlias, true)) {
                    signatures.put(albumMediaId, aliasSignature(albumAlias));
                    anyPreCachedApplied = true;
                }
            }
        }

        for (Object track : tracks) {
            if (track == null) {
                continue;
            }
            String trackId = resolveEntityMediaId(handles, track);
            if (trackId == null) {
                continue;
            }
            Object trackAttrs = invokeSafe(mediaEntityGetAttributesMethod, track);
            handles.registerLibraryEntity(trackId, track, handles.kindSong, trackAttrs, false, true);
            trackMap.put(trackId, new WeakReference<>(track));
            trackIds.add(trackId);
            allIds.add(trackId);
            Object trackAlias = handles.effectiveAlias(trackId);
            if (trackAlias != null && isAliasObjectAllowedFast(cfg, trackAlias)) {
                if (applyAliasToEntityAttributes(track, trackAlias, false)) {
                    signatures.put(trackId, aliasSignature(trackAlias));
                    anyPreCachedApplied = true;
                }
            }
        }

        if (allIds.isEmpty()) {
            return;
        }

        if (existing != null) {
            removeSessionIds(existing);
        }

        Collection2AlbumSession session = new Collection2AlbumSession(
                vm,
                albumEntity,
                albumMediaId,
                trackMap,
                signatures
        );
        collection2SessionsByVm.put(vm, session);
        WeakReference<Collection2AlbumSession> sessionRef = new WeakReference<>(session);
        for (String id : allIds) {
            collection2SessionByMediaId.put(id, sessionRef);
        }

        lastAlbumInteractionMs.set(System.currentTimeMillis());
        albumTriggerCount.incrementAndGet();

        handles.markVisible(allIds);
        handles.enrichLibraryEntitiesForResolution(allIds);
        if (!trackIds.isEmpty()) {
            handles.schedule(trackIds, handles.priorityActivePage, handles.modeOriginalFirst);
        }
        if (albumMediaId != null) {
            handles.schedule(Collections.singletonList(albumMediaId), handles.priorityActivePage, handles.modeOriginalFirst);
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
        Object attrs = invokeSafe(mediaEntityGetAttributesMethod, entity);
        String id = handles.entityCatalogId(entity, attrs);
        if (isDigits(id)) {
            return id.trim();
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

        // 1. collection2 album session update
        WeakReference<Collection2AlbumSession> sessionRef = collection2SessionByMediaId.get(mediaId);
        Collection2AlbumSession session = sessionRef != null ? sessionRef.get() : null;
        if (session != null) {
            Object vm = session.viewModelRef.get();
            if (vm != null) {
                String sig = aliasSignature(alias);
                String prevSig = session.lastAppliedSignatureById.get(mediaId);
                if (!sig.equals(prevSig)) {
                    boolean isAlbum = mediaId.equals(session.albumMediaId);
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

                if (!mediaId.equals(session.albumMediaId)
                        && session.albumMediaId != null
                        && session.headerTriggered.compareAndSet(false, true)) {
                    String language = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
                    triggerAlbumHeaderResolution(handles, session.albumMediaId, language);
                }
                return;
            }
        }

        // 2. Legacy Epoxy album header联动 fallback
        String legacyAlbumId = legacyTrackToAlbumMediaId.get(mediaId);
        if (legacyAlbumId != null
                && !legacyAlbumId.equals(mediaId)
                && triggeredLegacyAlbumHeaderIds.add(legacyAlbumId)) {
            String language = AmppReflect.getStringFieldFast(aliasLanguageField, alias);
            triggerAlbumHeaderResolution(handles, legacyAlbumId, language);
        }
    }

    private void triggerAlbumHeaderResolution(BridgeHandles handles, String albumMediaId, String language) {
        if (handles.hasOriginalMetadata(albumMediaId)) {
            return;
        }
        if (language != null && !language.trim().isEmpty()) {
            handles.rememberOriginalLanguageForArtist(albumMediaId, language);
        }
        albumTriggerCount.incrementAndGet();
        handles.ensureOverride(albumMediaId, false, handles.priorityVisible, handles.modeOriginalFirst);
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
            try {
                vmRefreshDataMethod.invoke(vm);
            } catch (Throwable err) {
                context.log("collection2 refreshData invoke error", err);
            }
        }, delayMs);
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

    private String aliasSignature(Object alias) {
        String title = AmppReflect.getStringFieldFast(aliasTitleField, alias);
        String artist = AmppReflect.getStringFieldFast(aliasArtistField, alias);
        String album = AmppReflect.getStringFieldFast(aliasAlbumField, alias);
        return (title == null ? "" : title) + "|" + (artist == null ? "" : artist) + "|" + (album == null ? "" : album);
    }

    // -------------------------------------------------------------------------
    // One-time Bridge Capture & Pre-warmed Cache Eviction
    // -------------------------------------------------------------------------

    private void captureBridgeFromLibraryHooks(Object libraryHooks) {
        Object host = AmppReflect.getFieldFast(libraryHooksHostField, libraryHooks);
        if (host != null) {
            captureBridgeFromHost(host);
        }
    }

    private void captureBridgeFromResolutionCoordinator(Object coordinator) {
        Object host = AmppReflect.getFieldFast(resolutionCoordHostField, coordinator);
        if (host != null) {
            captureBridgeFromHost(host);
        }
    }

    private void captureBridgeFromAppCoordinator(Object appCoordinator) {
        Object coord = AmppReflect.getFieldFast(appCoordResolutionCoordField, appCoordinator);
        if (coord != null) {
            captureBridgeFromResolutionCoordinator(coord);
            return;
        }
        Object libHooks = AmppReflect.getFieldFast(appCoordLibraryHooksField, appCoordinator);
        if (libHooks != null) {
            captureBridgeFromLibraryHooks(libHooks);
        }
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
                purgeDisallowedCachedEntries(handles, configRef.get());
                this.bridgeHandles = handles;
                this.bridgeCaptured = true;
                context.log("Captured HleMetadataSurfaceBridge successfully", null);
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

    private void purgeDisallowedCachedEntries(BridgeHandles handles, ScopeConfig cfg) {
        if (!cfg.filterCachedAliases) {
            return;
        }
        int purged = 0;
        purged += purgeAliasMap(handles.storeOriginalMetadataMap, cfg);
        purged += purgeAliasMap(handles.storeOriginalArtistMap, cfg);
        purged += purgeAliasMap(handles.storeSharedOriginalArtistMap, cfg);
        purged += purgeLanguageMap(handles.storeOriginalLanguageMap, cfg);
        purged += purgeAliasMap(handles.resolverCacheMap, cfg);
        purged += purgeLanguageMap(handles.resolverArtistLanguageMap, cfg);
        if (purged > 0) {
            blockedCount.addAndGet(purged);
            context.log("Purged " + purged + " pre-warmed disallowed metadata entries", null);
        }
    }

    private void evictSingleIdFromStore(BridgeHandles handles, String mediaId) {
        if (handles == null || mediaId == null) {
            return;
        }
        if (handles.storeOriginalMetadataMap != null) {
            handles.storeOriginalMetadataMap.remove(mediaId);
        }
        if (handles.storeOriginalArtistMap != null) {
            handles.storeOriginalArtistMap.remove(mediaId);
        }
    }

    private int purgeAliasMap(Map<?, ?> map, ScopeConfig cfg) {
        if (map == null) {
            return 0;
        }
        int removed = 0;
        try {
            synchronized (map) {
                Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<?, ?> entry = it.next();
                    Object val = entry.getValue();
                    if (val != null && !isAliasObjectAllowedFast(cfg, val)) {
                        it.remove();
                        removed++;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return removed;
    }

    private int purgeLanguageMap(Map<?, ?> map, ScopeConfig cfg) {
        if (map == null) {
            return 0;
        }
        int removed = 0;
        try {
            synchronized (map) {
                Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<?, ?> entry = it.next();
                    Object val = entry.getValue();
                    if (val instanceof String && !cfg.isLanguageAllowed((String) val)) {
                        it.remove();
                        removed++;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return removed;
    }

    private boolean isLegacyAlbumRecentlyActive() {
        if (activeLegacyControllerCount.get() > 0) {
            return true;
        }
        long last = lastAlbumInteractionMs.get();
        return last > 0L && (System.currentTimeMillis() - last) <= ALBUM_ACTIVITY_WINDOW_MS;
    }

    private String resolveAlbumMediaIdFromCollectionHooks(Object collectionHooks, Object controller) {
        if (collectionHooks == null || controller == null || collectionAlbumBuildDataField == null) {
            return null;
        }
        Object mapObj = AmppReflect.getFieldFast(collectionAlbumBuildDataField, collectionHooks);
        if (!(mapObj instanceof Map<?, ?>)) {
            return null;
        }
        Object buildData = ((Map<?, ?>) mapObj).get(controller);
        if (buildData == null) {
            return null;
        }
        if (buildDataMediaIdField == null) {
            buildDataMediaIdField = AmppReflect.findFieldInHierarchy(buildData.getClass(), "mediaId");
        }
        return AmppReflect.getStringFieldFast(buildDataMediaIdField, buildData);
    }

    private static Object invokeSafe(Method m, Object target, Object... args) {
        if (m == null || target == null) {
            return null;
        }
        try {
            return m.invoke(target, args);
        } catch (Throwable ignored) {
            return null;
        }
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

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static final class Collection2AlbumSession {
        final WeakReference<Object> viewModelRef;
        final WeakReference<Object> albumEntityRef;
        final String albumMediaId;
        final Map<String, WeakReference<Object>> trackEntitiesById;
        final Map<String, String> lastAppliedSignatureById;
        final AtomicBoolean refreshScheduled = new AtomicBoolean(false);
        final AtomicBoolean headerTriggered = new AtomicBoolean(false);

        Collection2AlbumSession(
                Object viewModel,
                Object albumEntity,
                String albumMediaId,
                Map<String, WeakReference<Object>> trackEntitiesById,
                Map<String, String> lastAppliedSignatureById
        ) {
            this.viewModelRef = new WeakReference<>(viewModel);
            this.albumEntityRef = new WeakReference<>(albumEntity);
            this.albumMediaId = albumMediaId;
            this.trackEntitiesById = trackEntitiesById;
            this.lastAppliedSignatureById = lastAppliedSignatureById;
        }
    }

    private static final class BridgeHandles {
        final Object resolutionCoordinator;
        final Object mediaApiMetadataCoordinator;
        final Object librarySurfaceHooks;
        final Object surfaceRuntime;
        final Object metadataStore;
        final Handler mainHandler;

        final Method resScheduleMethod;
        final Method resEnsureOverrideMethod;
        final Method resEffectiveAliasMethod;
        final Method resRememberLangMethod;
        final Method mediaEntityCatalogIdMethod;
        final Method mediaRegisterLibraryEntityMethod;
        final Method libEnrichEntitiesMethod;
        final Method libApplyAliasMethod;
        final Method surfaceMarkVisibleMethod;
        final Method storeHasOriginalMethod;

        final Map<?, ?> storeOriginalMetadataMap;
        final Map<?, ?> storeOriginalArtistMap;
        final Map<?, ?> storeSharedOriginalArtistMap;
        final Map<?, ?> storeOriginalLanguageMap;
        final Map<?, ?> resolverCacheMap;
        final Map<?, ?> resolverArtistLanguageMap;

        final Object priorityActivePage;
        final Object priorityVisible;
        final Object modeOriginalFirst;
        final Object kindSong;
        final Object kindAlbum;

        private BridgeHandles(
                Object resolutionCoordinator,
                Object mediaApiMetadataCoordinator,
                Object librarySurfaceHooks,
                Object surfaceRuntime,
                Object metadataStore,
                Handler mainHandler,
                Method resScheduleMethod,
                Method resEnsureOverrideMethod,
                Method resEffectiveAliasMethod,
                Method resRememberLangMethod,
                Method mediaEntityCatalogIdMethod,
                Method mediaRegisterLibraryEntityMethod,
                Method libEnrichEntitiesMethod,
                Method libApplyAliasMethod,
                Method surfaceMarkVisibleMethod,
                Method storeHasOriginalMethod,
                Map<?, ?> storeOriginalMetadataMap,
                Map<?, ?> storeOriginalArtistMap,
                Map<?, ?> storeSharedOriginalArtistMap,
                Map<?, ?> storeOriginalLanguageMap,
                Map<?, ?> resolverCacheMap,
                Map<?, ?> resolverArtistLanguageMap,
                Object priorityActivePage,
                Object priorityVisible,
                Object modeOriginalFirst,
                Object kindSong,
                Object kindAlbum
        ) {
            this.resolutionCoordinator = resolutionCoordinator;
            this.mediaApiMetadataCoordinator = mediaApiMetadataCoordinator;
            this.librarySurfaceHooks = librarySurfaceHooks;
            this.surfaceRuntime = surfaceRuntime;
            this.metadataStore = metadataStore;
            this.mainHandler = mainHandler;
            this.resScheduleMethod = resScheduleMethod;
            this.resEnsureOverrideMethod = resEnsureOverrideMethod;
            this.resEffectiveAliasMethod = resEffectiveAliasMethod;
            this.resRememberLangMethod = resRememberLangMethod;
            this.mediaEntityCatalogIdMethod = mediaEntityCatalogIdMethod;
            this.mediaRegisterLibraryEntityMethod = mediaRegisterLibraryEntityMethod;
            this.libEnrichEntitiesMethod = libEnrichEntitiesMethod;
            this.libApplyAliasMethod = libApplyAliasMethod;
            this.surfaceMarkVisibleMethod = surfaceMarkVisibleMethod;
            this.storeHasOriginalMethod = storeHasOriginalMethod;
            this.storeOriginalMetadataMap = storeOriginalMetadataMap;
            this.storeOriginalArtistMap = storeOriginalArtistMap;
            this.storeSharedOriginalArtistMap = storeSharedOriginalArtistMap;
            this.storeOriginalLanguageMap = storeOriginalLanguageMap;
            this.resolverCacheMap = resolverCacheMap;
            this.resolverArtistLanguageMap = resolverArtistLanguageMap;
            this.priorityActivePage = priorityActivePage;
            this.priorityVisible = priorityVisible;
            this.modeOriginalFirst = modeOriginalFirst;
            this.kindSong = kindSong;
            this.kindAlbum = kindAlbum;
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
                Object resolver = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "catalogResolver"), bridge);
                Object runtimeObj = AmppReflect.getFieldFast(
                        AmppReflect.findFieldInHierarchy(bridgeCls, "runtime"), bridge);

                if (resCoord == null || mediaCoord == null || libHooks == null || surfRt == null || store == null) {
                    return null;
                }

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

                Object pActivePage = AmppReflect.enumConstant(prioCls, "ACTIVE_PAGE");
                Object pVisible = AmppReflect.enumConstant(prioCls, "VISIBLE");
                Object mOriginalFirst = AmppReflect.enumConstant(modeCls, "ORIGINAL_FIRST");
                Object kSong = AmppReflect.enumConstant(kindCls, "SONG");
                Object kAlbum = AmppReflect.enumConstant(kindCls, "ALBUM");

                return new BridgeHandles(
                        resCoord,
                        mediaCoord,
                        libHooks,
                        surfRt,
                        store,
                        handler,
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "schedule", 3),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "ensureOverride", 4),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "effectiveAlias", 1),
                        AmppReflect.findMethodInHierarchy(resCoord.getClass(), "rememberOriginalLanguageForArtist", 2),
                        AmppReflect.findMethodInHierarchy(mediaCoord.getClass(), "entityCatalogId", 2),
                        AmppReflect.findMethodInHierarchy(mediaCoord.getClass(), "registerLibraryEntity", 6),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "enrichEntitiesForResolution", 1),
                        AmppReflect.findMethodInHierarchy(libHooks.getClass(), "applyAliasToEntityRefs", 2),
                        AmppReflect.findMethodInHierarchy(surfRt.getClass(), "markVisible", 1),
                        AmppReflect.findMethodInHierarchy(store.getClass(), "hasOriginalMetadata", 1),
                        asMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalMetadataOverrides"), store)),
                        asMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalArtistOverrides"), store)),
                        asMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "sharedOriginalArtistOverrides"), store)),
                        asMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(store.getClass(), "originalLanguageByArtistKey"), store)),
                        resolver != null ? asMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(resolver.getClass(), "cache"), resolver)) : null,
                        resolver != null ? asMap(AmppReflect.getFieldFast(AmppReflect.findFieldInHierarchy(resolver.getClass(), "originalArtistLanguageCache"), resolver)) : null,
                        pActivePage,
                        pVisible,
                        mOriginalFirst,
                        kSong,
                        kAlbum
                );
            } catch (Throwable err) {
                context.log("Failed to create BridgeHandles", err);
                return null;
            }
        }

        private static Map<?, ?> asMap(Object obj) {
            return obj instanceof Map<?, ?> ? (Map<?, ?>) obj : null;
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

        void rememberOriginalLanguageForArtist(String mediaId, String language) {
            invokeSafe(resRememberLangMethod, resolutionCoordinator, mediaId, language);
        }

        void ensureOverride(String mediaId, boolean preBind, Object priority, Object mode) {
            if (priority == null || mode == null) {
                return;
            }
            invokeSafe(resEnsureOverrideMethod, resolutionCoordinator, mediaId, preBind, priority, mode);
        }
    }
}
