# 小红书防撤回（XHS Anti-Recall）

LSPosed 模块（libxposed API 102），作用域只有小红书（`com.xingin.xhs`）。

**只做一件事**：在小红书自己的撤回管理器上跳过原逻辑，让撤回事件不生效——消息根本不会进入撤回态。不改数据库、不缓存原文、不在设备上留任何额外文件。

- 适配目标：**小红书 9.57.2（versionCode 9572902）**
- 历史版本：9.36–9.54 用的是同一个语义入口（混淆类名不同），模块按「字符串 + 形状」定位，不写死类名

## 拦截点

| 绑定 | 9.57.2 | 9.36–9.54 | 形状 |
| --- | --- | --- | --- |
| 单条撤回 | `vx4.q#d` | `bl4.j#e` | static void，6 参数，类内含 `MsgRevokeManager` 与 `revokeMsg REVOKE_USER` |
| 包装 | `vx4.q#e` | `bl4.j#f` | static void，8 参数，内部转调单条 |
| 批量撤回 | `vx4.q#c` | `bl4.j#c` | 实例 void，3 参数，含 `RevokeAll` |

拦截后 `revoke single suppressed` / `revoke all suppressed` 会写进日志，消息保持原样。

## 能力边界（明确说明）

- **当场生效**：撤回发生时消息不受影响，会话里仍是原文。
- **服务端仍然撤回**：换设备、清数据、或客户端与服务端重新全量同步后，服务端下发的就是撤回态，本模块不处理这条路径。
- 因此定位是「会话内防护」，不宣称「重启后依然保留」。要做到后者，需要额外缓存原文并改写同步数据，代价是设备上多一份文本副本——本模块刻意不做。

## 构建

无 Gradle，`aapt2 + javac + d8 + zipalign + apksigner` 一条脚本：

```bash
export ANDROID_JAR=$ANDROID_HOME/platforms/android-29/android.jar
export R8_JAR=$ANDROID_HOME/build-tools/35.0.0/lib/r8.jar
export KEYSTORE=/path/to/release.jks KS_PASS=... KEY_ALIAS=...
bash module/build.sh
```

## 使用

LSPosed 中启用本模块，作用域只选小红书，然后强行停止小红书再打开。模块没有桌面图标。

日志：

```bash
adb logcat -s XhsAntiRecall:*
# hooked vx4.q#d (single) / hooked vx4.q#c (all)
# revoke single suppressed
```

## 与 XHS-IPFilter 的关系

同一套思路（语义层拦截撤回管理器）。日常使用建议装 [XHS-IPFilter](https://github.com/gkeyes/XHS-IPFilter)，那个模块已经包含撤回拦截；本仓库是独立最小实现，用于验证与对照。
