package com.circular.evox;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * CapsuleBar 图形化设置界面（仅从 LSPosed 模块详情页入口打开，隐藏桌面图标）。
 */
public class SettingsActivity extends Activity {

    /** 预览按 2 倍放大渲染胶囊，便于观察细节。 */
    private static final float PREVIEW_SCALE = 2f;

    private SharedPreferences prefs;
    private final GestureConfig config = new GestureConfig();

    // 实时从 SystemUI 拉取到的快捷磁贴列表
    private final List<String> liveTileSpecs = new ArrayList<>();
    private final List<String> liveTileLabels = new ArrayList<>();
    private boolean tilesLoaded = false;

    // UI 引用
    private TextView statusBanner;
    private TextView tapActionValue;
    private LinearLayout tapTileContainer;
    private TextView tapTileValue;

    private TextView longActionValue;
    private LinearLayout longTileContainer;
    private TextView longTileValue;

    private TextView lowBattValue;
    private SeekBar lowBattSeekBar;

    private TextView capWidthValue;
    private SeekBar capWidthSeekBar;
    private TextView capHeightValue;
    private SeekBar capHeightSeekBar;
    private CircularStatusView previewCapsule;

    private Switch hapticSwitch;
    private Switch toastSwitch;

    // 主题色板
    private int colorBg;
    private int colorCard;
    private int colorTextPrimary;
    private int colorTextSecondary;
    private int colorAccent;
    private int colorAccentContainer;
    private int colorDivider;

    private final BroadcastReceiver tilesReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!GestureConfig.ACTION_TILES_RESULT.equals(intent.getAction())) return;
            ArrayList<String> specs = intent.getStringArrayListExtra(GestureConfig.EXTRA_TILE_SPECS);
            ArrayList<String> labels = intent.getStringArrayListExtra(GestureConfig.EXTRA_TILE_LABELS);
            liveTileSpecs.clear();
            liveTileLabels.clear();
            if (specs != null) {
                for (int i = 0; i < specs.size(); i++) {
                    String s = specs.get(i);
                    String l = (labels != null && i < labels.size()) ? labels.get(i) : s;
                    if (!TextUtils.isEmpty(s)) {
                        liveTileSpecs.add(s);
                        liveTileLabels.add(TextUtils.isEmpty(l) ? s : l);
                    }
                }
            }
            tilesLoaded = true;
            updateStatusBanner();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        initThemePalette();
        initPrefs();
        loadConfig();
        setContentView(buildContentView());
        refreshUi();

        registerTilesReceiver();
        requestLiveTiles();
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(tilesReceiver);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void initThemePalette() {
        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean dark = (uiMode == Configuration.UI_MODE_NIGHT_YES);

        if (dark) {
            colorBg = lookupColor("system_neutral1_900", Color.parseColor("#121316"));
            colorCard = lookupColor("system_neutral1_800", Color.parseColor("#1E2025"));
            colorTextPrimary = Color.parseColor("#F1F3F4");
            colorTextSecondary = Color.parseColor("#9AA0A6");
            colorAccent = lookupColor("system_accent1_200", Color.parseColor("#8AB4F8"));
            colorAccentContainer = lookupColor("system_accent1_700", Color.parseColor("#2A3B54"));
            colorDivider = Color.parseColor("#2E3138");
        } else {
            colorBg = lookupColor("system_neutral1_50", Color.parseColor("#F6F7FA"));
            colorCard = Color.WHITE;
            colorTextPrimary = Color.parseColor("#1A1C1E");
            colorTextSecondary = Color.parseColor("#5F6368");
            colorAccent = lookupColor("system_accent1_600", Color.parseColor("#1A73E8"));
            colorAccentContainer = lookupColor("system_accent1_100", Color.parseColor("#D3E3FD"));
            colorDivider = Color.parseColor("#E3E6EC");
        }

        try {
            Window w = getWindow();
            w.setStatusBarColor(colorBg);
            w.setNavigationBarColor(colorBg);
            if (!dark && Build.VERSION.SDK_INT >= 23) {
                View decor = w.getDecorView();
                decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                        | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Throwable ignored) {}
    }

    private int lookupColor(String name, int fallback) {
        try {
            Resources res = getResources();
            int id = res.getIdentifier(name, "color", "android");
            if (id != 0) return res.getColor(id, getTheme());
        } catch (Throwable ignored) {}
        return fallback;
    }

    @SuppressLint("WorldReadableFiles")
    @SuppressWarnings("deprecation")
    private void initPrefs() {
        try {
            prefs = getSharedPreferences(GestureConfig.PREFS_NAME, Context.MODE_WORLD_READABLE);
        } catch (SecurityException e) {
            prefs = getSharedPreferences(GestureConfig.PREFS_NAME, Context.MODE_PRIVATE);
        }
    }

    private void loadConfig() {
        config.tapAction = prefs.getString(GestureConfig.KEY_TAP_ACTION, GestureConfig.DEFAULT_TAP_ACTION);
        config.tapTileSpec = prefs.getString(GestureConfig.KEY_TAP_TILE_SPEC, "");
        config.tapTileLabel = prefs.getString(GestureConfig.KEY_TAP_TILE_LABEL, "");
        config.longAction = prefs.getString(GestureConfig.KEY_LONG_ACTION, GestureConfig.DEFAULT_LONG_ACTION);
        config.longTileSpec = prefs.getString(GestureConfig.KEY_LONG_TILE_SPEC, "");
        config.longTileLabel = prefs.getString(GestureConfig.KEY_LONG_TILE_LABEL, "");
        config.hapticEnabled = prefs.getBoolean(GestureConfig.KEY_HAPTIC_ENABLED, true);
        config.toastEnabled = prefs.getBoolean(GestureConfig.KEY_TOAST_ENABLED, true);
        config.lowBattThreshold = GestureConfig.clampThreshold(
                prefs.getInt(GestureConfig.KEY_LOW_BATT_THRESHOLD, GestureConfig.DEFAULT_LOW_BATT_THRESHOLD));
        try {
            config.capsuleWidthDp = GestureConfig.clampWidthDp(
                    prefs.getFloat(GestureConfig.KEY_CAPSULE_WIDTH_DP, GestureConfig.DEFAULT_CAPSULE_WIDTH_DP));
            config.capsuleHeightDp = GestureConfig.clampHeightDp(
                    prefs.getFloat(GestureConfig.KEY_CAPSULE_HEIGHT_DP, GestureConfig.DEFAULT_CAPSULE_HEIGHT_DP));
        } catch (Throwable t) {
            // 旧版本可能以其它类型写入同名键，回退默认尺寸
            config.capsuleWidthDp = GestureConfig.DEFAULT_CAPSULE_WIDTH_DP;
            config.capsuleHeightDp = GestureConfig.DEFAULT_CAPSULE_HEIGHT_DP;
        }
    }

    private void saveAndBroadcast() {
        prefs.edit()
                .putString(GestureConfig.KEY_TAP_ACTION, config.tapAction)
                .putString(GestureConfig.KEY_TAP_TILE_SPEC, config.tapTileSpec)
                .putString(GestureConfig.KEY_TAP_TILE_LABEL, config.tapTileLabel)
                .putString(GestureConfig.KEY_LONG_ACTION, config.longAction)
                .putString(GestureConfig.KEY_LONG_TILE_SPEC, config.longTileSpec)
                .putString(GestureConfig.KEY_LONG_TILE_LABEL, config.longTileLabel)
                .putBoolean(GestureConfig.KEY_HAPTIC_ENABLED, config.hapticEnabled)
                .putBoolean(GestureConfig.KEY_TOAST_ENABLED, config.toastEnabled)
                .putInt(GestureConfig.KEY_LOW_BATT_THRESHOLD, config.lowBattThreshold)
                .putFloat(GestureConfig.KEY_CAPSULE_WIDTH_DP, GestureConfig.clampWidthDp(config.capsuleWidthDp))
                .putFloat(GestureConfig.KEY_CAPSULE_HEIGHT_DP, GestureConfig.clampHeightDp(config.capsuleHeightDp))
                .apply();

        Intent intent = new Intent(GestureConfig.ACTION_CONFIG_CHANGED);
        intent.setPackage("com.android.systemui");
        config.writeToIntent(intent);
        try {
            sendBroadcast(intent);
        } catch (Throwable ignored) {}
        refreshUi();
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerTilesReceiver() {
        IntentFilter filter = new IntentFilter(GestureConfig.ACTION_TILES_RESULT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(tilesReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(tilesReceiver, filter);
        }
    }

    private void requestLiveTiles() {
        Intent req = new Intent(GestureConfig.ACTION_REQUEST_TILES);
        req.setPackage("com.android.systemui");
        try {
            sendBroadcast(req);
        } catch (Throwable ignored) {}
    }

    private View buildContentView() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(colorBg);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        root.setPadding(pad, dp(22), pad, dp(32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 标题栏
        TextView title = new TextView(this);
        title.setText("CapsuleBar");
        title.setTextColor(colorTextPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("状态栏聚合胶囊手势与显示设置 · v49");
        subtitle.setTextColor(colorTextSecondary);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(16);
        root.addView(subtitle, subLp);

        // A real rendering of the status-bar object makes the configuration page
        // immediately legible instead of asking people to infer the result from text.
        root.addView(createCapsulePreview(), cardLp());

        // 状态与磁贴同步卡片
        LinearLayout statusCard = createCard();
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(colorTextPrimary);
        statusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusRow.addView(statusBanner, bannerLp);

        Button refreshBtn = createPillButton("刷新磁贴");
        refreshBtn.setOnClickListener(v -> {
            requestLiveTiles();
            Toast.makeText(this, "正在向系统界面请求快捷磁贴列表...", Toast.LENGTH_SHORT).show();
        });
        statusRow.addView(refreshBtn);
        statusCard.addView(statusRow);
        root.addView(statusCard, cardLp());

        // 手势设置分组
        root.addView(createSectionHeader("胶囊触摸手势"), sectionLp());

        LinearLayout tapCard = createCard();
        tapActionValue = addGestureRow(tapCard, "单击胶囊", "默认：开关移动数据流量",
                () -> showActionPicker(true));
        tapTileContainer = addTileSelectorBlock(tapCard, true);
        tapTileValue = (TextView) tapTileContainer.getTag();
        root.addView(tapCard, cardLp());

        LinearLayout longCard = createCard();
        longActionValue = addGestureRow(longCard, "长按胶囊", "默认：开关省电模式",
                () -> showActionPicker(false));
        longTileContainer = addTileSelectorBlock(longCard, false);
        longTileValue = (TextView) longTileContainer.getTag();
        root.addView(longCard, cardLp());

        // 显示与低电阈值分组
        root.addView(createSectionHeader("显示与交互"), sectionLp());
        LinearLayout prefCard = createCard();

        // 胶囊尺寸（宽 / 高）——内部所有元素按比例缩放
        LinearLayout sizeHeader = new LinearLayout(this);
        sizeHeader.setOrientation(LinearLayout.HORIZONTAL);
        sizeHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView sizeTitle = new TextView(this);
        sizeTitle.setText("胶囊尺寸");
        sizeTitle.setTextColor(colorTextPrimary);
        sizeTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        sizeTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        sizeHeader.addView(sizeTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button sizeResetBtn = createPillButton("重置尺寸");
        sizeResetBtn.setOnClickListener(v -> {
            config.capsuleWidthDp = GestureConfig.DEFAULT_CAPSULE_WIDTH_DP;
            config.capsuleHeightDp = GestureConfig.DEFAULT_CAPSULE_HEIGHT_DP;
            saveAndBroadcast();
            Toast.makeText(this, "胶囊尺寸已重置为默认", Toast.LENGTH_SHORT).show();
        });
        sizeHeader.addView(sizeResetBtn);
        prefCard.addView(sizeHeader, matchWrap());

        TextView sizeDesc = new TextView(this);
        sizeDesc.setText("调整状态栏胶囊的宽度与高度（单位 dp），修改后即时生效；电量条、信号点阵与图标按比例缩放。");
        sizeDesc.setTextColor(colorTextSecondary);
        sizeDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams sizeDescLp = matchWrap();
        sizeDescLp.topMargin = dp(2);
        sizeDescLp.bottomMargin = dp(6);
        prefCard.addView(sizeDesc, sizeDescLp);

        capWidthValue = new TextView(this);
        capWidthValue.setTextColor(colorAccent);
        capWidthValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        capWidthValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        capWidthSeekBar = new SeekBar(this);
        capWidthSeekBar.setMax(Math.round(GestureConfig.MAX_CAPSULE_WIDTH_DP - GestureConfig.MIN_CAPSULE_WIDTH_DP));
        capWidthSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                config.capsuleWidthDp = GestureConfig.MIN_CAPSULE_WIDTH_DP + progress;
                capWidthValue.setText(formatSize(config.capsuleWidthDp));
                updatePreview();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { saveAndBroadcast(); }
        });
        prefCard.addView(createSliderRow("宽度", capWidthValue, capWidthSeekBar));

        capHeightValue = new TextView(this);
        capHeightValue.setTextColor(colorAccent);
        capHeightValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        capHeightValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        capHeightSeekBar = new SeekBar(this);
        capHeightSeekBar.setMax(Math.round(
                (GestureConfig.MAX_CAPSULE_HEIGHT_DP - GestureConfig.MIN_CAPSULE_HEIGHT_DP) * 2f));
        capHeightSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                config.capsuleHeightDp = GestureConfig.MIN_CAPSULE_HEIGHT_DP + progress / 2f;
                capHeightValue.setText(formatSize(config.capsuleHeightDp));
                updatePreview();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { saveAndBroadcast(); }
        });
        prefCard.addView(createSliderRow("高度", capHeightValue, capHeightSeekBar));

        prefCard.addView(createDivider());

        // 低电量红条阈值设置
        LinearLayout lowBattHeader = new LinearLayout(this);
        lowBattHeader.setOrientation(LinearLayout.HORIZONTAL);
        lowBattHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView lbTitle = new TextView(this);
        lbTitle.setText("低电量红条阈值");
        lbTitle.setTextColor(colorTextPrimary);
        lbTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        lowBattHeader.addView(lbTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        lowBattValue = new TextView(this);
        lowBattValue.setTextColor(colorAccent);
        lowBattValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        lowBattValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        lowBattValue.setOnClickListener(v -> showManualThresholdDialog());
        lowBattHeader.addView(lowBattValue);
        prefCard.addView(lowBattHeader, matchWrap());

        TextView lbDesc = new TextView(this);
        lbDesc.setText("电量低于或等于该值（未充电）时，外框电量条变为莫奈规范红；设为 0% 可关闭（点击右侧数值可精确输入）");
        lbDesc.setTextColor(colorTextSecondary);
        lbDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams lbDescLp = matchWrap();
        lbDescLp.topMargin = dp(2);
        lbDescLp.bottomMargin = dp(8);
        prefCard.addView(lbDesc, lbDescLp);

        lowBattSeekBar = new SeekBar(this);
        lowBattSeekBar.setMax(50);
        lowBattSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    config.lowBattThreshold = progress;
                    lowBattValue.setText(formatThreshold(progress));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                saveAndBroadcast();
            }
        });
        prefCard.addView(lowBattSeekBar, matchWrap());

        prefCard.addView(createDivider());

        hapticSwitch = addSwitchRow(prefCard, "触感反馈", "触发单击或长按时提供轻震动反馈", checked -> {
            config.hapticEnabled = checked;
            saveAndBroadcast();
        });
        prefCard.addView(createDivider());
        toastSwitch = addSwitchRow(prefCard, "操作提示 Toast", "执行手势动作后弹出简短状态提示", checked -> {
            config.toastEnabled = checked;
            saveAndBroadcast();
        });
        root.addView(prefCard, cardLp());

        // 视觉说明分组
        root.addView(createSectionHeader("视觉行为说明"), sectionLp());
        LinearLayout infoCard = createCard();
        TextView infoText = new TextView(this);
        infoText.setText("• Wi‑Fi：已连接时显示，关闭或断开后不占用胶囊内的视觉空间。\n"
                + "• 电量条与数字：充电时以系统取色连续延伸；省电模式显示暖橙黄色；低于自定义阈值时显示红色。电量数字始终随状态栏黑白反色。\n"
                + "• 虚拟专用网络连接指示：在线时自动将对应通道的 Wi‑Fi 或蜂窝信号点阵染为系统取色，并隐藏原生状态栏钥匙图标。\n"
                + "• 胶囊尺寸：可在「显示与交互」中调整宽高，内部元素等比缩放。\n"
                + "• 快捷磁贴联动：将手势设为「改变指定快捷磁贴状态」即可自动读取快捷面板磁贴或手动指定 Spec。");
        infoText.setTextColor(colorTextSecondary);
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        infoText.setLineSpacing(dp(4), 1f);
        infoCard.addView(infoText);
        root.addView(infoCard, cardLp());

        // 底部恢复默认按钮
        Button resetBtn = createPillButton("恢复默认设置");
        LinearLayout.LayoutParams resetLp = matchWrap();
        resetLp.topMargin = dp(16);
        resetBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("恢复默认设置")
                .setMessage("将重置为：单击开关移动数据、长按开关省电模式、低电量红条阈值 20%、胶囊尺寸 50 x 22.5dp，并开启触感与提示。")
                .setPositiveButton("确定", (d, w) -> {
                    config.tapAction = GestureConfig.DEFAULT_TAP_ACTION;
                    config.tapTileSpec = "";
                    config.tapTileLabel = "";
                    config.longAction = GestureConfig.DEFAULT_LONG_ACTION;
                    config.longTileSpec = "";
                    config.longTileLabel = "";
                    config.lowBattThreshold = GestureConfig.DEFAULT_LOW_BATT_THRESHOLD;
                    config.capsuleWidthDp = GestureConfig.DEFAULT_CAPSULE_WIDTH_DP;
                    config.capsuleHeightDp = GestureConfig.DEFAULT_CAPSULE_HEIGHT_DP;
                    config.hapticEnabled = true;
                    config.toastEnabled = true;
                    saveAndBroadcast();
                    Toast.makeText(this, "已恢复默认并即时生效", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show());
        root.addView(resetBtn, resetLp);

        return scroll;
    }

    private void showManualThresholdDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("0 ~ 50（0 表示关闭）");
        input.setText(String.valueOf(config.lowBattThreshold));
        input.setSingleLine(true);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(10), dp(20), dp(4));
        wrap.addView(input, matchWrap());

        new AlertDialog.Builder(this)
                .setTitle("自定义低电量红条阈值 (%)")
                .setView(wrap)
                .setPositiveButton("确定", (d, w) -> {
                    try {
                        int val = Integer.parseInt(input.getText().toString().trim());
                        config.lowBattThreshold = GestureConfig.clampThreshold(val);
                        saveAndBroadcast();
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String formatThreshold(int v) {
        return v <= 0 ? "已关闭" : (v + "%");
    }

    /** 一行「标题 + 滑块 + 数值」的尺寸调节行。 */
    private LinearLayout createSliderRow(String label, TextView valueView, SeekBar bar) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(colorTextPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        row.addView(tv, new LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        barLp.leftMargin = dp(4);
        barLp.rightMargin = dp(8);
        row.addView(bar, barLp);

        row.addView(valueView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private String formatSize(float v) {
        if (Math.abs(v - Math.round(v)) < 0.05f) {
            return Math.round(v) + " dp";
        }
        return (Math.round(v * 10f) / 10f) + " dp";
    }

    /** 让设置页预览跟随当前尺寸（按 PREVIEW_SCALE 放大）。 */
    private void updatePreview() {
        if (previewCapsule == null) return;
        float w = config.capsuleWidthDp * PREVIEW_SCALE;
        float h = config.capsuleHeightDp * PREVIEW_SCALE;
        previewCapsule.setSize(w, h);
        ViewGroup.LayoutParams lp = previewCapsule.getLayoutParams();
        if (lp != null) {
            lp.width = dp(Math.round(w));
            lp.height = dp(Math.round(h));
            previewCapsule.setLayoutParams(lp);
        }
    }

    private View createCapsulePreview() {
        LinearLayout preview = createCard();

        TextView label = new TextView(this);
        label.setText("状态栏预览");
        label.setTextColor(colorTextSecondary);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        preview.addView(label);

        FrameLayout statusStrip = new FrameLayout(this);
        GradientDrawable stripBg = new GradientDrawable();
        stripBg.setColor(Color.parseColor("#1B1B1F"));
        stripBg.setCornerRadius(dp(14));
        statusStrip.setBackground(stripBg);
        LinearLayout.LayoutParams stripLp = matchWrap();
        stripLp.topMargin = dp(10);
        statusStrip.setLayoutParams(stripLp);

        previewCapsule = new CircularStatusView(this);
        previewCapsule.tintColor = Color.WHITE;
        previewCapsule.setBatteryLevel(68);
        previewCapsule.setWifiState(true, 4);
        previewCapsule.sim1Level = 4;
        previewCapsule.sim2Level = 3;
        previewCapsule.sim1Is5G = true;
        previewCapsule.setSize(config.capsuleWidthDp * PREVIEW_SCALE, config.capsuleHeightDp * PREVIEW_SCALE);
        FrameLayout.LayoutParams capsuleLp = new FrameLayout.LayoutParams(
                dp(Math.round(config.capsuleWidthDp * PREVIEW_SCALE)),
                dp(Math.round(config.capsuleHeightDp * PREVIEW_SCALE)), Gravity.CENTER);
        statusStrip.addView(previewCapsule, capsuleLp);
        preview.addView(statusStrip);

        TextView hint = new TextView(this);
        hint.setText("显示会随系统背景、网络与电源状态自动适配");
        hint.setTextColor(colorTextSecondary);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams hintLp = matchWrap();
        hintLp.topMargin = dp(8);
        preview.addView(hint, hintLp);
        return preview;
    }

    private TextView addGestureRow(LinearLayout parent, String title, String hint, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> onClick.run());

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(colorTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        row.addView(tvTitle);

        TextView tvValue = new TextView(this);
        tvValue.setTextColor(colorAccent);
        tvValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        LinearLayout.LayoutParams valLp = matchWrap();
        valLp.topMargin = dp(4);
        row.addView(tvValue, valLp);

        TextView tvHint = new TextView(this);
        tvHint.setText(hint + "（点击更改）");
        tvHint.setTextColor(colorTextSecondary);
        tvHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams hintLp = matchWrap();
        hintLp.topMargin = dp(2);
        row.addView(tvHint, hintLp);

        parent.addView(row, matchWrap());
        return tvValue;
    }

    private LinearLayout addTileSelectorBlock(LinearLayout parent, boolean isTap) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams boxLp = matchWrap();
        boxLp.topMargin = dp(12);

        box.addView(createDivider());

        TextView tvTile = new TextView(this);
        tvTile.setTextColor(colorTextSecondary);
        tvTile.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        LinearLayout.LayoutParams tvLp = matchWrap();
        tvLp.topMargin = dp(10);
        tvLp.bottomMargin = dp(8);
        box.addView(tvTile, tvLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button pickBtn = createPillButton("从快捷面板选择");
        pickBtn.setOnClickListener(v -> showLiveTilePicker(isTap));
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1Lp.rightMargin = dp(8);
        btnRow.addView(pickBtn, b1Lp);

        Button manualBtn = createPillButton("手动填 Spec/类名");
        manualBtn.setOnClickListener(v -> showManualTileDialog(isTap));
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btnRow.addView(manualBtn, b2Lp);

        box.addView(btnRow, matchWrap());
        box.setTag(tvTile);
        parent.addView(box, boxLp);
        return box;
    }

    private interface OnSwitchChange {
        void onChanged(boolean checked);
    }

    private Switch addSwitchRow(LinearLayout parent, String title, String desc, OnSwitchChange listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(colorTextPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        textCol.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc);
        tvDesc.setTextColor(colorTextSecondary);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams dLp = matchWrap();
        dLp.topMargin = dp(2);
        textCol.addView(tvDesc, dLp);

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (buttonView.isPressed()) {
                listener.onChanged(isChecked);
            }
        });
        row.addView(sw);

        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next);
            listener.onChanged(next);
        });
        parent.addView(row, matchWrap());
        return sw;
    }

    private void showActionPicker(boolean isTap) {
        String current = isTap ? config.tapAction : config.longAction;
        int checked = GestureConfig.getActionIndex(current);
        new AlertDialog.Builder(this)
                .setTitle(isTap ? "选择单击胶囊动作" : "选择长按胶囊动作")
                .setSingleChoiceItems(GestureConfig.ACTION_LABELS, checked, (dialog, which) -> {
                    String selected = GestureConfig.ACTION_VALUES[which];
                    if (isTap) {
                        config.tapAction = selected;
                    } else {
                        config.longAction = selected;
                    }
                    saveAndBroadcast();
                    dialog.dismiss();
                    if (GestureConfig.ACTION_QS_TILE.equals(selected)) {
                        requestLiveTiles();
                        String curSpec = isTap ? config.tapTileSpec : config.longTileSpec;
                        if (TextUtils.isEmpty(curSpec)) {
                            showLiveTilePicker(isTap);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showLiveTilePicker(boolean isTap) {
        if (liveTileSpecs.isEmpty()) {
            requestLiveTiles();
            new AlertDialog.Builder(this)
                    .setTitle("暂未拉取到快捷磁贴")
                    .setMessage("请确认模块已在 LSPosed 中勾选「系统界面」并重启过系统界面，且已下拉过一次控制中心。\n\n你也可以先手动输入磁贴 Spec 或类名。")
                    .setPositiveButton("手动输入", (d, w) -> showManualTileDialog(isTap))
                    .setNeutralButton("重试拉取", (d, w) -> requestLiveTiles())
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        String[] items = new String[liveTileSpecs.size() + 1];
        for (int i = 0; i < liveTileSpecs.size(); i++) {
            items[i] = liveTileLabels.get(i) + "\n(" + liveTileSpecs.get(i) + ")";
        }
        items[liveTileSpecs.size()] = "手动输入磁贴 Spec / 类名...";

        new AlertDialog.Builder(this)
                .setTitle("选择要触发的快捷磁贴（共 " + liveTileSpecs.size() + " 个）")
                .setItems(items, (dialog, which) -> {
                    if (which == liveTileSpecs.size()) {
                        showManualTileDialog(isTap);
                        return;
                    }
                    String spec = liveTileSpecs.get(which);
                    String label = liveTileLabels.get(which);
                    if (isTap) {
                        config.tapTileSpec = spec;
                        config.tapTileLabel = label;
                    } else {
                        config.longTileSpec = spec;
                        config.longTileLabel = label;
                    }
                    saveAndBroadcast();
                    Toast.makeText(this, "已绑定磁贴：" + label, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showManualTileDialog(boolean isTap) {
        EditText input = new EditText(this);
        input.setHint("如 wifi、flashlight 或 custom(包名/.服务名)");
        input.setText(isTap ? config.tapTileSpec : config.longTileSpec);
        input.setSingleLine(true);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(10), dp(20), dp(4));
        wrap.addView(input, matchWrap());

        TextView tip = new TextView(this);
        tip.setText("支持填写：系统磁贴 spec（如 wifi / cell / bt / dnd）、第三方磁贴 custom(包名/.TileService)、类名关键字或磁贴显示名称。");
        tip.setTextColor(colorTextSecondary);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams tLp = matchWrap();
        tLp.topMargin = dp(8);
        wrap.addView(tip, tLp);

        new AlertDialog.Builder(this)
                .setTitle("手动填写磁贴标识")
                .setView(wrap)
                .setPositiveButton("保存", (d, w) -> {
                    String spec = input.getText().toString().trim();
                    if (isTap) {
                        config.tapTileSpec = spec;
                        config.tapTileLabel = spec;
                    } else {
                        config.longTileSpec = spec;
                        config.longTileLabel = spec;
                    }
                    saveAndBroadcast();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshUi() {
        tapActionValue.setText(GestureConfig.getActionLabel(config.tapAction));
        boolean tapIsTile = GestureConfig.ACTION_QS_TILE.equals(config.tapAction);
        tapTileContainer.setVisibility(tapIsTile ? View.VISIBLE : View.GONE);
        tapTileValue.setText(formatTileDisplay(config.tapTileLabel, config.tapTileSpec));

        longActionValue.setText(GestureConfig.getActionLabel(config.longAction));
        boolean longIsTile = GestureConfig.ACTION_QS_TILE.equals(config.longAction);
        longTileContainer.setVisibility(longIsTile ? View.VISIBLE : View.GONE);
        longTileValue.setText(formatTileDisplay(config.longTileLabel, config.longTileSpec));

        lowBattSeekBar.setProgress(config.lowBattThreshold);
        lowBattValue.setText(formatThreshold(config.lowBattThreshold));

        capWidthSeekBar.setProgress(Math.round(
                GestureConfig.clampWidthDp(config.capsuleWidthDp) - GestureConfig.MIN_CAPSULE_WIDTH_DP));
        capWidthValue.setText(formatSize(config.capsuleWidthDp));
        capHeightSeekBar.setProgress(Math.round(
                (GestureConfig.clampHeightDp(config.capsuleHeightDp) - GestureConfig.MIN_CAPSULE_HEIGHT_DP) * 2f));
        capHeightValue.setText(formatSize(config.capsuleHeightDp));
        updatePreview();

        hapticSwitch.setChecked(config.hapticEnabled);
        toastSwitch.setChecked(config.toastEnabled);
        updateStatusBanner();
    }

    private void updateStatusBanner() {
        if (tilesLoaded && !liveTileSpecs.isEmpty()) {
            statusBanner.setText("已连接系统界面 · 获取到 " + liveTileSpecs.size() + " 个快捷磁贴（修改即时生效）");
        } else if (tilesLoaded) {
            statusBanner.setText("已连接系统界面 · 磁贴列表为空（请先下拉一次快捷面板再刷新）");
        } else {
            statusBanner.setText("等待系统界面响应… 若已激活，修改将即时生效");
        }
    }

    private String formatTileDisplay(String label, String spec) {
        if (TextUtils.isEmpty(spec)) {
            return "当前磁贴：未设置（请点击下方选择或填写）";
        }
        if (!TextUtils.isEmpty(label) && !label.equals(spec)) {
            return "当前磁贴：" + label + "  [" + spec + "]";
        }
        return "当前磁贴：" + spec;
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colorCard);
        bg.setCornerRadius(dp(18));
        card.setBackground(bg);
        int p = dp(16);
        card.setPadding(p, p, p, p);
        return card;
    }

    private TextView createSectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(colorAccent);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return tv;
    }

    private Button createPillButton(String text) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(colorAccent);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colorAccentContainer);
        bg.setCornerRadius(dp(14));
        btn.setBackground(bg);
        btn.setPadding(dp(14), dp(8), dp(14), dp(8));
        btn.setMinHeight(dp(36));
        btn.setMinimumHeight(dp(36));
        return btn;
    }

    private View createDivider() {
        View v = new View(this);
        v.setBackgroundColor(colorDivider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(12);
        return lp;
    }

    private LinearLayout.LayoutParams sectionLp() {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        lp.leftMargin = dp(4);
        return lp;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
