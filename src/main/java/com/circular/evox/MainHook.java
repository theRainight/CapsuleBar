package com.circular.evox;

import android.annotation.SuppressLint;
import android.content.*;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.*;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class MainHook implements IXposedHookLoadPackage {

    // 多容器并存（主状态栏 + 锁屏等），tint 与配置更新需遍历全部活 view
    private static final List<WeakReference<CircularStatusView>> sActiveViews = new ArrayList<>();
    private static final Set<Class<?>> sHookedClasses = new HashSet<>();

    // 全局手势与视觉配置（启动从 XSharedPreferences 加载，运行期通过广播热更新）
    private static final GestureConfig sConfig = new GestureConfig();
    private static volatile boolean sControlReceiverRegistered = false;

    // 多通道捕获到的 SystemUI 快捷磁贴宿主与活体磁贴实例（兼容 AOSP 13-16 与 OOS16）
    private static final List<WeakReference<Object>> sQsHostRefs = Collections.synchronizedList(new ArrayList<>());
    private static final ConcurrentHashMap<String, WeakReference<Object>> sDiscoveredTiles = new ConcurrentHashMap<>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        XposedBridge.log("CapsuleBar v47 LOADED pid=" + android.os.Process.myPid());
        loadInitialConfig();

        try {
            try { collapseModernSignalSlots(lpparam.classLoader); }
            catch (Throwable t) { XposedBridge.log("CapsuleBar 阶段1异常: " + t); }
            try { hideNativeBatteryViews(lpparam.classLoader); }
            catch (Throwable t) { XposedBridge.log("CapsuleBar 阶段2异常: " + t); }
            try { hookDarkColorChange(lpparam.classLoader); }
            catch (Throwable t) { XposedBridge.log("CapsuleBar 阶段3异常: " + t); }
            try { hookQsTilesAndHosts(lpparam.classLoader); }
            catch (Throwable t) { XposedBridge.log("CapsuleBar 阶段4(QS)异常: " + t); }
            try { hookStatusBarContainers(lpparam.classLoader); }
            catch (Throwable t) { XposedBridge.log("CapsuleBar 阶段5异常: " + t); }
        } catch (Throwable t) {
            XposedBridge.log("CapsuleBar 异常: " + t.getMessage());
        }
    }

    private void loadInitialConfig() {
        try {
            XSharedPreferences xsp = new XSharedPreferences(GestureConfig.MODULE_PKG, GestureConfig.PREFS_NAME);
            xsp.makeWorldReadable();
            xsp.reload();
            sConfig.tapAction = xsp.getString(GestureConfig.KEY_TAP_ACTION, GestureConfig.DEFAULT_TAP_ACTION);
            sConfig.tapTileSpec = xsp.getString(GestureConfig.KEY_TAP_TILE_SPEC, "");
            sConfig.tapTileLabel = xsp.getString(GestureConfig.KEY_TAP_TILE_LABEL, "");
            sConfig.longAction = xsp.getString(GestureConfig.KEY_LONG_ACTION, GestureConfig.DEFAULT_LONG_ACTION);
            sConfig.longTileSpec = xsp.getString(GestureConfig.KEY_LONG_TILE_SPEC, "");
            sConfig.longTileLabel = xsp.getString(GestureConfig.KEY_LONG_TILE_LABEL, "");
            sConfig.hapticEnabled = xsp.getBoolean(GestureConfig.KEY_HAPTIC_ENABLED, true);
            sConfig.toastEnabled = xsp.getBoolean(GestureConfig.KEY_TOAST_ENABLED, true);
            sConfig.lowBattThreshold = GestureConfig.clampThreshold(
                    xsp.getInt(GestureConfig.KEY_LOW_BATT_THRESHOLD, GestureConfig.DEFAULT_LOW_BATT_THRESHOLD));
            try {
                sConfig.capsuleWidthDp = GestureConfig.clampWidthDp(
                        xsp.getFloat(GestureConfig.KEY_CAPSULE_WIDTH_DP, GestureConfig.DEFAULT_CAPSULE_WIDTH_DP));
                sConfig.capsuleHeightDp = GestureConfig.clampHeightDp(
                        xsp.getFloat(GestureConfig.KEY_CAPSULE_HEIGHT_DP, GestureConfig.DEFAULT_CAPSULE_HEIGHT_DP));
            } catch (Throwable t) {
                XposedBridge.log("CapsuleBar 读取胶囊尺寸失败，回退默认: " + t);
            }
        } catch (Throwable t) {
            XposedBridge.log("CapsuleBar XSharedPreferences fallback defaults: " + t);
        }
    }

    private void applyConfigToActiveViews() {
        boolean haptic = sConfig.hapticEnabled;
        boolean hasGesture = sConfig.hasAnyGesture();
        int lowThresh = sConfig.lowBattThreshold;
        final float capW = sConfig.capsuleWidthDp;
        final float capH = sConfig.capsuleHeightDp;
        List<CircularStatusView> alive = new ArrayList<>();
        synchronized (sActiveViews) {
            sActiveViews.removeIf(r -> r.get() == null);
            for (WeakReference<CircularStatusView> r : sActiveViews) {
                CircularStatusView v = r.get();
                if (v != null) alive.add(v);
            }
        }
        for (CircularStatusView v : alive) {
            v.post(() -> {
                v.hapticEnabled = haptic;
                v.hasGestureActive = hasGesture;
                v.setSize(capW, capH);
                if (v.lowBattThreshold != lowThresh) {
                    v.lowBattThreshold = lowThresh;
                    v.invalidate();
                }
            });
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void ensureControlReceiver(Context context) {
        if (sControlReceiverRegistered || context == null) return;
        sControlReceiverRegistered = true;
        Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;

        IntentFilter filter = new IntentFilter();
        filter.addAction(GestureConfig.ACTION_CONFIG_CHANGED);
        filter.addAction(GestureConfig.ACTION_REQUEST_TILES);

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String act = intent.getAction();
                if (GestureConfig.ACTION_CONFIG_CHANGED.equals(act)) {
                    sConfig.readFromIntent(intent);
                    applyConfigToActiveViews();
                } else if (GestureConfig.ACTION_REQUEST_TILES.equals(act)) {
                    sendLiveTilesReply(ctx);
                }
            }
        };

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                appCtx.registerReceiver(receiver, filter);
            }
        } catch (Throwable t) {
            sControlReceiverRegistered = false;
            XposedBridge.log("CapsuleBar control receiver fail: " + t);
        }
    }

    // ==================== 三重通道捕获快捷磁贴与触发 ====================

    private void recordHost(Object host) {
        if (host == null) return;
        synchronized (sQsHostRefs) {
            sQsHostRefs.removeIf(r -> r.get() == null);
            for (WeakReference<Object> r : sQsHostRefs) {
                if (r.get() == host) return;
            }
            sQsHostRefs.add(new WeakReference<>(host));
        }
    }

    private void recordTile(Object tile) {
        if (tile == null) return;
        String spec = readTileSpec(tile);
        if (spec != null && !spec.isEmpty()) {
            sDiscoveredTiles.put(spec, new WeakReference<>(tile));
        }
    }

    private void hookQsTilesAndHosts(ClassLoader cl) {
        // 通道 1：直接 Hook QSTileImpl（所有系统磁贴、OOS 定制磁贴、第三方 CustomTile 的共同基类）
        String[] tileBaseClasses = new String[]{
                "com.android.systemui.qs.tileimpl.QSTileImpl",
                "com.oplus.systemui.qs.tileimpl.OplusQSTileImpl"
        };
        for (String clsName : tileBaseClasses) {
            Class<?> c = XposedHelpers.findClassIfExists(clsName, cl);
            if (c == null) continue;
            XposedBridge.log("CapsuleBar: HOOK TileBase " + clsName);
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    recordTile(param.thisObject);
                }
            });
            for (String mName : new String[]{"setTileSpec", "refreshState", "handleStateUpdate", "getState"}) {
                try {
                    XposedBridge.hookAllMethods(c, mName, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            recordTile(param.thisObject);
                        }
                    });
                } catch (Throwable ignored) {}
            }
        }

        // 通道 2：Hook Android 13-16 与 OOS16 的各类 QSHost / Adapter / Interactor
        String[] hostClasses = new String[]{
                "com.android.systemui.qs.QSTileHost",
                "com.android.systemui.qs.QSHostAdapter",
                "com.oplus.systemui.qs.OplusQSTileHost",
                "com.oplus.systemui.qs.OplusQSHostAdapter",
                "com.android.systemui.qs.pipeline.domain.interactor.CurrentTilesInteractorImpl"
        };
        for (String clsName : hostClasses) {
            Class<?> c = XposedHelpers.findClassIfExists(clsName, cl);
            if (c == null) continue;
            XposedBridge.log("CapsuleBar: HOOK QSHost " + clsName);
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    recordHost(param.thisObject);
                }
            });
            for (String mName : new String[]{"getTiles", "onTuningChanged", "recreateTiles", "getCurrentTiles"}) {
                try {
                    XposedBridge.hookAllMethods(c, mName, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            recordHost(param.thisObject);
                        }
                    });
                } catch (Throwable ignored) {}
            }
        }
    }

    private Map<String, Object> collectLiveTileMap() {
        Map<String, Object> map = new LinkedHashMap<>();

        // 1) 从所有已捕获的 Host 拉取
        List<Object> hosts = new ArrayList<>();
        synchronized (sQsHostRefs) {
            sQsHostRefs.removeIf(r -> r.get() == null);
            for (WeakReference<Object> r : sQsHostRefs) {
                Object h = r.get();
                if (h != null) hosts.add(h);
            }
        }
        for (Object host : hosts) {
            extractTilesFromHost(host, map);
        }

        // 2) 合并直接从 QSTileImpl 捕获到的活体磁贴
        for (Map.Entry<String, WeakReference<Object>> e : sDiscoveredTiles.entrySet()) {
            Object tile = e.getValue().get();
            if (tile == null) {
                sDiscoveredTiles.remove(e.getKey());
                continue;
            }
            String spec = readTileSpec(tile);
            if (spec != null && !spec.isEmpty() && !map.containsKey(spec)) {
                map.put(spec, tile);
            }
        }
        return map;
    }

    private void extractTilesFromHost(Object host, Map<String, Object> out) {
        if (host == null) return;
        for (String mName : new String[]{"getTiles", "getCurrentTiles"}) {
            try {
                Object res = host.getClass().getMethod(mName).invoke(host);
                if (res instanceof Collection<?>) {
                    for (Object item : (Collection<?>) res) {
                        Object tile = unwrapTileModel(item);
                        String spec = readTileSpec(tile);
                        if (tile != null && spec != null && !spec.isEmpty()) {
                            out.put(spec, tile);
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        try {
            Class<?> c = host.getClass();
            while (c != null && c != Object.class) {
                for (Field f : c.getDeclaredFields()) {
                    if ("mTiles".equals(f.getName()) && Map.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        Object mapObj = f.get(host);
                        if (mapObj instanceof Map<?, ?>) {
                            for (Object tile : ((Map<?, ?>) mapObj).values()) {
                                String spec = readTileSpec(tile);
                                if (tile != null && spec != null && !spec.isEmpty()) {
                                    out.put(spec, tile);
                                }
                            }
                        }
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Android 15/16 CurrentTilesInteractor 的 TileModel 包装类内含 tile 字段，自动解包。
     */
    private Object unwrapTileModel(Object item) {
        if (item == null) return null;
        try {
            Method m = item.getClass().getMethod("getTile");
            Object inner = m.invoke(item);
            if (inner != null) return inner;
        } catch (Throwable ignored) {}
        return item;
    }

    private String readTileSpec(Object tile) {
        if (tile == null) return "";
        try {
            Object s = tile.getClass().getMethod("getTileSpec").invoke(tile);
            if (s != null) return s.toString();
        } catch (Throwable ignored) {}
        try {
            Object s = XposedHelpers.getObjectField(tile, "mTileSpec");
            if (s != null) return s.toString();
        } catch (Throwable ignored) {}
        return "";
    }

    private String readTileLabel(Object tile) {
        if (tile == null) return "";
        try {
            Object state = tile.getClass().getMethod("getState").invoke(tile);
            if (state != null) {
                Object label = XposedHelpers.getObjectField(state, "label");
                if (label != null && label.toString().trim().length() > 0) {
                    return label.toString().trim();
                }
            }
        } catch (Throwable ignored) {}
        try {
            Object label = tile.getClass().getMethod("getTileLabel").invoke(tile);
            if (label != null && label.toString().trim().length() > 0) {
                return label.toString().trim();
            }
        } catch (Throwable ignored) {}
        return readTileSpec(tile);
    }

    private void sendLiveTilesReply(Context context) {
        ArrayList<String> specs = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        try {
            Map<String, Object> liveMap = collectLiveTileMap();
            for (Map.Entry<String, Object> e : liveMap.entrySet()) {
                String spec = e.getKey();
                if (spec == null || spec.isEmpty() || !seen.add(spec)) continue;
                String label = readTileLabel(e.getValue());
                specs.add(spec);
                labels.add(label != null && !label.isEmpty() ? label : spec);
            }
        } catch (Throwable t) {
            XposedBridge.log("CapsuleBar collect tiles fail: " + t);
        }

        // 通道 3 兜底：从 Settings.Secure.sysui_qs_tiles 补充尚未实例化的磁贴 spec
        try {
            String raw = Settings.Secure.getString(context.getContentResolver(), "sysui_qs_tiles");
            if (raw != null && !raw.trim().isEmpty()) {
                for (String token : raw.split(",")) {
                    String s = token.trim();
                    if (!s.isEmpty() && seen.add(s)) {
                        specs.add(s);
                        labels.add(prettySpecFallback(s));
                    }
                }
            }
        } catch (Throwable ignored) {}

        Intent reply = new Intent(GestureConfig.ACTION_TILES_RESULT);
        reply.setPackage(GestureConfig.MODULE_PKG);
        reply.putStringArrayListExtra(GestureConfig.EXTRA_TILE_SPECS, specs);
        reply.putStringArrayListExtra(GestureConfig.EXTRA_TILE_LABELS, labels);
        try {
            context.sendBroadcast(reply);
            XposedBridge.log("CapsuleBar sent live tiles count=" + specs.size());
        } catch (Throwable t) {
            XposedBridge.log("CapsuleBar send tiles reply fail: " + t);
        }
    }

    private String prettySpecFallback(String spec) {
        if (spec.startsWith("custom(") && spec.endsWith(")")) {
            String inner = spec.substring(7, spec.length() - 1);
            int slash = inner.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < inner.length()) {
                return inner.substring(slash + 1).replace(".", "");
            }
        }
        return spec;
    }

    private String toggleQsTile(Context context, String targetSpecOrLabel) {
        if (targetSpecOrLabel == null || targetSpecOrLabel.trim().isEmpty()) {
            return "尚未设置目标快捷磁贴";
        }
        String query = targetSpecOrLabel.trim();
        Map<String, Object> tileMap = collectLiveTileMap();
        if (tileMap.isEmpty()) {
            return "未捕获到活体磁贴（请先下拉一次控制中心）";
        }

        Object matched = tileMap.get(query);
        if (matched == null) {
            for (Map.Entry<String, Object> e : tileMap.entrySet()) {
                String spec = e.getKey();
                String label = readTileLabel(e.getValue());
                if (query.equalsIgnoreCase(spec) || query.equalsIgnoreCase(label)) {
                    matched = e.getValue();
                    break;
                }
            }
        }
        if (matched == null) {
            String lowerQ = query.toLowerCase(Locale.US);
            for (Map.Entry<String, Object> e : tileMap.entrySet()) {
                String spec = e.getKey().toLowerCase(Locale.US);
                String label = readTileLabel(e.getValue()).toLowerCase(Locale.US);
                String cls = e.getValue().getClass().getName().toLowerCase(Locale.US);
                if (spec.contains(lowerQ) || label.contains(lowerQ) || cls.contains(lowerQ)) {
                    matched = e.getValue();
                    break;
                }
            }
        }

        if (matched == null) {
            return "未找到磁贴：" + query;
        }

        final Object targetTile = matched;
        final String displayLabel = readTileLabel(targetTile);
        boolean invoked = invokeTileClick(targetTile);
        return invoked ? ("已切换磁贴：" + displayLabel) : ("磁贴触发失败：" + displayLabel);
    }

    private boolean invokeTileClick(Object tile) {
        try {
            Method clickOne = null;
            Method clickZero = null;
            for (Method m : tile.getClass().getMethods()) {
                if (!"click".equals(m.getName())) continue;
                if (m.getParameterTypes().length == 1) {
                    clickOne = m;
                    break;
                } else if (m.getParameterTypes().length == 0) {
                    clickZero = m;
                }
            }
            if (clickOne != null) {
                final Method fM = clickOne;
                new Handler(Looper.getMainLooper()).post(() -> {
                    try { fM.invoke(tile, new Object[]{null}); }
                    catch (Throwable t) { XposedBridge.log("CapsuleBar click(1) err: " + t); }
                });
                return true;
            }
            if (clickZero != null) {
                final Method fM = clickZero;
                new Handler(Looper.getMainLooper()).post(() -> {
                    try { fM.invoke(tile); }
                    catch (Throwable t) { XposedBridge.log("CapsuleBar click(0) err: " + t); }
                });
                return true;
            }
            // 兜底：尝试受保护的 handleClick
            Class<?> c = tile.getClass();
            while (c != null && c != Object.class) {
                for (Method m : c.getDeclaredMethods()) {
                    if ("handleClick".equals(m.getName()) && m.getParameterTypes().length <= 1) {
                        m.setAccessible(true);
                        final Method fM = m;
                        new Handler(Looper.getMainLooper()).post(() -> {
                            try {
                                if (fM.getParameterTypes().length == 1) fM.invoke(tile, new Object[]{null});
                                else fM.invoke(tile);
                            } catch (Throwable t) {
                                XposedBridge.log("CapsuleBar handleClick err: " + t);
                            }
                        });
                        return true;
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable t) {
            XposedBridge.log("CapsuleBar invokeTileClick fail: " + t);
        }
        return false;
    }

    // ==================== 隐藏原生图标（信号/Wi-Fi/电池/无卡/VPN钥匙） ====================

    private boolean isSignalOrWifiView(Object obj) {
        if (!(obj instanceof View)) return false;
        View v = (View) obj;
        if ("circular_status_view".equals(v.getTag())) return false;
        if (isInsideQuickStatusBar(v)) return false;

        String cls = v.getClass().getName();
        return cls.contains("ModernStatusBarWifiView")
            || cls.contains("ModernStatusBarMobileView")
            || cls.contains("StatusBarWifiView")
            || cls.contains("StatusBarMobileView");
    }

    private void hookHierarchyVisibility(Class<?> startClass) {
        Class<?> curr = startClass;
        while (curr != null && curr != ViewGroup.class && curr != View.class && curr != Object.class) {
            if (sHookedClasses.add(curr)) {
                try {
                    XposedBridge.hookAllMethods(curr, "isIconVisible", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (isSignalOrWifiView(param.thisObject)) {
                                param.setResult(false);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedBridge.hookAllMethods(curr, "getVisibleState", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (isSignalOrWifiView(param.thisObject)) {
                                param.setResult(2);
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                try {
                    XposedBridge.hookAllMethods(curr, "setVisibleState", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (isSignalOrWifiView(param.thisObject) && param.args != null && param.args.length > 0) {
                                param.args[0] = 2;
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }
            curr = curr.getSuperclass();
        }
    }

    private void collapseModernSignalSlots(ClassLoader cl) {
        String[] slotClasses = new String[]{
            "com.android.systemui.statusbar.pipeline.wifi.ui.view.ModernStatusBarWifiView",
            "com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernStatusBarMobileView",
            "com.android.systemui.statusbar.StatusBarWifiView",
            "com.android.systemui.statusbar.StatusBarMobileView",
            "com.oplus.systemui.statusbar.phone.signal.widget.OplusModernStatusBarWifiView",
            "com.oplus.systemui.statusbar.phone.signal.widget.OplusModernStatusBarMobileView"
        };
        for (String clsName : slotClasses) {
            Class<?> c = XposedHelpers.findClassIfExists(clsName, cl);
            if (c == null) continue;
            hookHierarchyVisibility(c);
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    final View v = (View) param.thisObject;
                    v.post(() -> deferredGoneIfNotQs(v, 0));
                }
            });
        }

        String[] statusIconClasses = new String[]{
            "com.android.systemui.statusbar.StatusBarIconView",
            "com.oplus.systemui.statusbar.widget.StatIconView"
        };
        for (String icName : statusIconClasses) {
            Class<?> ic = XposedHelpers.findClassIfExists(icName, cl);
            if (ic == null) continue;
            try {
                XposedBridge.hookAllMethods(ic, "isIconVisible", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.thisObject instanceof View && isHiddenSlotIcon((View) param.thisObject)) {
                            param.setResult(false);
                        }
                    }
                });
            } catch (Throwable ignored) {}
            try {
                XposedBridge.hookAllMethods(ic, "setVisibleState", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.thisObject instanceof View && isHiddenSlotIcon((View) param.thisObject)
                                && param.args != null && param.args.length > 0) {
                            param.args[0] = 2;
                        }
                    }
                });
            } catch (Throwable ignored) {}
        }

        Class<?> iconContainerClass = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.StatusIconContainer", cl);
        if (iconContainerClass != null) {
            XposedBridge.hookAllMethods(iconContainerClass, "onViewAdded", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof View) {
                        View child = (View) param.args[0];
                        if (!"circular_status_view".equals(child.getTag()) && !isInsideQuickStatusBar(child)) {
                            if (isSlotIconClass(child)) {
                                String slot = readStatIconSlot(child);
                                if (isTargetHiddenSlot(slot)) {
                                    killSlotIcon(child, slot);
                                }
                                child.postDelayed(() -> {
                                    try {
                                        String s2 = readStatIconSlot(child);
                                        if (isTargetHiddenSlot(s2)) {
                                            killSlotIcon(child, s2);
                                        }
                                    } catch (Throwable ignored) {}
                                }, 600);
                            }
                        }
                        if (isSignalOrWifiView(child)) {
                            child.setVisibility(View.GONE);
                        }
                    }
                }
            });
        }
    }

    private boolean isBatteryRelatedView(View v) {
        if (v == null || "circular_status_view".equals(v.getTag())) return false;
        if (isInsideQuickStatusBar(v)) return false;

        String cls = v.getClass().getName().toLowerCase(Locale.US);
        if (cls.contains("battery")) return true;

        int id = v.getId();
        if (id != View.NO_ID && id > 0) {
            try {
                String entry = v.getResources().getResourceEntryName(id).toLowerCase(Locale.US);
                if (entry.contains("battery")) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private boolean isSlotIconClass(View v) {
        if (v == null) return false;
        String cn = v.getClass().getName();
        return cn.endsWith("StatIconView")
                || cn.endsWith("StatusBarIconView")
                || cn.contains("StatusBarIconView");
    }

    private boolean isTargetHiddenSlot(String slot) {
        if (slot == null) return false;
        String lower = slot.toLowerCase(Locale.US);
        return lower.contains("nosim") || lower.contains("vpn");
    }

    private boolean isHiddenSlotIcon(View v) {
        if (v == null || "circular_status_view".equals(v.getTag())) return false;
        if (isInsideQuickStatusBar(v)) return false;
        if (!isSlotIconClass(v)) return false;
        return isTargetHiddenSlot(readStatIconSlot(v));
    }

    private void killSlotIcon(View child, String slot) {
        child.setVisibility(View.GONE);
        try { ((android.widget.ImageView) child).setImageDrawable(null); }
        catch (Throwable ignored) {}
    }

    private int resolveDataSlot(View view) {
        try {
            int dataSub = -1;
            try {
                Method m = SubscriptionManager.class.getMethod("getDefaultDataSubscriptionId");
                dataSub = (Integer) m.invoke(null);
            } catch (Throwable ignored) {}
            if (dataSub < 0) return -1;
            SubscriptionManager sm = (SubscriptionManager) view.getContext()
                    .getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            if (sm == null) return -1;
            List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
            if (subs == null) return -1;
            for (SubscriptionInfo si : subs) {
                if (si.getSubscriptionId() == dataSub) return si.getSimSlotIndex();
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private String readStatIconSlot(View v) {
        try {
            Method m = v.getClass().getMethod("getSlot");
            Object res = m.invoke(v);
            if (res instanceof String) return (String) res;
        } catch (Throwable ignored) {}
        try {
            Class<?> c = v.getClass();
            int levels = 0;
            while (c != null && c != Object.class && levels < 6) {
                for (Field f : c.getDeclaredFields()) {
                    if ("mSlot".equals(f.getName()) && f.getType() == String.class) {
                        f.setAccessible(true);
                        return (String) f.get(v);
                    }
                }
                c = c.getSuperclass();
                levels++;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void deferredGoneIfNotQs(View v, int depth) {
        if (v == null) return;
        if ("circular_status_view".equals(v.getTag())) return;
        if (isInsideQuickStatusBar(v)) return;
        if (v.getParent() == null && depth == 0) {
            v.postDelayed(() -> deferredGoneIfNotQs(v, 1), 600);
            return;
        }
        v.setVisibility(View.GONE);
    }

    private boolean isInsideQuickStatusBar(View v) {
        View p = v;
        while (p != null) {
            int id = p.getId();
            if (id != View.NO_ID && id > 0) {
                try {
                    String name = p.getResources().getResourceEntryName(id);
                    if (name.contains("quick_status_bar") || name.contains("qs_header")) {
                        return true;
                    }
                } catch (Throwable ignored) {}
            }
            if (p.getParent() instanceof View) p = (View) p.getParent();
            else break;
        }
        return false;
    }

    private void hideNativeBatteryViews(ClassLoader cl) {
        XposedHelpers.findAndHookMethod(View.class, "setVisibility", int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if ((int) param.args[0] == View.GONE) return;
                Object obj = param.thisObject;
                if (isSignalOrWifiView(obj) || (obj instanceof View && isBatteryRelatedView((View) obj))) {
                    param.args[0] = View.GONE;
                } else if (obj instanceof View && isHiddenSlotIcon((View) obj)) {
                    param.args[0] = View.GONE;
                    try { ((android.widget.ImageView) obj).setImageDrawable(null); }
                    catch (Throwable ignored) {}
                }
            }
        });

        String[] batClasses = new String[]{
            "com.android.systemui.battery.BatteryMeterView",
            "com.android.systemui.statusbar.pipeline.battery.ui.view.ModernStatusBarBatteryView",
            "com.oplus.systemui.statusbar.pipeline.battery.ui.view.StatBatteryMeterView",
            "com.oplus.systemui.statusbar.pipeline.battery.ui.view.BaseBatteryMeterView"
        };
        for (String clsName : batClasses) {
            Class<?> c = XposedHelpers.findClassIfExists(clsName, cl);
            if (c == null) continue;
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    final View v = (View) param.thisObject;
                    v.post(() -> deferredGoneIfNotQs(v, 0));
                }
            });
        }
    }

    private void hookDarkColorChange(ClassLoader cl) {
        Class<?> darkImpl = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.DarkIconDispatcherImpl", cl);
        if (darkImpl != null) {
            String[] tintMethodNames = new String[]{
                    "applyIconTint", "applyIconTint$3", "applyDarkIntensity", "setIconsDarkArea"
            };
            for (String m : tintMethodNames) {
                try {
                    XposedBridge.hookAllMethods(darkImpl, m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                int tint = (int) XposedHelpers.getObjectField(param.thisObject, "mIconTint");
                                List<CircularStatusView> alive = new ArrayList<>();
                                synchronized (sActiveViews) {
                                    sActiveViews.removeIf(r -> r.get() == null);
                                    for (WeakReference<CircularStatusView> r : sActiveViews) {
                                        CircularStatusView v = r.get();
                                        if (v != null) alive.add(v);
                                    }
                                }
                                for (CircularStatusView v : alive) {
                                    if (v.tintColor != tint) {
                                        v.tintColor = tint;
                                        v.postInvalidate();
                                    }
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                } catch (Throwable ignored) {}
            }
        }
    }

    // ==================== 容器挂载与数据绑定 ====================

    private void hookStatusBarContainers(ClassLoader cl) {
        Class<?> phoneSbClass = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView", cl);
        if (phoneSbClass != null) {
            XposedHelpers.findAndHookMethod(phoneSbClass, "onFinishInflate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    tryAttachToRoot((View) param.thisObject);
                }
            });
        }

        Class<?> fragClass = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment", cl);
        if (fragClass != null) {
            XposedHelpers.findAndHookMethod(fragClass, "onViewCreated", View.class, Bundle.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    tryAttachToRoot((View) param.args[0]);
                }
            });
        }

        Class<?> kgSbClass = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.KeyguardStatusBarView", cl);
        if (kgSbClass != null) {
            boolean declared = false;
            for (Method m : kgSbClass.getDeclaredMethods()) {
                if ("onFinishInflate".equals(m.getName())) { declared = true; break; }
            }
            if (declared) {
                XposedHelpers.findAndHookMethod(kgSbClass, "onFinishInflate", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        tryAttachToRoot((View) param.thisObject);
                    }
                });
            }
        }
    }

    private void purgeNativeChildrenRecursive(ViewGroup vg) {
        if (vg == null) return;
        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if ("circular_status_view".equals(child.getTag())) continue;
            if (isBatteryRelatedView(child) || isSignalOrWifiView(child) || isHiddenSlotIcon(child)) {
                if (isHiddenSlotIcon(child)) {
                    killSlotIcon(child, readStatIconSlot(child));
                } else {
                    child.setVisibility(View.GONE);
                }
                ViewGroup.LayoutParams lp = child.getLayoutParams();
                if (lp != null) {
                    lp.width = 0;
                    lp.height = 0;
                    child.setLayoutParams(lp);
                }
            } else if (child instanceof ViewGroup) {
                purgeNativeChildrenRecursive((ViewGroup) child);
            }
        }
    }

    private View findViewByClassName(View root, String className) {
        if (root == null || className == null) return null;
        if (className.equals(root.getClass().getName())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findViewByClassName(vg.getChildAt(i), className);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void tryAttachToRoot(View rootView) {
        if (rootView == null) return;
        Context context = rootView.getContext();
        ensureControlReceiver(context);

        if (rootView instanceof ViewGroup) {
            purgeNativeChildrenRecursive((ViewGroup) rootView);
        }

        String[] candidateIds = new String[]{
            "system_icons", "status_bar_end_side_content", "statusIcons", "batteryRemainingIcon"
        };
        ViewGroup targetContainer = null;

        for (String idName : candidateIds) {
            int resId = context.getResources().getIdentifier(idName, "id", "com.android.systemui");
            if (resId != 0) {
                View found = rootView.findViewById(resId);
                if (found instanceof ViewGroup) {
                    targetContainer = (ViewGroup) found;
                    break;
                }
            }
        }

        if (targetContainer == null) {
            View iconContainer = findViewByClassName(rootView, "com.android.systemui.statusbar.phone.StatusIconContainer");
            if (iconContainer != null && iconContainer.getParent() instanceof ViewGroup) {
                targetContainer = (ViewGroup) iconContainer.getParent();
            }
        }

        if (targetContainer == null) {
            int[] oosIds = new int[]{2131365212, 2131365222};
            for (int oosId : oosIds) {
                View found = rootView.findViewById(oosId);
                if (found instanceof ViewGroup) {
                    targetContainer = (ViewGroup) found;
                    break;
                }
            }
        }

        if (targetContainer == null || targetContainer.findViewWithTag("circular_status_view") != null) {
            return;
        }

        targetContainer.setClipChildren(false);
        targetContainer.setClipToPadding(false);

        targetContainer.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (!"circular_status_view".equals(child.getTag())) {
                    if (isBatteryRelatedView(child) || isSignalOrWifiView(child)) {
                        child.setVisibility(View.GONE);
                    } else if (isHiddenSlotIcon(child)) {
                        killSlotIcon(child, readStatIconSlot(child));
                    }
                }
            }
            @Override
            public void onChildViewRemoved(View parent, View child) {}
        });

        CircularStatusView circularView = new CircularStatusView(context);
        circularView.setTag("circular_status_view");
        circularView.hapticEnabled = sConfig.hapticEnabled;
        circularView.hasGestureActive = sConfig.hasAnyGesture();
        circularView.lowBattThreshold = sConfig.lowBattThreshold;
        circularView.setSize(sConfig.capsuleWidthDp, sConfig.capsuleHeightDp);

        // 单击手势
        circularView.setOnClickListener(v -> GestureExecutor.execute(
                context, sConfig.tapAction, sConfig.tapTileSpec,
                sConfig.toastEnabled, this::toggleQsTile));

        // 长按手势
        circularView.setOnLongClickListener(v -> {
            if (GestureConfig.ACTION_NONE.equals(sConfig.longAction)) return false;
            GestureExecutor.execute(
                    context, sConfig.longAction, sConfig.longTileSpec,
                    sConfig.toastEnabled, this::toggleQsTile);
            return true;
        });

        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMarginStart((int) (2 * density));
        lp.setMarginEnd((int) (2 * density));

        targetContainer.addView(circularView, lp);
        synchronized (sActiveViews) {
            sActiveViews.removeIf(r -> r.get() == null);
            sActiveViews.add(new WeakReference<>(circularView));
        }
        bindSystemData(context, circularView);
    }

    @SuppressLint("MissingPermission")
    private void bindSystemData(Context context, final CircularStatusView view) {
        try {
            // 1. 电池电量与充电状态监听
            context.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    if (level >= 0 && scale > 0) {
                        final int pct = (level * 100) / scale;
                        view.post(() -> {
                            view.setBatteryLevel(pct);
                        });
                    }
                    boolean charging = (status == BatteryManager.BATTERY_STATUS_CHARGING ||
                                        status == BatteryManager.BATTERY_STATUS_FULL);
                    view.post(() -> view.setChargingState(charging));
                }
            }, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));

            // Battery saver is independent from charging and low-battery state.  Keep it
            // observable so the capsule can use its dedicated amber treatment immediately.
            final PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            final Runnable updatePowerSave = () -> {
                boolean enabled = false;
                try { enabled = powerManager != null && powerManager.isPowerSaveMode(); }
                catch (Throwable ignored) {}
                final boolean current = enabled;
                view.post(() -> view.setPowerSaveMode(current));
            };
            updatePowerSave.run();
            IntentFilter powerSaveFilter = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent intent) {
                    updatePowerSave.run();
                }
            }, powerSaveFilter);

            // 2. Wi-Fi 连接与强度监听
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
            cm.registerNetworkCallback(req, new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    view.post(() -> view.setWifiState(true, view.wifiLevel));
                }
                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    int rssi = caps.getSignalStrength();
                    // continuous 0..100 so the dots react smoothly instead of stepping 0..4
                    // getSignalStrength() is a 0..100 level on recent releases but dBm on older
                    // ones, so both forms have to be accepted.
                    int raw = caps.getSignalStrength();
                    int lvl;
                    if (raw == SignalStrength.INVALID) {
                        lvl = 0;
                    } else if (raw >= 0 && raw <= 100) {
                        lvl = raw;
                    } else {
                        lvl = Math.max(0, Math.min(100, wm.calculateSignalLevel(raw) * 25));
                    }
                    view.post(() -> view.setWifiState(true, lvl));
                }
                @Override
                public void onLost(Network network) {
                    view.post(() -> view.setWifiState(false, 0));
                }
            });

            // 3. 虚拟专用网络三源状态探测（仅用于内部网络图标的莫奈取色指示）
            final boolean[] mUp = {false}, mWifi = {false}, mCell = {false};
            final int[] mSlot = {-1};
            final boolean[] legacyUp = {false};
            final boolean[] tunUp = {false};
            final String[] vpnNetStr = {null};
            final Runnable applyVpnVisual = () -> {
                boolean vpnOnWifi;
                int vpnSlot;
                if (mUp[0]) {
                    vpnOnWifi = mWifi[0] && !mCell[0];
                    vpnSlot = mCell[0] ? mSlot[0] : -1;
                } else if (legacyUp[0] || tunUp[0]) {
                    vpnOnWifi = view.wifiConnected;
                    vpnSlot = view.wifiConnected ? -1 : resolveDataSlot(view);
                } else {
                    vpnOnWifi = false;
                    vpnSlot = -1;
                }
                if (view.vpnOnWifi != vpnOnWifi || view.vpnCellularSlot != vpnSlot) {
                    view.vpnOnWifi = vpnOnWifi;
                    view.vpnCellularSlot = vpnSlot;
                    view.invalidate();
                }
            };

            try {
                NetworkRequest allReq = new NetworkRequest.Builder().clearCapabilities().build();
                cm.registerNetworkCallback(allReq, new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return;
                        vpnNetStr[0] = String.valueOf(network);
                        final boolean w = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                        final boolean c = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
                        final int s = c ? resolveDataSlot(view) : -1;
                        view.post(() -> {
                            mUp[0] = true; mWifi[0] = w; mCell[0] = c; mSlot[0] = s;
                            applyVpnVisual.run();
                        });
                    }
                    @Override
                    public void onLost(Network network) {
                        if (vpnNetStr[0] == null || !vpnNetStr[0].equals(String.valueOf(network))) return;
                        view.post(() -> {
                            mUp[0] = false; mWifi[0] = false; mCell[0] = false; mSlot[0] = -1;
                            vpnNetStr[0] = null;
                            applyVpnVisual.run();
                        });
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log("CapsuleBar VPN-listener FAIL: " + t);
            }

            final Runnable pollLegacy = new Runnable() {
                @Override
                public void run() {
                    boolean up = false, tun = false;
                    try {
                        Method m = ConnectivityManager.class.getMethod("getNetworkInfo", int.class);
                        Object ni = m.invoke(cm, 17);
                        if (ni != null) {
                            Method isc = ni.getClass().getMethod("isConnected");
                            up = (Boolean) isc.invoke(ni);
                        }
                    } catch (Throwable ignored) {}
                    try {
                        Enumeration<java.net.NetworkInterface> ens =
                                java.net.NetworkInterface.getNetworkInterfaces();
                        while (ens != null && ens.hasMoreElements()) {
                            java.net.NetworkInterface nif = ens.nextElement();
                            String n = nif.getName();
                            if (n == null || !(n.startsWith("tun") || n.startsWith("tap"))) continue;
                            try {
                                if (nif.isUp()) { tun = true; break; }
                            } catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                    legacyUp[0] = up;
                    tunUp[0] = tun;
                    view.post(applyVpnVisual);
                    view.postDelayed(this, 2000);
                }
            };
            view.postDelayed(pollLegacy, 1500);

            // 4. 动态 SIM 卡与实时信号/制式（4点=4G / 5点=5G）追踪
            SubscriptionManager sm = (SubscriptionManager) context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            try {
                SignalTracker tracker = new SignalTracker(context, sm, tm, view);
                tracker.register();
            } catch (Throwable t) {
                XposedBridge.log("CapsuleBar tracker fail: " + t);
            }
        } catch (Throwable t) {
            XposedBridge.log("CapsuleBar 数据绑定异常: " + t.getMessage());
        }
    }

    /** Converts a SignalStrength report into a 0..100 percentage. */
    private static int toPercent(SignalStrength sig) {
        try {
            List<CellSignalStrength> bars = sig.getCellSignalStrengths();
            int best = 0;
            if (bars != null) {
                for (CellSignalStrength b : bars) {
                    int asu = b.getAsuLevel();
                    if (asu >= 0 && asu <= 100 && asu > best) best = asu;
                    int coarse = Math.max(0, Math.min(4, b.getLevel())) * 25;
                    if (coarse > best) best = coarse;
                }
            }
            if (best <= 0) best = Math.max(0, Math.min(4, sig.getLevel())) * 25;
            return Math.max(0, Math.min(100, best));
        } catch (Throwable t) {
            return 0;
        }
    }

    private static class SignalTracker {
        private final Context context;
        private final SubscriptionManager sm;
        private final TelephonyManager tm;
        private final CircularStatusView view;
        private final List<ActiveSubBinding> activeBindings = new ArrayList<>();

        private static class ActiveSubBinding {
            final TelephonyManager subTm;
            final MySignalCallback callback;
            ActiveSubBinding(TelephonyManager subTm, MySignalCallback callback) {
                this.subTm = subTm;
                this.callback = callback;
            }
        }

        SignalTracker(Context context, SubscriptionManager sm, TelephonyManager tm, CircularStatusView view) {
            this.context = context;
            this.sm = sm;
            this.tm = tm;
            this.view = view;
        }

        @SuppressLint("MissingPermission")
        void register() {
            refreshSubscriptions();

            sm.addOnSubscriptionsChangedListener(context.getMainExecutor(), new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override
                public void onSubscriptionsChanged() {
                    refreshSubscriptions();
                }
            });

            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
            filter.addAction("android.intent.action.SIM_STATE_CHANGED");
            context.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    view.postDelayed(() -> refreshSubscriptions(), 300);
                }
            }, filter);
        }

        @SuppressLint("MissingPermission")
        synchronized void refreshSubscriptions() {
            for (ActiveSubBinding b : activeBindings) {
                try {
                    b.subTm.unregisterTelephonyCallback(b.callback);
                } catch (Throwable ignored) {}
            }
            activeBindings.clear();

            boolean airplaneOn = Settings.Global.getInt(
                    context.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0;

            List<SubscriptionInfo> subs = null;
            try {
                subs = sm.getActiveSubscriptionInfoList();
            } catch (Throwable t) {
                XposedBridge.log("CapsuleBar 获取 SIM 列表异常: " + t.getMessage());
            }

            XposedBridge.log("CapsuleBar SIM list size=" + (subs == null ? -1 : subs.size()));
            if (subs == null || subs.isEmpty()) {
                view.post(() -> {
                    // 无卡时 sim1/sim2 均置 -1，CircularStatusView 自动在底边保留 4 个变暗的点
                    view.sim1Level = -1;
                    view.sim2Level = -1;
                    view.sim1Is5G = false;
                    view.sim2Is5G = false;
                    view.sim1Roam = false;
                    view.sim2Roam = false;
                    view.invalidate();
                });
                return;
            }

            boolean hasSlot0 = false, hasSlot1 = false;
            for (SubscriptionInfo si : subs) {
                int slot = si.getSimSlotIndex();
                if (slot == 0) hasSlot0 = true;
                else if (slot == 1) hasSlot1 = true;
            }
            final int initSim1 = hasSlot0 ? 0 : -1;
            final int initSim2 = hasSlot1 ? 0 : -1;
            view.post(() -> {
                view.sim1Level = initSim1;
                view.sim2Level = initSim2;
                if (initSim1 < 0) { view.sim1Is5G = false; view.sim1Roam = false; }
                if (initSim2 < 0) { view.sim2Is5G = false; view.sim2Roam = false; }
                view.invalidate();
            });

            for (int i = 0; i < subs.size(); i++) {
                int realSlot = subs.get(i).getSimSlotIndex();
                if (realSlot < 0 || realSlot > 1) continue;
                int subId = subs.get(i).getSubscriptionId();
                TelephonyManager subTm = tm.createForSubscriptionId(subId);
                MySignalCallback cb = new MySignalCallback(view, realSlot, airplaneOn);

                try {
                    ServiceState ss = subTm.getServiceState();
                    SignalStrength sig = subTm.getSignalStrength();
                    cb.updateImmediate(ss, sig);
                } catch (Throwable ignored) {}

                try {
                    subTm.registerTelephonyCallback(context.getMainExecutor(), cb);
                    activeBindings.add(new ActiveSubBinding(subTm, cb));
                } catch (Throwable ignored) {}
            }
        }
    }

    private static class MySignalCallback extends TelephonyCallback
            implements TelephonyCallback.SignalStrengthsListener, TelephonyCallback.ServiceStateListener,
            TelephonyCallback.DisplayInfoListener {
        private final CircularStatusView view;
        private final int slotIdx;
        private boolean inService;
        private int lastLevel = 0;
        private boolean is5G = false;
        private boolean roaming = false;

        MySignalCallback(CircularStatusView view, int slotIdx, boolean airplaneOn) {
            this.view = view;
            this.slotIdx = slotIdx;
            this.inService = !airplaneOn;
        }

        void updateImmediate(ServiceState ss, SignalStrength sig) {
            if (ss != null) {
                inService = (ss.getState() == ServiceState.STATE_IN_SERVICE);
                try { roaming = ss.getRoaming(); } catch (Throwable ignored) {}
            }
            if (sig != null) {
                lastLevel = toPercent(sig);
            }
            XposedBridge.log("CapsuleBar cell slot=" + slotIdx + " level=" + lastLevel + " inService=" + inService);
            dispatchLevel();
            dispatchMeta();
        }

        @Override
        public void onServiceStateChanged(ServiceState serviceState) {
            inService = (serviceState != null && serviceState.getState() == ServiceState.STATE_IN_SERVICE);
            if (serviceState != null) {
                try { roaming = serviceState.getRoaming(); } catch (Throwable ignored) {}
            }
            dispatchLevel();
            dispatchMeta();
        }

        @Override
        public void onSignalStrengthsChanged(SignalStrength signalStrength) {
            if (signalStrength != null) {
                lastLevel = toPercent(signalStrength);
            }
            dispatchLevel();
        }

        @Override
        public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
            try {
                int nt = info.getNetworkType();
                int ov = info.getOverrideNetworkType();
                boolean nr = (nt == TelephonyManager.NETWORK_TYPE_NR)
                        || (ov == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA)
                        || (ov == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED);
                boolean r = info.isRoaming();
                if (nr != is5G || r != roaming) {
                    is5G = nr;
                    roaming = r;
                    dispatchMeta();
                }
            } catch (Throwable t) {
                XposedBridge.log("CapsuleBar onDisplayInfoChanged 异常: " + t);
            }
        }

        private void dispatchMeta() {
            final boolean nr = is5G;
            final boolean roam = roaming;
            view.post(() -> {
                if (slotIdx == 0) {
                    view.sim1Is5G = nr;
                    view.sim1Roam = roam;
                } else {
                    view.sim2Is5G = nr;
                    view.sim2Roam = roam;
                }
                view.invalidate();
            });
        }

        private void dispatchLevel() {
            final int effectiveLevel = lastLevel;   // a reported bar already means there is signal
            view.post(() -> {
                if (slotIdx == 0) {
                    view.sim1Level = effectiveLevel;
                } else {
                    view.sim2Level = effectiveLevel;
                }
                view.invalidate();
            });
        }
    }
}
