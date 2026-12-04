package com.circular.evox;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.*;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

public class CircularStatusView extends View {
    private boolean geoLogged = false;
    private static boolean sAliveLogged = false;

    public int batteryLevel = 91;
    public boolean isCharging = false;
    /** System battery saver is active. The battery stroke uses a warm amber color. */
    public boolean powerSaveMode = false;
    public boolean wifiConnected = false;
    public int wifiLevel = 0;

    // sim1Level: 0~4 表示卡1信号强度（顶边），<0 表示无卡
    public int sim1Level = 0;
    // sim2Level: >=0 表示卡2信号强度（底边），<0 表示单卡/无卡
    public int sim2Level = -1;
    // 5G 标记：true 用 5 颗点，false（4G/其它）用 4 颗点；不再绘制制式数字
    public boolean sim1Is5G = false;
    public boolean sim2Is5G = false;
    // 漫游标记，true 时在信号点阵右侧画 "R"
    public boolean sim1Roam = false;
    public boolean sim2Roam = false;

    // 低电量红条阈值（低于或等于该值且未充电时，电量条变为符合莫奈规范的红色；0 表示关闭）
    public int lowBattThreshold = GestureConfig.DEFAULT_LOW_BATT_THRESHOLD;

    // 虚拟专用网络路径指示：在线时将对应内部网络图标染为较充电条略深的系统莫奈取色
    public boolean vpnOnWifi = false;
    public int vpnCellularSlot = -1;

    // 手势交互开关（由 MainHook 随配置热更新）
    public boolean hapticEnabled = true;
    public boolean hasGestureActive = true;

    public float widthDp = 50f;
    public float heightDp = 22.5f;
    public int tintColor = Color.WHITE;

    private float chargeAnimFraction = 1f;
    private ValueAnimator chargeAnimator;
    private float displayedBatteryLevel = 91f;
    private boolean hasBatteryLevel = false;
    private ValueAnimator batteryLevelAnimator;
    private float wifiVisibility = 0f;
    private ValueAnimator wifiAnimator;

    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

    private final Path ccwPath = new Path();
    private final Path progressPath = new Path();
    private final PathMeasure pathMeasure = new PathMeasure();

    public CircularStatusView(Context context) {
        super(context);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        textPaint.setFakeBoldText(true);
    }

    private float dp2px(float dp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics());
    }

    public void setChargingState(boolean charging) {
        if (this.isCharging == charging) return;
        this.isCharging = charging;
        if (charging) {
            startChargeAnimationOnce();
        } else {
            stopChargeAnimation();
        }
        invalidate();
    }

    /**
     * Smooth the perimeter progress instead of letting broadcasts make the stroke jump.
     * The first system value is applied directly so a newly attached status bar does not
     * animate from the placeholder level.
     */
    public void setBatteryLevel(int level) {
        int safeLevel = Math.max(0, Math.min(100, level));
        batteryLevel = safeLevel;
        if (!hasBatteryLevel) {
            hasBatteryLevel = true;
            displayedBatteryLevel = safeLevel;
            invalidate();
            return;
        }
        if (Math.round(displayedBatteryLevel) == safeLevel) {
            invalidate();
            return;
        }
        if (batteryLevelAnimator != null) batteryLevelAnimator.cancel();
        batteryLevelAnimator = ValueAnimator.ofFloat(displayedBatteryLevel, safeLevel);
        batteryLevelAnimator.setDuration(280);
        batteryLevelAnimator.setInterpolator(new DecelerateInterpolator());
        batteryLevelAnimator.addUpdateListener(anim -> {
            displayedBatteryLevel = (float) anim.getAnimatedValue();
            invalidate();
        });
        batteryLevelAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                displayedBatteryLevel = safeLevel;
                batteryLevelAnimator = null;
                invalidate();
            }
        });
        batteryLevelAnimator.start();
    }

    public void setPowerSaveMode(boolean enabled) {
        if (powerSaveMode == enabled) return;
        powerSaveMode = enabled;
        invalidate();
    }

    /** Fades the Wi-Fi glyph in and out; an off radio finishes at true absence. */
    public void setWifiState(boolean connected, int level) {
        float target = connected ? 1f : 0f;
        wifiConnected = connected;
        if (connected) wifiLevel = Math.max(0, Math.min(4, level));
        if (Math.abs(wifiVisibility - target) < 0.01f) {
            wifiVisibility = target;
            invalidate();
            return;
        }
        if (wifiAnimator != null) wifiAnimator.cancel();
        wifiAnimator = ValueAnimator.ofFloat(wifiVisibility, target);
        wifiAnimator.setDuration(180);
        wifiAnimator.setInterpolator(new DecelerateInterpolator());
        wifiAnimator.addUpdateListener(anim -> {
            wifiVisibility = (float) anim.getAnimatedValue();
            invalidate();
        });
        wifiAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                wifiVisibility = target;
                if (!connected) wifiLevel = 0;
                wifiAnimator = null;
                invalidate();
            }
        });
        wifiAnimator.start();
    }

    private void startChargeAnimationOnce() {
        stopChargeAnimation();
        chargeAnimFraction = 0f;
        chargeAnimator = ValueAnimator.ofFloat(0f, 1f);
        chargeAnimator.setDuration(1100);
        chargeAnimator.setRepeatCount(0);
        chargeAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        chargeAnimator.addUpdateListener(anim -> {
            chargeAnimFraction = (float) anim.getAnimatedValue();
            invalidate();
        });
        chargeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                chargeAnimFraction = 1f;
                chargeAnimator = null;
                invalidate();
            }
        });
        chargeAnimator.start();
    }

    private void stopChargeAnimation() {
        if (chargeAnimator != null) {
            chargeAnimator.cancel();
            chargeAnimator = null;
        }
        chargeAnimFraction = 1f;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isCharging && chargeAnimFraction < 1f && chargeAnimator == null) {
            startChargeAnimationOnce();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (chargeAnimator != null) {
            chargeAnimator.cancel();
            chargeAnimator = null;
        }
        if (batteryLevelAnimator != null) {
            batteryLevelAnimator.cancel();
            batteryLevelAnimator = null;
        }
        if (wifiAnimator != null) {
            wifiAnimator.cancel();
            wifiAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    /**
     * 充电电量条使用的浅莫奈取色（system_accent1_200/300/100）。
     */
    private int resolveMonetColor() {
        int col = lookupSystemColor(new String[]{
                "system_accent1_200",
                "system_accent1_300",
                "system_accent1_100"
        });
        if (col != 0) return col;
        Context ctx = getContext();
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true)) {
            return tv.data;
        }
        return Color.parseColor("#60A5FA");
    }

    /**
     * 虚拟专用网络在线时的内部网络图标莫奈取色：
     * - 柔和明亮，仅比充电条（accent1_200）稍深一档，避免深色状态栏发暗；
     * - 深色状态栏（浅色图标）：accent1_300 -> 400 -> 200；
     * - 浅色状态栏（深色图标）：accent1_500 -> 400 -> 600。
     */
    private int resolveVpnMonetColor() {
        boolean isDarkIcons = isDarkColor(tintColor);
        String[] resNames = isDarkIcons
                ? new String[]{"system_accent1_500", "system_accent1_400", "system_accent1_600"}
                : new String[]{"system_accent1_300", "system_accent1_400", "system_accent1_200"};
        int col = lookupSystemColor(resNames);
        if (col != 0) return col;

        int base = resolveMonetColor();
        float[] hsv = new float[3];
        Color.colorToHSV(base, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.15f);
        hsv[2] = Math.max(0.40f, hsv[2] * (isDarkIcons ? 0.78f : 0.88f));
        return Color.HSVToColor(hsv);
    }

    /**
     * 低电量电量条使用的 Material 3 / 莫奈规范红色（Error 色阶）：
     * - 深色状态栏（浅色图标）：优先 system_error_300 / M3 Error70 (#FF897D)；
     * - 浅色状态栏（深色图标）：优先 system_error_600 / M3 Error40 (#BA1A1A)。
     */
    private int resolveMonetErrorRed() {
        boolean isDarkIcons = isDarkColor(tintColor);
        String[] resNames = isDarkIcons
                ? new String[]{"system_error_600", "system_error_500"}
                : new String[]{"system_error_300", "system_error_200"};
        int col = lookupSystemColor(resNames);
        if (col != 0) return col;
        return isDarkIcons ? Color.parseColor("#BA1A1A") : Color.parseColor("#FF897D");
    }

    /** High-contrast amber, deliberately distinct from the low-battery error red. */
    private int resolvePowerSaveAmber() {
        // On a light status bar, icons need the darker shade; on a dark bar, use the warm light shade.
        return isDarkColor(tintColor)
                ? Color.parseColor("#C46A00")
                : Color.parseColor("#FFC04D");
    }

    private int lookupSystemColor(String[] names) {
        Context ctx = getContext();
        Resources res = ctx.getResources();
        for (String name : names) {
            int id = res.getIdentifier(name, "color", "android");
            if (id != 0) {
                try {
                    return res.getColor(id, ctx.getTheme());
                } catch (Throwable ignored) {}
            }
        }
        return 0;
    }

    private boolean isDarkColor(int color) {
        double lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color);
        return lum < 128.0;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int wPx = (int) dp2px(widthDp);
        int hPx = (int) dp2px(heightDp);
        setMeasuredDimension(wPx, hPx);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        if (!sAliveLogged) {
            sAliveLogged = true;
            try {
                de.robv.android.xposed.XposedBridge.log("CapsuleBar ALIVE v47"
                        + " w=" + (int) w + " h=" + (int) h);
            } catch (Throwable ignored) {}
        }

        float strokeW = h * 0.085f;
        float pad = strokeW * 0.78f;
        float left = pad;
        float top = pad;
        float right = w - pad;
        float bottom = h - pad;
        float radius = (bottom - top) / 2f;
        float cy = (top + bottom) / 2f;

        float wifiCx = left + radius * 1.15f;

        float dotRadius = Math.max(1.5f, strokeW * 0.70f);
        // 去掉制式数字后空间宽裕，点距放宽排开更舒展
        float dotSpacing = w * 0.092f;
        float metaTextSize = h * 0.24f;
        float straightLeft = left + radius;
        float straightRight = right - radius;

        // 卡1在顶行、卡2在底行；若两卡皆无，底边保留 4 个变暗的点
        boolean hasSim1 = (sim1Level >= 0);
        boolean hasSim2 = (sim2Level >= 0);
        boolean noSimFallback = (!hasSim1 && !hasSim2);

        boolean hasTopDots = hasSim1;
        boolean hasBottomDots = hasSim2 || noSimFallback;

        int topDotCount = sim1Is5G ? 5 : 4;
        int botDotCount = (hasSim2 && sim2Is5G) ? 5 : 4;

        float[] topGroup = hasTopDots
                ? rowGroup(straightLeft, straightRight, topDotCount, sim1Roam, dotSpacing, dotRadius, metaTextSize)
                : null;
        float[] botGroup = hasBottomDots
                ? rowGroup(straightLeft, straightRight, botDotCount, hasSim2 && sim2Roam, dotSpacing, dotRadius, metaTextSize)
                : null;

        float botGapLeft = hasBottomDots ? botGroup[0] : straightLeft;
        float botGapRight = hasBottomDots ? botGroup[1] : straightRight;
        float topGapLeft = hasTopDots ? topGroup[0] : straightLeft;
        float topGapRight = hasTopDots ? topGroup[1] : straightRight;

        ccwPath.reset();
        ccwPath.moveTo(botGapLeft, bottom);
        if (botGapLeft > left + radius) {
            ccwPath.lineTo(left + radius, bottom);
        }
        ccwPath.arcTo(new RectF(left, top, left + 2f * radius, bottom), 90f, 180f, false);

        if (hasTopDots) {
            if (topGapLeft > left + radius) {
                ccwPath.lineTo(topGapLeft, top);
            }
            ccwPath.moveTo(topGapRight, top);
        }
        if (right - radius > (hasTopDots ? topGapRight : left + radius)) {
            ccwPath.lineTo(right - radius, top);
        }
        ccwPath.arcTo(new RectF(right - 2f * radius, top, right, bottom), -90f, 180f, false);

        if (hasBottomDots) {
            if (right - radius > botGapRight) {
                ccwPath.lineTo(botGapRight, bottom);
            }
        } else {
            ccwPath.lineTo(botGapLeft, bottom);
        }

        strokePaint.setStrokeWidth(strokeW);
        strokePaint.setColor(adjustAlpha(tintColor, 0.25f));
        canvas.drawPath(ccwPath, strokePaint);

        pathMeasure.setPath(ccwPath, false);
        float seg1Len = pathMeasure.getLength();
        float seg2Len = 0f;
        if (pathMeasure.nextContour()) {
            seg2Len = pathMeasure.getLength();
        }
        float totalLen = seg1Len + seg2Len;

        float clampedPct = Math.max(0f, Math.min(1f, displayedBatteryLevel / 100f));
        float targetLen = totalLen * clampedPct;
        // 颜色优先级：充电 > 省电暖橙 > 低电量红 > 默认前景色。
        // 省电不是故障状态，因此不能复用低电量红。
        boolean isLowBattRed = (lowBattThreshold > 0 && batteryLevel <= lowBattThreshold);
        int activeBarColor = isCharging
                ? resolveMonetColor()
                : (powerSaveMode ? resolvePowerSaveAmber()
                : (isLowBattRed ? resolveMonetErrorRed() : tintColor));
        float drawLen = isCharging ? (targetLen * chargeAnimFraction) : targetLen;

        if (drawLen > 0f) {
            strokePaint.setColor(activeBarColor);
            pathMeasure.setPath(ccwPath, false);
            progressPath.reset();
            float firstDraw = Math.min(drawLen, seg1Len);
            if (firstDraw > 0f) {
                pathMeasure.getSegment(0f, firstDraw, progressPath, true);
                canvas.drawPath(progressPath, strokePaint);
            }
            if (drawLen > seg1Len && pathMeasure.nextContour()) {
                progressPath.reset();
                float secondDraw = Math.min(drawLen - seg1Len, seg2Len);
                if (secondDraw > 0f) {
                    pathMeasure.getSegment(0f, secondDraw, progressPath, true);
                    canvas.drawPath(progressPath, strokePaint);
                }
            }
        }

        int vpnAccentColor = (vpnOnWifi || vpnCellularSlot >= 0) ? resolveVpnMonetColor() : tintColor;

        if (hasTopDots) {
            drawSignalDots(canvas, top, topGroup, sim1Level, topDotCount,
                    vpnCellularSlot == 0 && !vpnOnWifi, vpnAccentColor,
                    sim1Roam, dotSpacing, dotRadius, metaTextSize);
        }
        if (hasBottomDots) {
            int effectiveBotLevel = hasSim2 ? sim2Level : 0; // 无卡时 level=0，四颗点全暗
            drawSignalDots(canvas, bottom, botGroup, effectiveBotLevel, botDotCount,
                    hasSim2 && vpnCellularSlot == 1 && !vpnOnWifi, vpnAccentColor,
                    hasSim2 && sim2Roam, dotSpacing, dotRadius, metaTextSize);
        }

        // Wi-Fi off is absence, not a weak signal: leave the capsule clean instead of showing a dim glyph.
        if (wifiVisibility > 0.01f) {
            drawWifiIcon(canvas, wifiCx, cy, h * 0.48f, true, wifiLevel, vpnAccentColor, strokeW, wifiVisibility);
        }

        // 电量数字：仅跟随状态栏黑白反色（tintColor），不再因低电量变色
        String batText = String.valueOf(batteryLevel);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(tintColor);
        textPaint.setTextSize(batteryLevel >= 100 ? h * 0.43f : h * 0.49f);

        // 精确墨迹右缘锚定（Align.LEFT + inkR.right），与左侧 Wi-Fi 图标保持左右对称
        Rect inkR = new Rect();
        try { textPaint.getTextBounds(batText, 0, batText.length(), inkR); }
        catch (Throwable ignored) { inkR.set(0, 0, 0, 0); }
        float batW = textPaint.measureText(batText);
        float rightMargin = (batteryLevel >= 100) ? (radius * 0.48f) : (radius * 0.58f);
        float targetRightEdge = right - rightMargin;
        float batX = (inkR.width() > 0)
                ? (targetRightEdge - inkR.right)
                : (targetRightEdge - batW);

        if (!geoLogged) {
            geoLogged = true;
            try {
                de.robv.android.xposed.XposedBridge.log("CapsuleBar GEO"
                        + " w=" + (int) w + " h=" + (int) h
                        + " wifiCx=" + (int) wifiCx
                        + " batX=" + (int) batX + " rightEdge=" + (int) targetRightEdge);
            } catch (Throwable ignored) {}
        }
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textBaseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(batText, batX, textBaseline, textPaint);
    }

    private void drawWifiIcon(Canvas canvas, float cx, float cy, float size,
                              boolean connected, int level, int vpnAccentColor, float restoreStrokeW,
                              float alpha) {
        int activeCol = connected ? (vpnOnWifi ? vpnAccentColor : tintColor)
                : adjustAlpha(tintColor, 0.38f);
        int dimCol = adjustAlpha(tintColor, 0.38f);
        activeCol = adjustAlpha(activeCol, alpha);
        dimCol = adjustAlpha(dimCol, alpha);

        float dotY = cy + size * 0.34f;
        fillPaint.setColor((connected && level >= 1) ? activeCol : dimCol);
        canvas.drawCircle(cx, dotY, size * 0.145f, fillPaint);

        strokePaint.setStrokeWidth(Math.max(2.0f, size * 0.165f));
        float[] radii = new float[]{size * 0.43f, size * 0.74f};
        int[] reqLevel = new int[]{2, 4};
        for (int i = 0; i < radii.length; i++) {
            float r = radii[i];
            RectF arc = new RectF(cx - r, dotY - r, cx + r, dotY + r);
            strokePaint.setColor((connected && level >= reqLevel[i]) ? activeCol : dimCol);
            canvas.drawArc(arc, -135f, 90f, false, strokePaint);
        }
        strokePaint.setStrokeWidth(restoreStrokeW);
    }

    /**
     * 计算信号点阵（4点=4G/无卡，5点=5G）与可选漫游标 R 的居中布局。
     * 返回 {gapLeft, gapRight, dotsStartX, rLeftX}
     */
    private float[] rowGroup(float straightLeft, float straightRight, int dotCount, boolean roam,
                             float spacing, float dotRadius, float metaTextSize) {
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(metaTextSize);
        float rW = roam ? textPaint.measureText("R") : 0f;
        float rGapMin = dotRadius * 1.8f;
        float edgePad = dotRadius * 1.9f;
        float dotsSpan = (dotCount - 1) * spacing;
        float availW = straightRight - straightLeft;

        // 5 颗点 + R 时若空间偏紧，略微压缩点距以防出界
        float totalNeed = dotsSpan + dotRadius * 2f + (roam ? (rGapMin + rW) : 0f) + edgePad * 2f;
        float effSpacing = spacing;
        if (totalNeed > availW && dotCount > 1) {
            float maxSpan = Math.max(dotRadius * 2f, availW - dotRadius * 2f - (roam ? (rGapMin + rW) : 0f) - edgePad * 2f);
            effSpacing = maxSpan / (dotCount - 1);
            dotsSpan = (dotCount - 1) * effSpacing;
        }

        float center = (straightLeft + straightRight) / 2f;
        float groupW = dotsSpan + dotRadius * 2f + (roam ? (rGapMin + rW) : 0f);
        float startX = center - groupW / 2f;
        float dotsStart = startX + dotRadius;
        float rLeftX = roam ? (dotsStart + dotsSpan + dotRadius + rGapMin) : -1f;

        float gapLeft = Math.max(straightLeft, startX - edgePad);
        float gapRight = Math.min(straightRight, startX + groupW + edgePad);
        return new float[]{gapLeft, gapRight, dotsStart, rLeftX, effSpacing};
    }

    private void drawSignalDots(Canvas canvas, float rowY, float[] group, int level, int dotCount,
                                boolean vpnActive, int vpnAccentColor,
                                boolean roam, float fallbackSpacing, float dotRadius, float metaTextSize) {
        int litColor = vpnActive ? vpnAccentColor : tintColor;
        float dotsStartX = group[2];
        float spacing = (group.length > 4) ? group[4] : fallbackSpacing;

        // 4 格系统信号强度映射至 4 颗或 5 颗点：5G 时 0->0, 1->1, 2->3, 3->4, 4->5
        int litCount = (dotCount == 5)
                ? Math.round(Math.max(0, Math.min(4, level)) * 5f / 4f)
                : Math.max(0, Math.min(4, level));

        for (int i = 0; i < dotCount; i++) {
            fillPaint.setColor(i < litCount ? litColor : adjustAlpha(tintColor, 0.25f));
            canvas.drawCircle(dotsStartX + i * spacing, rowY, dotRadius, fillPaint);
        }
        if (roam && group[3] >= 0f) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTextSize(metaTextSize);
            Paint.FontMetrics mfm = textPaint.getFontMetrics();
            float metaBaseline = rowY - (mfm.ascent + mfm.descent) / 2f;
            textPaint.setColor(adjustAlpha(tintColor, 0.75f));
            canvas.drawText("R", group[3], metaBaseline, textPaint);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!hasGestureActive) return false;
        return super.dispatchTouchEvent(ev);
    }

    private void triggerHaptic(boolean isLongPress) {
        if (!hapticEnabled) return;
        try {
            int code = isLongPress
                    ? HapticFeedbackConstants.LONG_PRESS
                    : HapticFeedbackConstants.CLOCK_TICK;
            if (!performHapticFeedback(code)) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public boolean performClick() {
        triggerHaptic(false);
        return super.performClick();
    }

    @Override
    public boolean performLongClick() {
        triggerHaptic(true);
        return super.performLongClick();
    }

    private int adjustAlpha(int color, float factor) {
        int alpha = Math.max(0, Math.min(255, (int) (Color.alpha(color) * factor)));
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
}
