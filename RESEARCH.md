# 小红书 9.57.2（9572902）撤回链路静态分析

APK：`com.xingin.xhs` 9.57.2 / versionCode 9572902，minSdk 21 / targetSdk 36，22 个 dex、285151 个类，带 10 个 split。签名 V1+V2+V3。

## 一、公开实现情况

GitHub 上**没有任何针对小红书私信防撤回的模块**。相关项目只有：

- `haikow/xhs-savefix` —— 解除「作者关闭保存」（LSPosed，含逆向思路）
- `skeruy2721-ops/XHS_BUG` —— 从小红书 Bug 剥离的 Xposed 片段
- `qiuchen520/xhsspy` —— 运行时侦察
- `tianxing226/wtonec` —— 文字转语音（含小红书）
- `gkeyes/XHS-IPFilter` —— 评论 IP 属地过滤（本仓库作者自己的）

结论：这条路没有现成代码可抄，必须自己做静态定位 + 真机验证。

## 二、关键结构（未混淆，可直接按名字 hook）

**模型层** `com.xingin.chatbase.bean`
| 类/字段 | 含义 |
| --- | --- |
| `MessageBean.revoked:Z` | **消息是否被撤回的本地标志位** |
| `MessageBean.content:String` / `translatedContent` | 正文（撤回后服务端会下发替换文案） |
| `MessageBean.storeId` / `uuid` / `senderId` / `receiverId` | 消息定位字段 |
| `MsgRevokeBaseBean` | 撤回详情：`revokeUserName`、`revokeUserRole`、`revoke_all_last_store_id`、`revoke_all_user_id` |
| `MsgUIData.managerRevokeInfo` | UI 层携带的「群主/管理员撤回」信息 |
| `RefMsgUiData.isRevoke` | 引用消息是否已撤回 |

**数据层** `com.xingin.chatbase.db.dao.h`（Room DAO，66 个方法，`@Query`/`@Update` 编译成短名）
- `__preparedStmtOfUpdateMsgRevokedAll`、`__preparedStmtOfUpdateRefRevoked` 两个预编译语句字段，说明对应的 DAO 方法就是「把消息标记为已撤回」
- 候选：`t(String,boolean)`、`F(String,boolean)`、`d0(String,String,int,boolean)I`、`w(String,String,int,boolean)I`

**服务层** `com.xingin.chatbase.manager.MsgServices`
- `revokeMessage(rx4.r): Observable` —— 主动撤回
- `revokeMessageAll(String, String): Observable` —— 整段撤回
- 枚举 `com.xingin.chatbase.utils.a$a$a` 含 `LOCAL_REVOKE`

**UI 层** `com.xingin.im.ui.adapter`
- `multi.text.ChatTextViewHolder`：`D0(String, MsgUIData, boolean)`（496 指令）负责文本气泡渲染，含「撤回」相关分支
- `multi.hint.ChatHintViewHolder`：渲染「"撤回了1条群成员消息」这类系统提示

**企业客服/商家客服（另一套）** `com.xingin.trade_bcim`
- `n4c.b` = `XYBCIMDownEventRouter`，`l(Map)` 里按 `messageType` 分发：`MESSAGE`、`MESSAGE_CONTENT_UPDATE`、`RECALL`、`RECALL_WITH_CONTENT`、`EXT_UPDATE`…
- `XYBCIMChatDataManager.revokeMessage(...)` / `revokeMessageInternal$*`
- 这套只影响商家客服会话，私信不走这里

## 三、可用的拦截点（按优雅程度排序）

1. **DAO 标记位**（最接近本质）
   `com.xingin.chatbase.db.dao.h` 里把 `revoked` 置 1 的 `@Query("UPDATE ... SET revoked = 1")` 方法 —— 拦住它，行不变，UI 重绘时仍是原文。
   风险：Room 生成的 DAO 是接口实现类，方法名短且随版本变；需要按 SQL 或按 `__preparedStmtOf*` 字段反查。
2. **服务层入口**
   `MsgServices.revokeMessage(...)` / 收到 push 后的处理方 —— 拦下则不进入本地改写，但要看它是否同时更新 UI 数据源。
3. **UI 渲染**
   `ChatTextViewHolder.D0(...)` 里判断 `MsgUIData` 的 revoked 状态时强制走原文分支 —— 最稳（不碰数据），但需要在 496 指令的方法里找到分支点，且只影响当前会话视图，重新进会话若数据已改仍会显示撤回。

## 四、与微信的对比结论

| 维度 | 微信 8.0.80 | 小红书 9.57.2 |
| --- | --- | --- |
| 类名 | 全混淆（`w41.u`、`g9`） | 聊天层**未混淆**（`MessageBean`、`MsgServices`、`revoked`） |
| 撤回标志 | `type` 改成 268445458/285222674 | `revoked:Z` 布尔字段 + Room DAO 更新 |
| 定位难度 | 需要 DEX 字符串/形状现场定位 | 可按名字直接 hook，跨版本更稳 |
| 热修 | Tinker 补丁，必须在 onCreate 后定位 | 待验证（未见 tinker 目录，需确认） |
| 混淆加密 | 有（但 Java 层可 hook） | 未见 native 加固痕迹于聊天层 |

**可行性判断：A 级（纯本地、可验证）**。私信消息体存在本地 Room 库，撤回只是把 `revoked` 置 1 并替换 content；拦住标记位即可保留原文。

## 五、下一步验证方式

沿用微信那套方法论：不要先写模块，先**插桩确认路径**。

1. 全类插桩 `com.xingin.chatbase.bean.MessageBean` 的 setter + `com.xingin.chatbase.db.dao.h` 的全部方法
2. 让对方撤回一条私信
3. 看 logcat 里哪些方法被调用、调用顺序
4. 从序列里挑唯一一个「只在这条路径上」的方法做精确拦截

判定标准同微信：**安装成功 ≠ 生效**，必须以「撤回后原文还在」为准。

## 六、待确认

- 小红书是否也有类似 Tinker 的热修/分包加载（需查 `/data/data/com.xingin.xhs/` 目录）
- 私信内容是否同时存服务端并在撤回后云端删除（影响「本机保留但重装丢失」的预期）
- 是否有签名/完整性校验会拦截 LSPosed 模块（`xhs-savefix` 能工作说明没有强校验）
