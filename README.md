# CapsuleBar（v47）

通用 Android 状态栏聚合胶囊 LSPosed 模块（适配 OxygenOS 16 / ColorOS / Evolution X / AOSP Android 12–16），将电量环、双卡信号点阵与 Wi-Fi 聚合为一枚 `50dp × 22.5dp` 胶囊图标，作用域仅 `com.android.systemui`。

## v47 更新亮点

- **更名 `CapsuleBar`**：不再限定单一 ROM（保持包名 `com.circular.evox` 不变，支持同签名平滑升级）。
- **4G / 5G 信号点阵**：取消制式小数字，改为 5G 显示 5 颗点（兼容 SA/NSA）、4G 及其他显示 4 颗点，点距放宽更舒展；无卡时底边保留 4 颗变暗的点。
- **电量条与数字优化**：电量数字仅随状态栏深浅背景黑白反色，不再变色，并修复右缘墨迹锚定与左侧 Wi-Fi 对称；新增设置页「低电量红条阈值」（默认 20%），低于阈值未充电时电量条变为符合莫奈规范的红色。
- **虚拟专用网络指示**：调整为较充电条略深的柔和莫奈取色（深底 `accent1_300` / 浅底 `accent1_500`），并隐藏状态栏原生钥匙图标。
- **快捷磁贴三重捕获修复**：直接 Hook `QSTileImpl` + `QSHostAdapter` / `QSTileHost` / `OplusQSTileHost` / `CurrentTilesInteractorImpl` + `sysui_qs_tiles` 兜底，解决 OOS16 / Android 15–16 拉取磁贴列表为空的问题。

## Termux 一键编译

```bash
rm -rf ~/CapsuleBar-v47
cp -r /你的解压路径/CapsuleBar-src-v47 ~/CapsuleBar-v47
cd ~/CapsuleBar-v47 && bash BUILD.sh
```

编译完成后会自动签名并输出到 `/storage/emulated/0/Download/CapsuleBar-v47.apk`。


## v75 更新（2026-12-04）

- **胶囊尺寸可调**：设置页新增「胶囊尺寸」卡片，宽度 40–96dp、高度 18–40dp 两条滑块，预览胶囊实时缩放，修改即时生效。
- **充电分档配色**：充电时胶囊**外圈**按电量取色 —— 0–20% 红、20–80% 红→绿连续过渡、80–100% 绿，且亮度随电量递增（没电偏暗、有电偏亮）；**中间那一小段进度弧保持暗色**，不参与染色。
- **省电模式**：外圈、进度段、信号点阵统一为橙黄；**电量数字与 WiFi／手机信号图标保持状态栏原色（黑白）**，不被橙黄染上。
- **WiFi 关闭**：WiFi 图标位置直接换成圆角手机信号图标（与 WiFi 图标同粗细、同基线、交叉淡入淡出），胶囊宽度与位置不变，不再留空槽。
- **信号强度点阵**：点阵不再表示 4G/5G —— WiFi 连着显示 WiFi 强度，关掉显示手机信号强度；点数固定 5 颗，**有信号为纯黑/白、无信号为灰**，强度变化时亮点实时增减。
- **构建修复**：`BUILD.sh` 原先签名路径指向仓库里并不存在的 `../signing/`，现改为可配置（`KS`）且缺失时自动生成。
