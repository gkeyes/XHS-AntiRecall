# 小红书防撤回（XHS Anti-Recall）

LSPosed 模块（libxposed API 102），作用域只有小红书（`com.xingin.xhs`）。

**两件事，都不留痕**：

1. **实时层**：在小红书的撤回管理器（`MsgRevokeManager`）上跳过原逻辑，撤回事件不生效，本地行保持原文
2. **写守卫**：重进会话时服务端会把撤回态作为普通写入下发；此时如果本地同 `uuid` 的行仍是原文，就**拒绝这次覆盖**

不缓存原文、不复制文件、不改写内容——守卫只做「拒绝覆盖」这一个判断，原文本来就在本地行里。

- 适配目标：**小红书 9.57.2（versionCode 9572902）**
- 历史版本：9.36–9.54 用的是同一个语义入口（混淆类名不同），模块按「字符串 + 形状」定位，不写死类名

## 拦截点

| 绑定 | 9.57.2 | 9.36–9.54 | 形状 |
| --- | --- | --- | --- |
| 单条撤回 | `vx4.q#d` | `bl4.j#e` | static void，6 参数，类内含 `MsgRevokeManager` 与 `revokeMsg REVOKE_USER` |
| 包装 | `vx4.q#e` | `bl4.j#f` | static void，8 参数，内部转调单条 |
| 批量撤回 | `vx4.q#c` | `bl4.j#c` | 实例 void，3 参数，含 `RevokeAll` |

拦截后 `revoke single suppressed` / `revoke all suppressed` 会写进日志，消息保持原样。

## 实测记录（9.57.2）

```
13:42:14  dao guard hooks=7
13:42:25  revoke single suppressed
13:42:27  blocked recall overwrite uuid=870d9791… (local row intact)
13:42:32  blocked recall overwrite uuid=870d9791… (local row intact)
```

撤回被拦 + 退出会话再进入时同步覆盖被拒，且可重复。

## 能力边界

- **当场 + 重进会话**：都能保住（上面两次 `blocked recall overwrite` 就是重进触发的同步）
- **进程被杀后重开**：服务端同步仍会下发撤回态，但守卫只要求「本地行是原文」——本地行没变过，所以同样会被拒绝；除非该行被别的路径删掉
- **换设备 / 清数据**：本地没有原文，无法恢复（任何本地方案都做不到）

## 实现要点

- DAO 与实体类都按结构定位：从 `com.xingin.chatbase.db.dao.h` 的单参数方法找出带 `uuid`/`contentType` 字段的实体（9.57.2 为 `ky4.m`），不写死混淆名
- 守卫挂在 DAO 的写入方法上（单条 + 批量 List 两种形状，共 7 个），判断条件只有一条：撤回态 `content_type` ∈ {4, 10} 且本地同 uuid 行不是撤回态 → 跳过写入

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
