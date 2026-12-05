package com.circular.evox;

import android.content.Intent;

/**
 * 共享手势与视觉配置、跨进程广播协议（SettingsActivity <-> com.android.systemui）。
 */
public final class GestureConfig {

    public static final String MODULE_PKG = "com.circular.evox";
    public static final String PREFS_NAME = "circular_evox_prefs";

    // 广播协议：配置热更新 & 快捷磁贴列表实时同步
    public static final String ACTION_CONFIG_CHANGED = "com.circular.evox.ACTION_CONFIG_CHANGED";
    public static final String ACTION_REQUEST_TILES = "com.circular.evox.ACTION_REQUEST_TILES";
    public static final String ACTION_TILES_RESULT = "com.circular.evox.ACTION_TILES_RESULT";

    public static final String EXTRA_TILE_SPECS = "tile_specs";
    public static final String EXTRA_TILE_LABELS = "tile_labels";

    // Preference Keys
    public static final String KEY_TAP_ACTION = "tap_action";
    public static final String KEY_TAP_TILE_SPEC = "tap_tile_spec";
    public static final String KEY_TAP_TILE_LABEL = "tap_tile_label";
    public static final String KEY_LONG_ACTION = "long_press_action";
    public static final String KEY_LONG_TILE_SPEC = "long_press_tile_spec";
    public static final String KEY_LONG_TILE_LABEL = "long_press_tile_label";
    public static final String KEY_HAPTIC_ENABLED = "haptic_enabled";
    public static final String KEY_TOAST_ENABLED = "toast_enabled";
    public static final String KEY_LOW_BATT_THRESHOLD = "low_batt_threshold";
    public static final String KEY_CAPSULE_WIDTH_DP = "capsule_width_dp";
    public static final String KEY_CAPSULE_HEIGHT_DP = "capsule_height_dp";

    // 手势动作 ID
    public static final String ACTION_NONE = "none";
    public static final String ACTION_MOBILE_DATA = "mobile_data";
    public static final String ACTION_POWER_SAVE = "power_save";
    public static final String ACTION_WIFI = "wifi";
    public static final String ACTION_BLUETOOTH = "bluetooth";
    public static final String ACTION_FLASHLIGHT = "flashlight";
    public static final String ACTION_AUTO_ROTATE = "auto_rotate";
    public static final String ACTION_DND = "dnd";
    public static final String ACTION_RINGER_MODE = "ringer_mode";
    public static final String ACTION_AIRPLANE = "airplane";
    public static final String ACTION_LOCK_SCREEN = "lock_screen";
    public static final String ACTION_SCREENSHOT = "screenshot";
    public static final String ACTION_EXPAND_NOTIF = "expand_notif";
    public static final String ACTION_EXPAND_QS = "expand_qs";
    public static final String ACTION_QS_TILE = "qs_tile";

    // 默认配置
    public static final String DEFAULT_TAP_ACTION = ACTION_MOBILE_DATA;
    public static final String DEFAULT_LONG_ACTION = ACTION_POWER_SAVE;
    public static final int DEFAULT_LOW_BATT_THRESHOLD = 20;

    // 胶囊尺寸（单位 dp）：宽度 40~96，高度 18~40；默认值保持 v47 原始视觉比例
    public static final float DEFAULT_CAPSULE_WIDTH_DP = 50f;
    public static final float DEFAULT_CAPSULE_HEIGHT_DP = 22.5f;
    public static final float MIN_CAPSULE_WIDTH_DP = 40f;
    public static final float MAX_CAPSULE_WIDTH_DP = 96f;
    public static final float MIN_CAPSULE_HEIGHT_DP = 18f;
    public static final float MAX_CAPSULE_HEIGHT_DP = 40f;

    public static final String[] ACTION_VALUES = new String[]{
            ACTION_NONE,
            ACTION_MOBILE_DATA,
            ACTION_POWER_SAVE,
            ACTION_WIFI,
            ACTION_BLUETOOTH,
            ACTION_FLASHLIGHT,
            ACTION_AUTO_ROTATE,
            ACTION_DND,
            ACTION_RINGER_MODE,
            ACTION_AIRPLANE,
            ACTION_LOCK_SCREEN,
            ACTION_SCREENSHOT,
            ACTION_EXPAND_NOTIF,
            ACTION_EXPAND_QS,
            ACTION_QS_TILE
    };

    public static final String[] ACTION_LABELS = new String[]{
            "无动作（关闭此手势）",
            "开关移动数据流量",
            "开关省电模式",
            "开关 Wi-Fi",
            "开关蓝牙",
            "开关手电筒",
            "开关自动旋转",
            "开关勿扰模式",
            "切换响铃 / 震动 / 静音",
            "开关飞行模式",
            "息屏锁屏",
            "截取屏幕",
            "展开通知栏",
            "展开快捷设置面板",
            "改变指定快捷磁贴状态"
    };

    public String tapAction = DEFAULT_TAP_ACTION;
    public String tapTileSpec = "";
    public String tapTileLabel = "";

    public String longAction = DEFAULT_LONG_ACTION;
    public String longTileSpec = "";
    public String longTileLabel = "";

    public boolean hapticEnabled = true;
    public boolean toastEnabled = true;
    public int lowBattThreshold = DEFAULT_LOW_BATT_THRESHOLD;
    public float capsuleWidthDp = DEFAULT_CAPSULE_WIDTH_DP;
    public float capsuleHeightDp = DEFAULT_CAPSULE_HEIGHT_DP;

    public static String getActionLabel(String action) {
        if (action == null) return ACTION_LABELS[0];
        for (int i = 0; i < ACTION_VALUES.length; i++) {
            if (ACTION_VALUES[i].equals(action)) {
                return ACTION_LABELS[i];
            }
        }
        return ACTION_LABELS[0];
    }

    public static int getActionIndex(String action) {
        if (action == null) return 0;
        for (int i = 0; i < ACTION_VALUES.length; i++) {
            if (ACTION_VALUES[i].equals(action)) {
                return i;
            }
        }
        return 0;
    }

    public boolean hasAnyGesture() {
        return !ACTION_NONE.equals(tapAction) || !ACTION_NONE.equals(longAction);
    }

    public void readFromIntent(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra(KEY_TAP_ACTION)) {
            tapAction = nonNull(intent.getStringExtra(KEY_TAP_ACTION), DEFAULT_TAP_ACTION);
        }
        if (intent.hasExtra(KEY_TAP_TILE_SPEC)) {
            tapTileSpec = nonNull(intent.getStringExtra(KEY_TAP_TILE_SPEC), "");
        }
        if (intent.hasExtra(KEY_TAP_TILE_LABEL)) {
            tapTileLabel = nonNull(intent.getStringExtra(KEY_TAP_TILE_LABEL), "");
        }
        if (intent.hasExtra(KEY_LONG_ACTION)) {
            longAction = nonNull(intent.getStringExtra(KEY_LONG_ACTION), DEFAULT_LONG_ACTION);
        }
        if (intent.hasExtra(KEY_LONG_TILE_SPEC)) {
            longTileSpec = nonNull(intent.getStringExtra(KEY_LONG_TILE_SPEC), "");
        }
        if (intent.hasExtra(KEY_LONG_TILE_LABEL)) {
            longTileLabel = nonNull(intent.getStringExtra(KEY_LONG_TILE_LABEL), "");
        }
        if (intent.hasExtra(KEY_HAPTIC_ENABLED)) {
            hapticEnabled = intent.getBooleanExtra(KEY_HAPTIC_ENABLED, true);
        }
        if (intent.hasExtra(KEY_TOAST_ENABLED)) {
            toastEnabled = intent.getBooleanExtra(KEY_TOAST_ENABLED, true);
        }
        if (intent.hasExtra(KEY_LOW_BATT_THRESHOLD)) {
            lowBattThreshold = clampThreshold(intent.getIntExtra(KEY_LOW_BATT_THRESHOLD, DEFAULT_LOW_BATT_THRESHOLD));
        }
        if (intent.hasExtra(KEY_CAPSULE_WIDTH_DP)) {
            capsuleWidthDp = clampWidthDp(intent.getFloatExtra(KEY_CAPSULE_WIDTH_DP, DEFAULT_CAPSULE_WIDTH_DP));
        }
        if (intent.hasExtra(KEY_CAPSULE_HEIGHT_DP)) {
            capsuleHeightDp = clampHeightDp(intent.getFloatExtra(KEY_CAPSULE_HEIGHT_DP, DEFAULT_CAPSULE_HEIGHT_DP));
        }
    }

    public void writeToIntent(Intent intent) {
        intent.putExtra(KEY_TAP_ACTION, tapAction);
        intent.putExtra(KEY_TAP_TILE_SPEC, tapTileSpec);
        intent.putExtra(KEY_TAP_TILE_LABEL, tapTileLabel);
        intent.putExtra(KEY_LONG_ACTION, longAction);
        intent.putExtra(KEY_LONG_TILE_SPEC, longTileSpec);
        intent.putExtra(KEY_LONG_TILE_LABEL, longTileLabel);
        intent.putExtra(KEY_HAPTIC_ENABLED, hapticEnabled);
        intent.putExtra(KEY_TOAST_ENABLED, toastEnabled);
        intent.putExtra(KEY_LOW_BATT_THRESHOLD, clampThreshold(lowBattThreshold));
        intent.putExtra(KEY_CAPSULE_WIDTH_DP, clampWidthDp(capsuleWidthDp));
        intent.putExtra(KEY_CAPSULE_HEIGHT_DP, clampHeightDp(capsuleHeightDp));
    }

    public static int clampThreshold(int v) {
        return Math.max(0, Math.min(50, v));
    }

    public static float clampWidthDp(float v) {
        if (Float.isNaN(v)) return DEFAULT_CAPSULE_WIDTH_DP;
        return Math.max(MIN_CAPSULE_WIDTH_DP, Math.min(MAX_CAPSULE_WIDTH_DP, v));
    }

    public static float clampHeightDp(float v) {
        if (Float.isNaN(v)) return DEFAULT_CAPSULE_HEIGHT_DP;
        return Math.max(MIN_CAPSULE_HEIGHT_DP, Math.min(MAX_CAPSULE_HEIGHT_DP, v));
    }

    private static String nonNull(String s, String fallback) {
        return s != null ? s : fallback;
    }
}
