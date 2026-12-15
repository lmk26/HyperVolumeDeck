package io.github.lmk26.hypervolumedeck.hook;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Module options published by the settings app. Values are read once from the
 * module provider and kept in sync through its change broadcast.
 */
final class HyperVolumeDeckSettings {
    static final String ACTION_CONFIG_CHANGED =
            "io.github.lmk26.hypervolumedeck.action.CONFIG_CHANGED";
    static final String EXTRA_MODULE_ENABLED = "module_enabled";
    static final String EXTRA_CYCLE_INCLUDE_OFF = "cycle_include_off";
    static final String EXTRA_ISLAND_NOTIFICATION = "island_notification";
    static final String EXTRA_APP_VOLUME_ENTRY = "app_volume_entry";
    static final String EXTRA_COMPONENT_ORDER = "component_order";
    static final String EXTRA_PANEL_VERTICAL_POSITION = "panel_vertical_position";
    static final String EXTRA_PANEL_TIMEOUT_SECONDS = "panel_timeout_seconds";

    static final String COMPONENT_APP_VOLUME = "app_volume";
    static final String COMPONENT_VOLUME = "volume";
    static final String COMPONENT_SILENT = "silent";
    static final String COMPONENT_DND = "dnd";
    static final String COMPONENT_ANC = "anc";

    private static final List<String> DEFAULT_COMPONENTS = Collections.unmodifiableList(
            Arrays.asList(
                    COMPONENT_APP_VOLUME,
                    COMPONENT_VOLUME,
                    COMPONENT_SILENT,
                    COMPONENT_DND,
                    COMPONENT_ANC
            ));

    static final int UNSET_VERTICAL_POSITION = -1;
    static final int UNSET_TIMEOUT_SECONDS = -1;

    private static final Uri CONFIG_URI = Uri.parse(
            "content://io.github.lmk26.hypervolumedeck.config");
    private static final String METHOD_GET = "get";

    private static volatile Context appContext;
    private static final CopyOnWriteArrayList<Runnable> changeListeners =
            new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long[] RETRY_DELAYS_MS = {1000, 3000, 10000};
    private static boolean observing;
    private static boolean loading;
    private static boolean loaded;
    private static volatile boolean moduleEnabled = true;
    private static volatile boolean cycleIncludeOff;
    private static volatile boolean islandNotification = true;
    private static volatile boolean appVolumeEntry = true;
    private static volatile List<String> componentOrder = DEFAULT_COMPONENTS;
    private static volatile int panelVerticalPosition = UNSET_VERTICAL_POSITION;
    private static volatile int panelTimeoutSeconds = UNSET_TIMEOUT_SECONDS;

    private HyperVolumeDeckSettings() {
    }

    static void attach(Context context, Runnable onChanged) {
        if (context != null && appContext == null) {
            Context application = context.getApplicationContext();
            appContext = application == null ? context : application;
        }
        if (onChanged != null) {
            changeListeners.addIfAbsent(onChanged);
        }
        MAIN.post(() -> {
            registerReceiver();
            loadIfUnlocked(0);
        });
    }

    static void addListener(Runnable listener) {
        if (listener != null) {
            changeListeners.addIfAbsent(listener);
        }
    }

    static boolean moduleEnabled() {
        return moduleEnabled;
    }

    static boolean cycleIncludesOff() {
        return cycleIncludeOff;
    }

    /** 切换降噪 / 通透时是否显示超级岛提示。 */
    static boolean islandNotification() {
        return islandNotification;
    }

    /** 是否在音量面板显示分应用音量入口（有应用发声时才出现）。 */
    static boolean appVolumeEntryEnabled() {
        return appVolumeEntry;
    }

    static List<String> componentOrder() {
        return componentOrder;
    }

    static boolean hasCustomPanelVerticalPosition() {
        return panelVerticalPosition >= 0;
    }

    static int panelVerticalPosition() {
        return panelVerticalPosition;
    }

    static boolean hasCustomPanelTimeout() {
        return panelTimeoutSeconds >= 1;
    }

    static int panelTimeoutSeconds() {
        return panelTimeoutSeconds;
    }

    private static void registerReceiver() {
        if (observing) {
            return;
        }
        Context context = appContext;
        if (context == null) {
            return;
        }
        try {
            IntentFilter filter = new IntentFilter(ACTION_CONFIG_CHANGED);
            filter.addAction(Intent.ACTION_USER_UNLOCKED);
            context.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context receiverContext, Intent intent) {
                    String action = intent == null ? null : intent.getAction();
                    if (Intent.ACTION_USER_UNLOCKED.equals(action)) {
                        loadIfUnlocked(0);
                    } else if (ACTION_CONFIG_CHANGED.equals(action) && intent.getExtras() != null) {
                        applyOptions(intent.getExtras());
                    }
                }
            }, filter, Context.RECEIVER_EXPORTED);
            observing = true;
        } catch (Throwable error) {
            HookLog.w("failed to observe module options", error);
        }
    }

    // SystemUI 可能在首次解锁前启动，此时模块的配置 Provider 还不可用。
    private static void loadIfUnlocked(int attempt) {
        Context context = appContext;
        if (context == null || loaded || loading) {
            return;
        }
        UserManager users = context.getSystemService(UserManager.class);
        if (observing && users != null && !users.isUserUnlocked()) {
            return;
        }
        loading = true;
        Thread loader = new Thread(() -> {
            Bundle result = readOptions(context);
            MAIN.post(() -> {
                loading = false;
                // 读取期间收到的设置广播优先，避免旧配置覆盖用户刚做的修改。
                if (loaded) {
                    return;
                }
                if (result != null) {
                    applyOptions(result);
                } else if (attempt < RETRY_DELAYS_MS.length) {
                    MAIN.postDelayed(() -> loadIfUnlocked(attempt + 1), RETRY_DELAYS_MS[attempt]);
                }
            });
        }, "hypervolumedeck-options");
        loader.setDaemon(true);
        loader.start();
    }

    private static Bundle readOptions(Context context) {
        try {
            Bundle result = context.getContentResolver().call(CONFIG_URI, METHOD_GET, null, null);
            return result == null || result.isEmpty() ? null : result;
        } catch (Throwable error) {
            HookLog.w("failed to read module options", error);
            return null;
        }
    }

    private static void applyOptions(Bundle options) {
        moduleEnabled = options.getBoolean(EXTRA_MODULE_ENABLED, moduleEnabled);
        cycleIncludeOff = options.getBoolean(
                EXTRA_CYCLE_INCLUDE_OFF, cycleIncludeOff);
        islandNotification = options.getBoolean(
                EXTRA_ISLAND_NOTIFICATION, islandNotification);
        appVolumeEntry = options.getBoolean(
                EXTRA_APP_VOLUME_ENTRY, appVolumeEntry);
        if (options.containsKey(EXTRA_COMPONENT_ORDER)) {
            componentOrder = normalizeOrder(
                    options.getString(EXTRA_COMPONENT_ORDER));
        }
        if (options.containsKey(EXTRA_PANEL_VERTICAL_POSITION)) {
            panelVerticalPosition = normalizeVerticalPosition(options.getInt(
                    EXTRA_PANEL_VERTICAL_POSITION, panelVerticalPosition));
        }
        if (options.containsKey(EXTRA_PANEL_TIMEOUT_SECONDS)) {
            panelTimeoutSeconds = normalizeTimeoutSeconds(options.getInt(
                    EXTRA_PANEL_TIMEOUT_SECONDS, panelTimeoutSeconds));
        }
        loaded = true;
        HookLog.i("module options applied enabled=" + moduleEnabled
                + " includeOff=" + cycleIncludeOff
                + " island=" + islandNotification
                + " appVolume=" + appVolumeEntry
                + " order=" + componentOrder
                + " pos=" + panelVerticalPosition
                + " timeout=" + panelTimeoutSeconds);
        notifyChanged();
    }

    private static List<String> normalizeOrder(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_COMPONENTS;
        }
        Set<String> valid = new LinkedHashSet<>();
        for (String item : raw.split(",")) {
            String trimmed = item.trim();
            if (DEFAULT_COMPONENTS.contains(trimmed)) {
                valid.add(trimmed);
            }
        }
        for (String fallback : DEFAULT_COMPONENTS) {
            valid.add(fallback);
        }
        return Collections.unmodifiableList(new ArrayList<>(valid));
    }

    private static int normalizeVerticalPosition(int value) {
        return value < 0 ? UNSET_VERTICAL_POSITION : clamp(value, 0, 100);
    }

    private static int normalizeTimeoutSeconds(int value) {
        return value < 1 ? UNSET_TIMEOUT_SECONDS : clamp(value, 1, 10);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void notifyChanged() {
        for (Runnable listener : changeListeners) {
            try {
                listener.run();
            } catch (Throwable error) {
                HookLog.w("options listener failed", error);
            }
        }
    }
}