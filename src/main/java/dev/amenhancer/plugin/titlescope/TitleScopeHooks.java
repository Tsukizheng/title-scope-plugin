package dev.amenhancer.plugin.titlescope;

import dev.amenhancer.plugin.api.AmppPlugin;
import dev.amenhancer.plugin.api.PluginCall;
import dev.amenhancer.plugin.api.PluginContext;
import dev.amenhancer.plugin.api.PluginHook;
import dev.amenhancer.plugin.api.PluginObservation;
import dev.amenhancer.plugin.api.PluginObserver;
import dev.amenhancer.plugin.api.PluginRegistration;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Installs AM++ internal metadata hooks to enforce user-defined title-correction scope
 * and optimize album-page original-region resolution.
 */
final class TitleScopeHooks {
    private static final String CLS_CATALOG_RESOLVER =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver";
    private static final String CLS_CATALOG_RESOLVER_COMPANION =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$Companion";
    private static final String CLS_REQUEST_PRIORITY =
            "io.github.proify.lyricon.amprovider.xposed.AppleInternalCatalogResolver$RequestPriority";
    private static final String CLS_ORIGINAL_POLICY =
            "com.juren233.hyperlyricsenhanced.common.lyric.AppleOriginalMetadataPolicy";
    private static final String CLS_RESOLUTION_ENGINE =
            "io.github.proify.lyricon.amprovider.xposed.AppleMetadataResolutionEngine";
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
    private static final String CLS_ORIGINAL_RESOLUTION_MODE =
            "io.github.proify.lyricon.amprovider.xposed.InAppOriginalResolutionMode";
    private static final String CLS_ALBUM_PAGE_CONTROLLER =
            "com.apple.android.music.collection.mediaapi.controller.AlbumPageController";

    private static final long ALBUM_ACTIVITY_WINDOW_MS = 15_000L;

    private final PluginContext context;
    private final AtomicReference<ScopeConfig> configRef;
    private final List<PluginRegistration> registrations = new ArrayList<>();

    private final Set<Object> attachedAlbumControllers =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final AtomicInteger activeAlbumControllerCount = new AtomicInteger(0);
    private final AtomicLong lastAlbumInteractionMs = new AtomicLong(0L);

    private final Map<String, String> trackToAlbumMediaId = new ConcurrentHashMap<>();
    private final Set<String> triggeredAlbumHeaderIds = ConcurrentHashMap.newKeySet();
    private volatile WeakReference<Object> resolutionCoordinatorRef = new WeakReference<>(null);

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

    void installAll() {
        ClassLoader amppLoader = AmppPlugin.class.getClassLoader();
        ClassLoader hostLoader = context.getHostClassLoader();

        installLanguageAllowlistHooks(amppLoader);
        installRomajiPolicyHooks(amppLoader);
        installCachedAliasAndArtistFilterHooks(amppLoader);
        installAlbumOptimizationHooks(amppLoader, hostLoader);

        context.log(
                "TitleScopeHooks installed total=" + getInstalledHookCount()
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
        attachedAlbumControllers.clear();
        trackToAlbumMediaId.clear();
        triggeredAlbumHeaderIds.clear();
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

    private boolean isAliasObjectAllowed(ScopeConfig cfg, Object alias) {
        if (alias == null) {
            return true;
        }
        String language = AmppReflect.readStringProperty(alias, "getLanguage", "language");
        String title = AmppReflect.readStringProperty(alias, "getTitle", "title");
        String artist = AmppReflect.readStringProperty(alias, "getArtist", "artist");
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
                "knownLanguageTagsForGenre",
                "languageTagsForIsrc",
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
                            List<Object> filtered = new ArrayList<>(rawList.size());
                            for (Object item : rawList) {
                                if (item != null && cfg.isLanguageAllowed(item.toString())) {
                                    filtered.add(item);
                                }
                            }
                            if (filtered.size() != rawList.size()) {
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
        String[] methods = {
                "shouldProbeCjkOriginalMetadata",
                "shouldResolveCjkOriginalMetadata"
        };
        for (String name : methods) {
            for (Method m : AmppReflect.findMethods(policyCls, name, 4)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null) {
                                return;
                            }
                            if (!Boolean.TRUE.equals(call.getResult())) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 2) {
                                return;
                            }
                            String title = args[1] instanceof String ? (String) args[1] : null;
                            ScopeConfig cfg = configRef.get();
                            if (!cfg.shouldCorrectTitle(title)) {
                                blockedCount.incrementAndGet();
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
    }

    private void installCachedAliasAndArtistFilterHooks(ClassLoader amppLoader) {
        Class<?> engineCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_ENGINE);
        if (engineCls != null) {
            for (Method m : AmppReflect.findMethods(engineCls, "selectEffectiveMetadataAlias", 7)) {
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
                            Object[] args = call.getArguments();
                            if (args == null || args.length == 0 || !Boolean.TRUE.equals(args[0])) {
                                return;
                            }
                            Object alias = call.getResult();
                            if (alias != null && !isAliasObjectAllowed(cfg, alias)) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("selectEffectiveMetadataAlias filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }

            for (Method m : AmppReflect.findMethods(engineCls, "selectIndependentArtistAlias", 4)) {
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
                            Object[] args = call.getArguments();
                            if (args == null || args.length == 0 || !Boolean.TRUE.equals(args[0])) {
                                return;
                            }
                            Object alias = call.getResult();
                            if (alias != null && !isAliasObjectAllowed(cfg, alias)) {
                                blockedCount.incrementAndGet();
                                call.returnResult(null);
                            }
                        } catch (Throwable err) {
                            context.log("selectIndependentArtistAlias filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }
        } else {
            context.log("Target not found: " + CLS_RESOLUTION_ENGINE, null);
        }

        Class<?> coordinatorCls = AmppReflect.loadClassOrNull(amppLoader, CLS_RESOLUTION_COORDINATOR);
        if (coordinatorCls != null) {
            for (Method m : AmppReflect.findMethods(coordinatorCls, "effectiveAlias", 1)) {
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
                            Object alias = call.getResult();
                            if (alias != null && !isAliasObjectAllowed(cfg, alias)) {
                                blockedCount.incrementAndGet();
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

        Class<?> storeCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_STORE);
        if (storeCls != null) {
            String[] aliasMethods = {"originalMetadata", "originalArtist", "sharedOriginalArtist"};
            for (String methodName : aliasMethods) {
                for (Method m : AmppReflect.findMethods(storeCls, methodName, 1)) {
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
                                Object alias = call.getResult();
                                if (alias != null && !isAliasObjectAllowed(cfg, alias)) {
                                    blockedCount.incrementAndGet();
                                    call.returnResult(null);
                                }
                            } catch (Throwable err) {
                                context.log("OverrideStore alias filter error", err);
                            }
                        }
                    })) {
                        cacheHookCount++;
                    }
                }
            }

            for (Method m : AmppReflect.findMethods(storeCls, "originalLanguage", 1)) {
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
                            context.log("OverrideStore language filter error", err);
                        }
                    }
                })) {
                    cacheHookCount++;
                }
            }
        }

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
    }

    private void installAlbumOptimizationHooks(ClassLoader amppLoader, ClassLoader hostLoader) {
        Class<?> policiesCls = AmppReflect.loadClassOrNull(amppLoader, CLS_METADATA_POLICIES_KT);
        Class<?> priorityEnumCls = AmppReflect.loadClassOrNull(amppLoader, CLS_REQUEST_PRIORITY);

        if (policiesCls != null) {
            for (Method m : AmppReflect.findMethods(policiesCls, "shouldResolveMetadataFromGetter", 1)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            if (Boolean.TRUE.equals(call.getResult())) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 1 || !(args[0] instanceof Enum<?>)) {
                                return;
                            }
                            String priorityName = ((Enum<?>) args[0]).name();
                            if ("VISIBLE".equals(priorityName) || "ACTIVE_PAGE".equals(priorityName)
                                    || ("BACKGROUND".equals(priorityName) && isAlbumPageRecentlyActive())) {
                                albumTriggerCount.incrementAndGet();
                                call.returnResult(Boolean.TRUE);
                            }
                        } catch (Throwable err) {
                            context.log("shouldResolveMetadataFromGetter hook error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }

            for (Method m : AmppReflect.findMethods(policiesCls, "shouldRefreshInAppSurface", 3)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void after(PluginCall call) {
                        try {
                            if (call.getThrowable() != null || !configRef.get().optimizeAlbumPage) {
                                return;
                            }
                            if (!Boolean.TRUE.equals(call.getResult()) && isAlbumPageRecentlyActive()) {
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
                            if (!Boolean.TRUE.equals(call.getResult()) && isAlbumPageRecentlyActive()) {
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
        if (coordinatorCls != null && priorityEnumCls != null) {
            for (Method m : AmppReflect.findMethods(coordinatorCls, "schedule", 3)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
                            if (call.getReceiver() != null) {
                                resolutionCoordinatorRef = new WeakReference<>(call.getReceiver());
                            }
                            if (!configRef.get().optimizeAlbumPage || !isAlbumPageRecentlyActive()) {
                                return;
                            }
                            Object[] args = call.getArguments();
                            if (args == null || args.length < 2 || !(args[1] instanceof Enum<?>)) {
                                return;
                            }
                            if ("BACKGROUND".equals(((Enum<?>) args[1]).name())) {
                                Object activePage = AmppReflect.enumConstant(priorityEnumCls, "ACTIVE_PAGE");
                                if (activePage != null) {
                                    args[1] = activePage;
                                    albumTriggerCount.incrementAndGet();
                                }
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
                            if (args == null || args.length < 3) {
                                return;
                            }
                            String pageType = args[2] instanceof String ? (String) args[2] : null;
                            if (!"album".equals(pageType)) {
                                return;
                            }
                            lastAlbumInteractionMs.set(System.currentTimeMillis());
                            albumTriggerCount.incrementAndGet();
                            Object controller = args[0];
                            Object receiver = call.getReceiver();
                            String albumMediaId = resolveAlbumMediaIdFromCollectionHooks(receiver, controller);
                            if (albumMediaId != null && args[1] instanceof Collection<?>) {
                                for (Object idObj : (Collection<?>) args[1]) {
                                    if (idObj != null) {
                                        trackToAlbumMediaId.put(idObj.toString(), albumMediaId);
                                    }
                                }
                            }
                        } catch (Throwable err) {
                            context.log("schedulePageMetadataResolution observe error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }

        Class<?> appCoordCls = AmppReflect.loadClassOrNull(amppLoader, CLS_OVERRIDE_APP_COORDINATOR);
        if (appCoordCls != null) {
            for (Method m : AmppReflect.findMethods(appCoordCls, "apply", 8)) {
                if (registerHook(m, new PluginHook() {
                    @Override
                    public void before(PluginCall call) {
                        try {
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
                            if (originalMetadata && alias != null && !isAliasObjectAllowed(cfg, alias)) {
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
                            Object receiver = call.getReceiver();
                            if (receiver == null) {
                                return;
                            }
                            Object coordinator = AmppReflect.getFieldOrNull(receiver, "resolutionCoordinator");
                            if (coordinator != null) {
                                resolutionCoordinatorRef = new WeakReference<>(coordinator);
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
                            String albumMediaId = trackToAlbumMediaId.get(mediaId);
                            if (albumMediaId == null || albumMediaId.equals(mediaId)) {
                                return;
                            }
                            String language = AmppReflect.readStringProperty(alias, "getLanguage", "language");
                            if (!configRef.get().isLanguageAllowed(language)) {
                                return;
                            }
                            maybeTriggerAlbumHeaderResolution(coordinator, receiver, albumMediaId, language);
                        } catch (Throwable err) {
                            context.log("Album header optimize error", err);
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }

        // Track Apple Music's AlbumPageController attach/detach lifecycle (fail-open across host updates).
        Class<?> albumControllerCls = AmppReflect.loadClassOrNull(hostLoader, CLS_ALBUM_PAGE_CONTROLLER);
        if (albumControllerCls != null) {
            for (Method m : AmppReflect.findMethods(albumControllerCls, "onAttachedToRecyclerView", 1)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void after(PluginObservation call) {
                        try {
                            Object controller = call.getReceiver();
                            if (controller != null && attachedAlbumControllers.add(controller)) {
                                activeAlbumControllerCount.set(attachedAlbumControllers.size());
                                lastAlbumInteractionMs.set(System.currentTimeMillis());
                                albumTriggerCount.incrementAndGet();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
            for (Method m : AmppReflect.findMethods(albumControllerCls, "onDetachedFromRecyclerView", 1)) {
                if (registerObserve(m, new PluginObserver() {
                    @Override
                    public void before(PluginObservation call) {
                        try {
                            Object controller = call.getReceiver();
                            if (controller != null && attachedAlbumControllers.remove(controller)) {
                                activeAlbumControllerCount.set(attachedAlbumControllers.size());
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                })) {
                    albumHookCount++;
                }
            }
        }
    }

    private boolean isAlbumPageRecentlyActive() {
        if (activeAlbumControllerCount.get() > 0) {
            return true;
        }
        long last = lastAlbumInteractionMs.get();
        return last > 0L && (System.currentTimeMillis() - last) <= ALBUM_ACTIVITY_WINDOW_MS;
    }

    private String resolveAlbumMediaIdFromCollectionHooks(Object collectionHooks, Object controller) {
        if (collectionHooks == null || controller == null) {
            return null;
        }
        Object mapObj = AmppReflect.getFieldOrNull(collectionHooks, "albumPageBuildData");
        if (!(mapObj instanceof Map<?, ?>)) {
            return null;
        }
        Object buildData = ((Map<?, ?>) mapObj).get(controller);
        if (buildData == null) {
            return null;
        }
        return AmppReflect.readStringProperty(buildData, "getMediaId", "mediaId");
    }

    private void maybeTriggerAlbumHeaderResolution(
            Object coordinator,
            Object overrideAppCoordinator,
            String albumMediaId,
            String language
    ) {
        if (coordinator == null || albumMediaId == null || !triggeredAlbumHeaderIds.add(albumMediaId)) {
            return;
        }
        Object metadataStore = AmppReflect.getFieldOrNull(overrideAppCoordinator, "metadataStore");
        if (metadataStore != null) {
            Method hasOriginal = AmppReflect.findMethod(metadataStore.getClass(), "hasOriginalMetadata", 1);
            if (hasOriginal != null) {
                try {
                    if (Boolean.TRUE.equals(hasOriginal.invoke(metadataStore, albumMediaId))) {
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        // Propagate confirmed track language to the album if possible, then request VISIBLE/ORIGINAL_FIRST override.
        if (language != null && !language.trim().isEmpty()) {
            Method rememberLang = AmppReflect.findMethod(
                    coordinator.getClass(), "rememberOriginalLanguageForArtist", 2);
            if (rememberLang != null) {
                try {
                    rememberLang.invoke(coordinator, albumMediaId, language);
                } catch (Throwable ignored) {
                }
            }
        }

        ClassLoader amppLoader = coordinator.getClass().getClassLoader();
        Class<?> priorityEnumCls = AmppReflect.loadClassOrNull(amppLoader, CLS_REQUEST_PRIORITY);
        Class<?> modeEnumCls = AmppReflect.loadClassOrNull(amppLoader, CLS_ORIGINAL_RESOLUTION_MODE);
        Object visiblePriority = AmppReflect.enumConstant(priorityEnumCls, "VISIBLE");
        Object originalFirstMode = AmppReflect.enumConstant(modeEnumCls, "ORIGINAL_FIRST");
        if (visiblePriority == null || originalFirstMode == null) {
            return;
        }

        Method ensureOverride = AmppReflect.findMethod(coordinator.getClass(), "ensureOverride", 4);
        if (ensureOverride != null) {
            try {
                albumTriggerCount.incrementAndGet();
                ensureOverride.invoke(coordinator, albumMediaId, Boolean.FALSE, visiblePriority, originalFirstMode);
            } catch (Throwable err) {
                context.log("Trigger album header override error", err);
            }
        }
    }
}
