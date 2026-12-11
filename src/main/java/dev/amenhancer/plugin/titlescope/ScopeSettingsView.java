package dev.amenhancer.plugin.titlescope;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import dev.amenhancer.plugin.api.PluginContext;

import java.io.File;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Adaptive light/dark, phone/tablet settings view for {@link TitleScopePlugin}.
 */
final class ScopeSettingsView {
    private ScopeSettingsView() {
    }

    static View create(
            Context uiContext,
            PluginContext runtime,
            AtomicReference<ScopeConfig> configRef,
            TitleScopeHooks hooks
    ) {
        boolean isDark = isNightMode(uiContext);
        int bgColor = isDark ? Color.parseColor("#121212") : Color.parseColor("#F5F5F7");
        int cardColor = isDark ? Color.parseColor("#1E1E20") : Color.parseColor("#FFFFFF");
        int titleColor = isDark ? Color.parseColor("#F2F2F7") : Color.parseColor("#1C1C1E");
        int summaryColor = isDark ? Color.parseColor("#A1A1AA") : Color.parseColor("#6E6E73");
        int sectionColor = isDark ? Color.parseColor("#8E8E93") : Color.parseColor("#6E6E73");
        int dividerColor = isDark ? Color.parseColor("#2C2C2E") : Color.parseColor("#E5E5EA");

        ScrollView scrollView = new ScrollView(uiContext);
        scrollView.setNestedScrollingEnabled(true);
        scrollView.setBackgroundColor(bgColor);
        scrollView.setFillViewport(true);

        FrameLayout centerWrapper = new FrameLayout(uiContext);
        centerWrapper.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        LinearLayout contentColumn = new LinearLayout(uiContext);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        int hPad = dp(uiContext, 16);
        int vPad = dp(uiContext, 12);
        contentColumn.setPadding(hPad, vPad, hPad, dp(uiContext, 28));

        int maxContentWidth = dp(uiContext, 600);
        int screenWidth = uiContext.getResources().getDisplayMetrics().widthPixels;
        FrameLayout.LayoutParams colParams = new FrameLayout.LayoutParams(
                Math.min(screenWidth, maxContentWidth),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
        );
        centerWrapper.addView(contentColumn, colParams);
        scrollView.addView(centerWrapper);

        // Section 1: Language allowlist
        addSectionHeader(uiContext, contentColumn, "原地区修正语言范围", sectionColor);
        LinearLayout langCard = createCard(uiContext, cardColor);
        addSwitchRow(
                uiContext,
                langCard,
                "日语 (ja-JP)",
                "把日语罗马音歌曲名/艺人还原为日语原名",
                configRef.get().allowJapanese,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowJapanese(checked))
        );
        addDivider(uiContext, langCard, dividerColor);
        addSwitchRow(
                uiContext,
                langCard,
                "韩语 (ko-KR)",
                "关闭后跳过韩语歌曲的原地区查询与修正",
                configRef.get().allowKorean,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowKorean(checked))
        );
        addDivider(uiContext, langCard, dividerColor);
        addSwitchRow(
                uiContext,
                langCard,
                "中文 / 华语 (zh-Hans-CN)",
                "关闭后不主动将华语歌曲切换为简体中文原名",
                configRef.get().allowChinese,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowChinese(checked))
        );
        addDivider(uiContext, langCard, dividerColor);
        addSwitchRow(
                uiContext,
                langCard,
                "欧美英文原名 (en-US)",
                "将中文译名欧美艺人/标题（如布兰妮·斯皮尔斯、艾薇儿）还原为英文原名（不影响中日韩歌曲）",
                configRef.get().allowEnglish,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowEnglish(checked))
        );
        addDivider(uiContext, langCard, dividerColor);
        addSwitchRow(
                uiContext,
                langCard,
                "其他非拉丁语系",
                "泰语、俄语、阿拉伯语、印地语等其他原地区语言",
                configRef.get().allowOtherNonLatin,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withAllowOtherNonLatin(checked))
        );
        contentColumn.addView(langCard);

        // Section 2: Trigger condition & cache filter
        addSectionHeader(uiContext, contentColumn, "触发条件与缓存过滤", sectionColor);
        LinearLayout filterCard = createCard(uiContext, cardColor);
        addSwitchRow(
                uiContext,
                filterCard,
                "仅修正罗马音 / 拉丁标题",
                "原账号标题中已包含假名、汉字或谚文时跳过修正，仅处理纯拉丁转写标题",
                configRef.get().romajiOnly,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withRomajiOnly(checked))
        );
        addDivider(uiContext, filterCard, dividerColor);
        addSwitchRow(
                uiContext,
                filterCard,
                "过滤已缓存的非白名单结果",
                "开启后，即使 SQLite 中已有之前缓存的韩语/其他语言别名也不会显示",
                configRef.get().filterCachedAliases,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withFilterCachedAliases(checked))
        );
        contentColumn.addView(filterCard);

        // Section 3: Page auto-correction optimization
        addSectionHeader(uiContext, contentColumn, "页面自动修正优化", sectionColor);
        LinearLayout albumCard = createCard(uiContext, cardColor);
        addSwitchRow(
                uiContext,
                albumCard,
                "优化原地区模式下专辑页自动修正",
                "打开专辑页时直接放行曲目解析并即时重绑列表，同时根据已确认曲目联动修正专辑标题",
                configRef.get().optimizeAlbumPage,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeAlbumPage(checked))
        );
        addDivider(uiContext, albumCard, dividerColor);
        addSwitchRow(
                uiContext,
                albumCard,
                "优化资料库歌曲列表自动修正",
                "进入资料库-歌曲（含已下载歌曲）等列表页时，仅对当前屏幕可见曲目触发原地区解析并即时刷新显示",
                configRef.get().optimizeLibrarySongs,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeLibrarySongs(checked))
        );
        addDivider(uiContext, albumCard, dividerColor);
        addSwitchRow(
                uiContext,
                albumCard,
                "支持搜索修正后的资料库名称",
                "在搜索页“资料库”与资料库筛选中输入修正后的歌名、艺人名或专辑名时，自动反查本地曲库并合并结果",
                configRef.get().optimizeLibrarySearch,
                titleColor,
                summaryColor,
                checked -> updateConfig(uiContext, runtime, configRef, hooks, configRef.get().withOptimizeLibrarySearch(checked))
        );
        contentColumn.addView(albumCard);

        // Footer info
        TextView footer = new TextView(uiContext);
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.setTextColor(summaryColor);
        footer.setPadding(dp(uiContext, 8), dp(uiContext, 16), dp(uiContext, 8), 0);
        footer.setText(
                "说明：语言白名单、罗马音过滤与缓存过滤即时生效（若列表已渲染，切换页面或重进生效）。"
                        + "本插件配合 AM++“歌曲名显示修正 -> 歌曲原地区”模式使用。\n"
                        + "宿主版本：" + runtime.getHostVersionName() + " (" + runtime.getHostVersionCode() + ")"
                        + " · 桥接状态：" + (hooks.isBridgeReady() ? "已就绪" : "待初始化") + "\n"
                        + "已挂载 Hook：" + hooks.getInstalledHookCount()
                        + "（语言:" + hooks.getLangHookCount()
                        + " · 缓存/艺人:" + hooks.getCacheHookCount()
                        + " · 专辑:" + hooks.getAlbumHookCount()
                        + " · 资料库:" + hooks.getLibraryHookCount()
                        + " · 搜索:" + hooks.getSearchHookCount() + "）\n"
                        + "本次运行统计：拦截非白名单 " + hooks.getBlockedCount()
                        + " 次 · 专辑触发 " + hooks.getAlbumTriggerCount()
                        + " 次 · 资料库刷新 " + hooks.getLibraryTriggerCount()
                        + " 次 · 搜索索引 " + hooks.getSearchIndexSize()
                        + " 条 · 搜索关联命中 " + hooks.getSearchHitCount() + " 次"
        );
        contentColumn.addView(footer);

        return scrollView;
    }

    private interface OnToggle {
        void onChanged(boolean checked);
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

    private static void addSectionHeader(Context context, LinearLayout parent, String title, int color) {
        TextView header = new TextView(context);
        header.setText(title);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setTextColor(color);
        header.setPadding(dp(context, 8), dp(context, 14), dp(context, 8), dp(context, 6));
        parent.addView(header);
    }

    private static LinearLayout createCard(Context context, int bgColor) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(context, 14));
        card.setBackground(bg);
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return card;
    }

    private static void addDivider(Context context, LinearLayout card, int color) {
        View divider = new View(context);
        divider.setBackgroundColor(color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(context, 1) / 2)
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
            int titleColor,
            int summaryColor,
            OnToggle onToggle
    ) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int hPad = dp(context, 16);
        int vPad = dp(context, 14);
        row.setPadding(hPad, vPad, hPad, vPad);

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1.0f
        );
        textParams.rightMargin = dp(context, 12);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setTextColor(titleColor);
        textCol.addView(titleView);

        TextView summaryView = new TextView(context);
        summaryView.setText(summary);
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        summaryView.setTextColor(summaryColor);
        summaryView.setPadding(0, dp(context, 3), 0, 0);
        textCol.addView(summaryView);

        Switch toggle = new Switch(context);
        toggle.setChecked(initialValue);
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> onToggle.onChanged(isChecked));

        row.setOnClickListener(v -> toggle.toggle());
        row.addView(textCol, textParams);
        row.addView(toggle);
        card.addView(row);
    }

    private static int dp(Context context, int value) {
        float density = context.getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
