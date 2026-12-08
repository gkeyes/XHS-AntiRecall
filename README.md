# 小红书防撤回（XHS Anti-Recall）

LSPosed 模块（libxposed API 102），作用域只有小红书（`com.xingin.xhs`）。私信被对方撤回后，原始消息保留在会话里，不变成「XX撤回了一条消息」。

- 适配目标：**小红书 9.57.2（versionCode 9572902）**
- 实测：自己撤回已拦截（数据库层还原 `content` 与 `content_type`），消息保留在原会话
- 其他版本：模块按字段名与 Room 适配器定位，不写死混淆方法名；定位不到时只会「装上了但不起作用」，不会乱拦

## 实现方式

小红书的聊天层与微信不同：**模型类没有混淆**，`com.xingin.chatbase.bean.MessageBean` 里 `content`、`revoked`、`uuid`、`storeId` 都是原名，撤回就是把整条消息以 `revoked=true` + 替换后的文案重新写进 Room 数据库。

模块因此不 hook 业务方法，而是 hook **Room 的持久化原语**：

| 层 | 目标 | 动作 |
| --- | --- | --- |
| 插入 | `androidx.room.EntityInsertionAdapter` | 记下 `uuid -> 原始 content + content_type` |
| 更新 | `androidx.room.EntityDeletionOrUpdateAdapter` | 发现 content 被改成撤回文案时，把 `content` 与 `content_type` 一起换回缓存值再落库 |
| 实体判定 | Room 实体（9.57.2 为 `ky4.m`） | 通过 DAO 单参数方法的字段名自动识别，不写死混淆类名 |

关键细节：**撤回不只是改 content**，还会把 `content_type` 从 `1`（文本）改成 `10`（撤回）。只还原正文会让渲染器按撤回类型处理、消息直接不显示——必须两个字段一起还原。

选择 Room 层而不是 `h.U(MessageBean)` 这类 DAO 方法，是因为 DAO 类名和方法名每个版本都会变（9.57.2 里是 `com.xingin.chatbase.db.dao.h` 的 `U(Lky4/m;)V`），而 `androidx.room` 的类名是稳定的。

## 已确认的静态事实（9.57.2）

- `MessageBean`：`revoked:Z`、`content:String`、`translatedContent`、`storeId:I`、`uuid`、`senderId`、`receiverId`、`messageOperationStatus`
- 撤回详情：`MsgRevokeBaseBean`（`revokeUserName`、`revokeUserRole`、`revoke_all_last_store_id`、`revoke_all_user_id`）
- UI：`MsgUIData.managerRevokeInfo`、`RefMsgUiData.isRevoke`；`ChatTextViewHolder.D0(...)` 渲染气泡、`ChatHintViewHolder` 渲染「撤回了1条群成员消息」
- DAO：`com.xingin.chatbase.db.dao.h` → `U(m)` 整条更新、`C(m)` 插入、`h(m)` 删除；`d0(String,String,int,boolean)` 走 `UpdateMsgRevokedAll`
- 服务：`MsgServices.revokeMessage(...)`、`revokeMessageAll(...)`、枚举 `LOCAL_REVOKE`
- 另一套 IM：商家客服 `com.xingin.trade_bcim`（`n4c.b` = `XYBCIMDownEventRouter`，`MESSAGE_RECALL` / `RECALL_WITH_CONTENT` 事件）—— 与私信不是同一条链

详见 [9.57.2 撤回链路分析](docs/xhs-9.57.2-analysis.md)。

## 构建

无 Gradle，一条脚本出包：

```bash
export ANDROID_JAR=$ANDROID_HOME/platforms/android-29/android.jar
export R8_JAR=$ANDROID_HOME/build-tools/35.0.0/lib/r8.jar
export KEYSTORE=/path/to/release.jks KS_PASS=... KEY_ALIAS=...
bash module/build.sh
```

`module/libs/libxposed-api-102.jar` 是官方 API stub（Apache-2.0），仅编译期使用。

## 使用与验证

1. LSPosed 中启用，作用域只选小红书
2. 强行停止小红书再打开
3. 让对方撤回一条私信，观察消息是否保留

日志标签 `XhsAntiRecall`：

```
adb logcat -s XhsAntiRecall:*
```

- `installed: insert-hooks=N update-hooks=M` —— hook 装上了
- `recall overwrite undone key=... restored=... contentType 10->1` —— 成功拦下并还原
- `recall overwrite but nothing cached key=...` —— 撤回被识别，但本地没有缓存原文（多为冷启动后第一条即被撤回）

## 已验证范围与限制（重要）

**已验证生效**：停留在会话内时，对方/自己撤回会被还原，消息保持原样（日志 `recall overwrite undone … contentType 10->1`）。

**未完全解决**：退出会话再进入时，客户端会向服务端做一次全量同步，撤回记录是作为**插入**重新写进来的。数据库层我们同样会还原，但列表渲染用的是同步响应构建出来的内存模型，因此界面仍可能显示撤回提示。

因此当前版本的准确定位是：**会话内实时防护**，不是「重进会话后仍在」。要覆盖重进场景，需要往前一步 hook 同步响应的解析（`chatbase` 的 store 同步回调），把撤回标记在进入业务层前去掉。

其他限制：

- 只在本地生效：服务端该消息仍被标记撤回，换设备或清数据后无法恢复
- 缓存是进程内的：模块未运行期间收到的消息没有原文可还原
- 版本升级后 Room 实体字段若改名，需要重新适配
