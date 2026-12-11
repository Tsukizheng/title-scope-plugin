package dev.amenhancer.plugin.titlescope;

import android.content.Context;
import android.view.View;

import dev.amenhancer.plugin.api.AmppPlugin;
import dev.amenhancer.plugin.api.PluginContext;
import dev.amenhancer.plugin.api.PluginSettingsSession;

import java.util.concurrent.atomic.AtomicReference;

/**
 * AM++ plugin entry point for customizing title correction scope and optimizing album-page correction.
 */
public final class TitleScopePlugin extends AmppPlugin {
    private PluginContext runtime;
    private final AtomicReference<ScopeConfig> configRef = new AtomicReference<>(ScopeConfig.defaults());
    private TitleScopeHooks hooks;

    @Override
    public void onLoad(PluginContext context) {
        this.runtime = context;
        ScopeConfig loaded = ScopeConfig.load(context.getDataDirectory());
        configRef.set(loaded);

        TitleScopeHooks titleHooks = new TitleScopeHooks(context, configRef);
        titleHooks.installAll();
        this.hooks = titleHooks;

        context.onClose(titleHooks::closeAll);
    }

    @Override
    public void onStart() {
        if (runtime != null) {
            ScopeConfig cfg = configRef.get();
            runtime.log(
                    "TitleScopePlugin started (ja=" + cfg.allowJapanese
                            + ", ko=" + cfg.allowKorean
                            + ", zh=" + cfg.allowChinese
                            + ", romajiOnly=" + cfg.romajiOnly
                            + ", optimizeAlbum=" + cfg.optimizeAlbumPage + ")",
                    null
            );
        }
    }

    @Override
    public void onStop() {
        if (runtime != null) {
            runtime.log("TitleScopePlugin stopped", null);
        }
    }

    @Override
    public PluginSettingsSession createSettings(Context context) {
        final View view = ScopeSettingsView.create(context, runtime, configRef, hooks);
        return new PluginSettingsSession() {
            @Override
            public View getView() {
                return view;
            }

            @Override
            public void close() {
                // No background tasks or listeners bound to the settings session.
            }
        };
    }
}
