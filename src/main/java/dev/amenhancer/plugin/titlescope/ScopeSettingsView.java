package dev.amenhancer.plugin.titlescope;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import dev.amenhancer.plugin.api.PluginContext;
import dev.amenhancer.plugin.api.PluginSettingsSession;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Adaptive light/dark, phone/tablet settings view for {@link TitleScopePlugin},
 * styled to match AM++'s embedded Miuix (HyperOS) settings design language.
 */
final class ScopeSettingsView {
    private ScopeSettingsView() {
    }

    static final class MiuixPalette {
        final boolean isDark;
        final int card;
        final int title;
        final int body;
        final int summary;
        final int divider;
        final int primary;
        final int switchOffTrack;
        final int switchThumb;
        final int ripple;
        final int statusOk;
        final int statusOkBg;
        final int statusMuted;
        final int statusMutedBg;

        private MiuixPalette(
                boolean isDark,
                int card,
                int title,
                int body,
                int summary,
                int divider,
                int primary,
                int switchOffTrack,
                int switchThumb,
                int ripple,
                int statusOk,
                int statusOkBg,
                int statusMuted,
                int statusMutedBg
        ) {
            this.isDark = isDark;
            this.card = card;
            this.title = title;
            this.body = body;
            this.summary = summary;
            this.divider = divider;
            this.primary = primary;
            this.switchOffTrack = switchOffTrack;
            this.switchThumb = switchThumb;
            this.ripple = ripple;
            this.statusOk = statusOk;
            this.statusOkBg = statusOkBg;
            this.statusMuted = statusMuted;
            this.statusMutedBg = statusMutedBg;
        }

        static MiuixPalette of(boolean isDark) {
            if (isDark) {
                return new MiuixPalette(
                        true,
                        0xFF1D1D1D,
                        0xFFF2F2F7,
                        0xFFEBEBF0,
                        0x80FFFFFF,
                        0x1AFFFFFF,
                        0xFF277AF7,
                        0xFF3A3A3C,
                        0xFFFFFFFF,
                        0x24FFFFFF,
                        0xFF5AD47A,
                        0x245AD47A,
                        0x80FFFFFF,
                        0x18FFFFFF
                );
            }
            return new MiuixPalette(
                    false,
                    0xFFFFFFFF,
                    0xFF000000,
                    0xFF1C1C1E,
                    0x99000000,
                    0x14000000,
                    0xFF3482FF,
                    0xFFE4E4E7,
                    0xFFFFFFFF,
                    0x14000000,
                    0xFF1E8E3E,
                    0x1A1E8E3E,
                    0x99000000,
                    0x12000000
            );
        }
    }

    static PluginSettingsSession createSession(
            Context uiContext,
            PluginContext runtime,
            AtomicReference<ScopeConfig> configRef,
            TitleScopeHooks hooks
    ) {
        ScrollContainer scroll = createScrollContainer(uiContext, runtime);
        View view = buildSettingsView(uiContext, runtime, configRef, hooks, scroll.view);
        final AtomicBoolean closed = new AtomicBoolean(false);
        return new PluginSettingsSession() {
            @Override
            public View getView() {
                return view;
            }

            @Override
            public void close() {
                if (closed.compareAndSet(false, true) && scroll.closeAction != null) {
                    scroll.closeAction.run();
                }
            }
        };
    }

    static View create(
            Context uiContext,
            PluginContext runtime,
            AtomicReference<ScopeConfig> configRef,
            TitleScopeHooks hooks
    ) {
        ScrollContainer scroll = createScrollContainer(uiContext, runtime);
        return buildSettingsView(uiContext, runtime, configRef, hooks, scroll.view);
    }

    private static View buildSettingsView(
            Context uiContext,
            PluginContext runtime,
            AtomicReference<ScopeConfig> configRef,
            TitleScopeHooks hooks,
            FrameLayout scrollContainer
    ) {
        MiuixPalette palette = MiuixPalette.of(isNightMode(uiContext));

        FrameLayout centerWrapper = new FrameLayout(uiContext);
        centerWrapper.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        int maxContentWidth = dp(uiContext, 640);
        LinearLayout contentColumn = new MaxWidthLinearLayout(uiContext, maxContentWidth);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        int hPad = dp(uiContext, 12);
        contentColumn.setPadding(hPad, dp(uiContext, 8), hPad, dp(uiContext, 24));

        FrameLayout.LayoutParams colParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
        );
        centerWrapper.addView(contentColumn, colParams);
        scrollContainer.addView(centerWrapper);

        // Top notice card (matches AM++ EmbeddedPluginManagementPage)
        LinearLayout noticeCard = createCard(uiContext, palette.card);
        TextView noticeText = new TextView(uiContext);
        noticeText.setText(
                "语言白名单、罗马音过滤与缓存过滤即时生效（若列表已渲染，切换页面或重进生效）。\n"
                        + "本插件需配合 AM++“歌曲名显示修正 -> 歌曲原地区”模式使用。"
        );
        noticeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        noticeText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        noticeText.setTextColor(palette.body);
        noticeText.setLineSpacing(dp(uiContext, 3), 1.0f);
        noticeText.setPadding(dp(uiContext, 16), dp(uiContext, 14), dp(uiContext, 16), dp(uiContext, 14));
        noticeCard.addView(noticeText);
        contentColumn.addView(noticeCard);

        // Section 1: Language allowlist
        addSectionHeader(uiContext, contentColumn, "原地区修正语言范围", palette);
        LinearLayout langCard = createCard(uiContext, palette.card);
        addSwitchRow(
                uiContext,
                langCard,
                "日语 (ja-JP)",
                "把日语罗马音歌曲名/艺人还原为日语原名",
                configRef.get().allowJapanese,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowJapanese(checked))
        );
        addDivider(uiContext, langCard, palette.divider);
        addSwitchRow(
                uiContext,
                langCard,
                "韩语 (ko-KR)",
                "关闭后跳过韩语歌曲的原地区查询与修正",
                configRef.get().allowKorean,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowKorean(checked))
        );
        addDivider(uiContext, langCard, palette.divider);
        addSwitchRow(
                uiContext,
                langCard,
                "中文 / 华语 (zh-Hans-CN)",
                "关闭后不主动将华语歌曲切换为简体中文原名",
                configRef.get().allowChinese,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowChinese(checked))
        );
        addDivider(uiContext, langCard, palette.divider);
        addSwitchRow(
                uiContext,
                langCard,
                "欧美英文原名 (en-US)",
                "将中文译名欧美艺人/标题（如布兰妮·斯皮尔斯、艾薇儿）还原为英文原名（不影响中日韩歌曲）",
                configRef.get().allowEnglish,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowEnglish(checked))
        );
        addDivider(uiContext, langCard, palette.divider);
        addSwitchRow(
                uiContext,
                langCard,
                "其他非拉丁语系",
                "泰语、俄语、阿拉伯语、印地语等其他原地区语言",
                configRef.get().allowOtherNonLatin,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowOtherNonLatin(checked))
        );
        contentColumn.addView(langCard);

        // Section 2: Trigger condition & cache filter
        addSectionHeader(uiContext, contentColumn, "触发条件与缓存过滤", palette);
        LinearLayout filterCard = createCard(uiContext, palette.card);
        addSwitchRow(
                uiContext,
                filterCard,
                "仅修正罗马音 / 拉丁标题",
                "原账号标题中已包含假名、汉字或谚文时跳过修正，仅处理纯拉丁转写标题",
                configRef.get().romajiOnly,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withRomajiOnly(checked))
        );
        addDivider(uiContext, filterCard, palette.divider);
        addSwitchRow(
                uiContext,
                filterCard,
                "还原日语中文译名",
                "仅修正罗马音开启时，对确认为日语来源的中文译名（ISRC 为 JP、艺人/专辑含假名、已知日语艺人或日语流派）仍还原为日文原名，不影响华语歌曲",
                configRef.get().restoreJapaneseHanTitles,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withRestoreJapaneseHanTitles(checked))
        );
        addDivider(uiContext, filterCard, palette.divider);
        addSwitchRow(
                uiContext,
                filterCard,
                "过滤已缓存的非白名单结果",
                "开启后，即使 SQLite 中已有之前缓存的韩语/其他语言别名也不会显示",
                configRef.get().filterCachedAliases,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withFilterCachedAliases(checked))
        );
        contentColumn.addView(filterCard);

        // Section 3: Page auto-correction optimization
        addSectionHeader(uiContext, contentColumn, "页面自动修正优化", palette);
        LinearLayout albumCard = createCard(uiContext, palette.card);
        addSwitchRow(
                uiContext,
                albumCard,
                "优化原地区模式下专辑页自动修正",
                "打开专辑页时直接放行曲目解析并即时重绑列表，联动修正专辑头及底部“更多作品 / 你可能也喜欢”等区块",
                configRef.get().optimizeAlbumPage,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeAlbumPage(checked))
        );
        addDivider(uiContext, albumCard, palette.divider);
        addSwitchRow(
                uiContext,
                albumCard,
                "优化资料库列表与最近添加自动修正",
                "进入资料库主页、最近添加、歌曲（含已下载）、专辑、艺人等列表页时，对当前屏幕可见项触发原地区解析并即时刷新显示",
                configRef.get().optimizeLibrarySongs,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeLibrarySongs(checked))
        );
        addDivider(uiContext, albumCard, palette.divider);
        addSwitchRow(
                uiContext,
                albumCard,
                "按修正后艺人名重新排序与分组",
                "在资料库-艺人页中，按修正后的艺人名称重新排序并刷新首字母分组与右侧索引栏（例如 Utada → 宇多田ヒカル 移至 Y 组）",
                configRef.get().optimizeArtistSorting,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeArtistSorting(checked))
        );
        addDivider(uiContext, albumCard, palette.divider);
        addSwitchRow(
                uiContext,
                albumCard,
                "支持搜索修正后的资料库名称",
                "在搜索页“资料库”与资料库筛选中输入修正后的歌名、艺人名或专辑名时，自动反查本地曲库并合并结果",
                configRef.get().optimizeLibrarySearch,
                palette,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeLibrarySearch(checked))
        );
        contentColumn.addView(albumCard);

        // Section 4: Runtime diagnostics card
        addSectionHeader(uiContext, contentColumn, "运行状态", palette);
        LinearLayout statusCard = createCard(uiContext, palette.card);

        LinearLayout statusHeader = new LinearLayout(uiContext);
        statusHeader.setOrientation(LinearLayout.HORIZONTAL);
        statusHeader.setGravity(Gravity.CENTER_VERTICAL);
        statusHeader.setPadding(dp(uiContext, 16), dp(uiContext, 14), dp(uiContext, 16), dp(uiContext, 14));

        TextView statusTitle = new TextView(uiContext);
        statusTitle.setText("插件运行状态");
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusTitle.setTextColor(palette.title);
        LinearLayout.LayoutParams statusTitleParams = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1.0f
        );
        statusTitleParams.rightMargin = dp(uiContext, 12);
        statusHeader.addView(statusTitle, statusTitleParams);

        boolean bridgeReady = hooks != null && hooks.isBridgeReady();
        TextView badge = new TextView(uiContext);
        badge.setText(bridgeReady ? "桥接已就绪" : "待初始化");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setTextColor(bridgeReady ? palette.statusOk : palette.statusMuted);
        badge.setPadding(dp(uiContext, 10), dp(uiContext, 4), dp(uiContext, 10), dp(uiContext, 4));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(bridgeReady ? palette.statusOkBg : palette.statusMutedBg);
        badgeBg.setCornerRadius(dp(uiContext, 12));
        badge.setBackground(badgeBg);
        statusHeader.addView(badge);
        statusCard.addView(statusHeader);

        addDivider(uiContext, statusCard, palette.divider);

        addDiagnosticRow(
                uiContext,
                statusCard,
                "宿主版本",
                runtime.getHostVersionName() + " (" + runtime.getHostVersionCode() + ") · SDK v" + PluginContext.API_VERSION,
                palette
        );
        addDivider(uiContext, statusCard, palette.divider);
        addDiagnosticRow(
                uiContext,
                statusCard,
                "已挂载 Hook",
                hooks.getInstalledHookCount()
                        + "（语言:" + hooks.getLangHookCount()
                        + " · 缓存/艺人:" + hooks.getCacheHookCount()
                        + " · 专辑:" + hooks.getAlbumHookCount()
                        + " · 资料库:" + hooks.getLibraryHookCount()
                        + " · 搜索:" + hooks.getSearchHookCount() + "）",
                palette
        );
        addDivider(uiContext, statusCard, palette.divider);
        addDiagnosticRow(
                uiContext,
                statusCard,
                "本次运行统计",
                "拦截非白名单 " + hooks.getBlockedCount()
                        + " 次 · 专辑触发 " + hooks.getAlbumTriggerCount()
                        + " 次 · 资料库刷新 " + hooks.getLibraryTriggerCount()
                        + " 次 · 搜索索引 " + hooks.getSearchIndexSize()
                        + " 条 · 搜索命中 " + hooks.getSearchHitCount() + " 次",
                palette
        );
        contentColumn.addView(statusCard);

        return scrollContainer;
    }

    private static final class ScrollContainer {
        final FrameLayout view;
        final Runnable closeAction;

        ScrollContainer(FrameLayout view, Runnable closeAction) {
            this.view = view;
            this.closeAction = closeAction;
        }
    }

    private static ScrollContainer createScrollContainer(Context uiContext, PluginContext runtime) {
        ClassLoader loader = ScopeSettingsView.class.getClassLoader();
        FrameLayout nested = tryCreateNestedScrollView(uiContext, loader, runtime);
        if (nested != null) {
            configureScrollContainer(nested);
            if (runtime != null) {
                runtime.log("ScopeSettingsView: using androidx.core.widget.NestedScrollView", null);
            }
            return new ScrollContainer(nested, null);
        }

        ScrollView scrollView = new ScrollView(uiContext);
        scrollView.setFillViewport(true);
        configureScrollContainer(scrollView);
        Runnable closeBridge = attachScrollBridgeFallback(uiContext, scrollView, loader, runtime);
        if (runtime != null) {
            runtime.log("ScopeSettingsView: NestedScrollView unavailable, using ScrollView fallback", null);
        }
        return new ScrollContainer(scrollView, closeBridge);
    }

    private static FrameLayout tryCreateNestedScrollView(
            Context uiContext,
            ClassLoader loader,
            PluginContext runtime
    ) {
        if (loader == null) {
            return null;
        }
        try {
            Class<?> cls = Class.forName("androidx.core.widget.NestedScrollView", false, loader);
            if (!FrameLayout.class.isAssignableFrom(cls)) {
                return null;
            }
            Constructor<?> ctor = cls.getConstructor(Context.class);
            FrameLayout view = (FrameLayout) ctor.newInstance(uiContext);
            try {
                Method setFillViewport = cls.getMethod("setFillViewport", boolean.class);
                setFillViewport.invoke(view, Boolean.TRUE);
            } catch (Throwable ignored) {
                // Optional best-effort configuration.
            }
            return view;
        } catch (Throwable err) {
            if (runtime != null) {
                runtime.log("ScopeSettingsView: failed to instantiate NestedScrollView", err);
            }
            return null;
        }
    }

    private static void configureScrollContainer(FrameLayout container) {
        container.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        container.setNestedScrollingEnabled(true);
        // Inherit the host MiuixTheme surface color seamlessly.
        container.setBackgroundColor(Color.TRANSPARENT);
        container.setVerticalScrollBarEnabled(false);
        // Keep clipping enabled so scrolled cards never bleed over GlassTopAppBar or the status bar.
        container.setClipToPadding(true);
        container.setClipChildren(true);
    }

    private static Runnable attachScrollBridgeFallback(
            Context uiContext,
            ScrollView scrollView,
            ClassLoader loader,
            PluginContext runtime
    ) {
        if (loader == null) {
            return () -> scrollView.setOnScrollChangeListener(null);
        }
        try {
            Class<?> bridgeCls = Class.forName("dev.amenhancer.module.ui.PluginSettingsScrollBridge", false, loader);
            Method updateSupportsScroll = bridgeCls.getMethod("updateSupportsScroll", boolean.class);
            Method report = bridgeCls.getMethod("report", float.class);
            updateSupportsScroll.invoke(null, Boolean.TRUE);
            report.invoke(null, 0f);
            final int collapsePx = Math.max(1, dp(uiContext, 64));
            final AtomicBoolean closed = new AtomicBoolean(false);
            scrollView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                if (closed.get()) {
                    return;
                }
                float fraction = Math.max(0f, Math.min(1f, scrollY / (float) collapsePx));
                try {
                    report.invoke(null, fraction);
                } catch (Throwable ignored) {
                }
            });
            return () -> {
                closed.set(true);
                scrollView.setOnScrollChangeListener(null);
            };
        } catch (Throwable err) {
            if (runtime != null) {
                runtime.log("ScopeSettingsView: PluginSettingsScrollBridge unavailable", err);
            }
            return () -> scrollView.setOnScrollChangeListener(null);
        }
    }

    private interface OnToggle {
        void onChanged(boolean checked);
    }

    static int blendColor(int fromColor, int toColor, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int a = Math.round(Color.alpha(fromColor) + (Color.alpha(toColor) - Color.alpha(fromColor)) * t);
        int r = Math.round(Color.red(fromColor) + (Color.red(toColor) - Color.red(fromColor)) * t);
        int g = Math.round(Color.green(fromColor) + (Color.green(toColor) - Color.green(fromColor)) * t);
        int b = Math.round(Color.blue(fromColor) + (Color.blue(toColor) - Color.blue(fromColor)) * t);
        return Color.argb(a, r, g, b);
    }

    private static final class MiuixSwitchView extends View {
        private final int trackWidthPx;
        private final int trackHeightPx;
        private final int thumbInsetPx;
        private final int offTrackColor;
        private final int onTrackColor;
        private final int thumbColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private boolean checked;
        private float progress;
        private ValueAnimator animator;
        private OnToggle listener;

        MiuixSwitchView(Context context, MiuixPalette palette, boolean initialChecked) {
            super(context);
            this.trackWidthPx = dp(context, 50);
            this.trackHeightPx = dp(context, 28);
            this.thumbInsetPx = dp(context, 4);
            this.offTrackColor = palette.switchOffTrack;
            this.onTrackColor = palette.primary;
            this.thumbColor = palette.switchThumb;
            this.checked = initialChecked;
            this.progress = initialChecked ? 1f : 0f;
            setClickable(false);
            setFocusable(false);
        }

        void setOnCheckedChangeListener(OnToggle listener) {
            this.listener = listener;
        }

        void toggle() {
            setChecked(!checked, true);
            if (listener != null) {
                listener.onChanged(checked);
            }
        }

        void setChecked(boolean targetChecked, boolean animate) {
            if (checked == targetChecked && animator == null) {
                return;
            }
            checked = targetChecked;
            float targetProgress = targetChecked ? 1f : 0f;
            cancelAnimator();
            if (!animate || !isAttachedToWindow()) {
                progress = targetProgress;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(progress, targetProgress);
            animator.setDuration(180L);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(anim -> {
                Object value = anim.getAnimatedValue();
                if (value instanceof Float) {
                    progress = (Float) value;
                    invalidate();
                }
            });
            animator.start();
        }

        private void cancelAnimator() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(trackWidthPx, trackHeightPx);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float radius = trackHeightPx / 2f;
            trackRect.set(0f, 0f, trackWidthPx, trackHeightPx);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(blendColor(offTrackColor, onTrackColor, progress));
            canvas.drawRoundRect(trackRect, radius, radius, paint);

            float thumbDiameter = trackHeightPx - thumbInsetPx * 2f;
            float thumbRadius = thumbDiameter / 2f;
            float minCx = thumbInsetPx + thumbRadius;
            float maxCx = trackWidthPx - thumbInsetPx - thumbRadius;
            float cx = minCx + (maxCx - minCx) * progress;
            float cy = trackHeightPx / 2f;
            paint.setColor(thumbColor);
            canvas.drawCircle(cx, cy, thumbRadius, paint);
        }
    }

    private static void updateConfig(
            Context uiContext,
            PluginContext runtime,
            AtomicReference<ScopeConfig> configRef,
            TitleScopeHooks hooks,
            ScopeConfig updated
    ) {
        configRef.set(updated);
        if (hooks != null) {
            hooks.onConfigChanged();
        }
        File dataDir = runtime.getDataDirectory();
        try {
            ScopeConfig.save(dataDir, updated);
        } catch (Throwable err) {
            runtime.log("Failed to save plugin config", err);
            Toast.makeText(uiContext, "配置保存失败: " + err.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean isNightMode(Context context) {
        int mask = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    private static void addSectionHeader(
            Context context,
            LinearLayout parent,
            String title,
            MiuixPalette palette
    ) {
        TextView header = new TextView(context);
        header.setText(title);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.setTextColor(palette.summary);
        header.setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 8));
        parent.addView(header);
    }

    private static LinearLayout createCard(Context context, int bgColor) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(context, 16));
        card.setBackground(bg);
        card.setClipToOutline(true);
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return card;
    }

    private static void addDivider(Context context, LinearLayout card, int color) {
        View divider = new View(context);
        divider.setBackgroundColor(color);
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, Math.round(0.75f * density))
        );
        params.leftMargin = dp(context, 16);
        params.rightMargin = dp(context, 16);
        card.addView(divider, params);
    }

    private static void addSwitchRow(
            Context context,
            LinearLayout card,
            String title,
            String summary,
            boolean initialValue,
            MiuixPalette palette,
            OnToggle onToggle
    ) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(context, 56));
        row.setClickable(true);
        row.setFocusable(true);
        int hPad = dp(context, 16);
        int vPad = dp(context, 15);
        row.setPadding(hPad, vPad, hPad, vPad);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(palette.ripple),
                null,
                new ColorDrawable(Color.WHITE)
        ));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1.0f
        );
        textParams.rightMargin = dp(context, 16);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setTextColor(palette.title);
        textCol.addView(titleView);

        TextView summaryView = new TextView(context);
        summaryView.setText(summary);
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        summaryView.setTextColor(palette.summary);
        summaryView.setLineSpacing(dp(context, 2), 1.0f);
        summaryView.setPadding(0, dp(context, 3), 0, 0);
        textCol.addView(summaryView);

        MiuixSwitchView toggle = new MiuixSwitchView(context, palette, initialValue);
        toggle.setOnCheckedChangeListener(onToggle);

        row.setOnClickListener(v -> toggle.toggle());
        row.addView(textCol, textParams);
        row.addView(toggle);
        card.addView(row);
    }

    private static void addDiagnosticRow(
            Context context,
            LinearLayout card,
            String label,
            String value,
            MiuixPalette palette
    ) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));

        TextView labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        labelView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelView.setTextColor(palette.summary);
        row.addView(labelView);

        TextView valueView = new TextView(context);
        valueView.setText(value);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        valueView.setTextColor(palette.body);
        valueView.setLineSpacing(dp(context, 2), 1.0f);
        valueView.setPadding(0, dp(context, 3), 0, 0);
        row.addView(valueView);

        card.addView(row);
    }

    private static final class MaxWidthLinearLayout extends LinearLayout {
        private final int maxWidthPx;

        MaxWidthLinearLayout(Context context, int maxWidthPx) {
            super(context);
            this.maxWidthPx = maxWidthPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int measuredWidth = MeasureSpec.getSize(widthMeasureSpec);
            if (maxWidthPx > 0 && measuredWidth > maxWidthPx) {
                int mode = MeasureSpec.getMode(widthMeasureSpec);
                widthMeasureSpec = MeasureSpec.makeMeasureSpec(maxWidthPx, mode);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    private static int dp(Context context, int value) {
        float density = context.getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
