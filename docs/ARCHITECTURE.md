# 链藏（Link Vault）架构规范与边界契约

本文档定义链藏代码库的分层职责、状态所有权、权威实现（SSOT）与自动化架构门禁规则。

## 1. 五层单向依赖架构

源码位于 `app/src/main/java/cn/linkvault/`，按职责划分为五个物理目录，依赖方向严格自上而下（`ui -> state -> data -> domain -> core`）：

| 层级 | 目录 | 允许依赖 | 职责与边界约束 |
| :--- | :--- | :--- | :--- |
| 展示与交互层 | `ui/` | `state/`, `domain/`, `core/` 及只读数据模型/缩略图缓存 | Compose 界面、`VaultTheme`、`Glyph`、`MainActivity`。禁止直接访问 `VaultDb`/DAO、`VaultPreferences`、`VaultSavedState`、`Net`、`Snapshots`、`AnalysisStore`、`AiClient`、`Translate`、`Backup`、`SecureBackup`、`Updater`、`Capture`。 |
| 状态与编排层 | `state/` | `data/`, `domain/`, `core/` | `VaultViewModel` 门面及各子域控制器（`NotesController`、`AnalysisController`、`BackupCoordinator`、`UpdateController`、`BusyRunner`）。管理协程生命周期、互斥门控、撤销令牌与内存密钥会话。禁止依赖 `ui/` 或 Compose UI 组件（仅允许 `androidx.compose.runtime` 状态原语）。 |
| 数据与外部协议层 | `data/` | `domain/`, `core/` | Room 数据库与迁移、`VaultPreferences`、`VaultSavedState`、本地快照/AI 存储、内存图片解码缓存、HTTPS 网络传输、OpenAI 兼容协议、备份编解码、应用自更新。禁止依赖 `state/`、`ui/` 或任何 `androidx.compose.*`。 |
| 领域规则层 | `domain/` | `core/` | URL 规范化与去重、标签规则、离线标题清洗、HTML 实体与正文提取、`LVNOTE` 密文封套与 `KeySession`。纯 JVM 计算，禁止任何 `android.*`、`androidx.*`、文件/数据库/网络依赖。 |
| 基础设施内核层 | `core/` | 仅 JDK 标准库（`java.*` / `javax.crypto.*`） | 权威常量 `VaultLimits`、密码学原语 `VaultCrypto`、摘要与密钥脱敏 `Hashes`/`Secrets`、限长流工具 `Streams`、线程安全时间格式 `Stamp`。 |

## 2. 单一事实源（Single Source of Truth）

1. **密码学内核（`core/VaultCrypto.kt`）**：全仓唯一调用 `PBKDF2WithHmacSHA256` 与 `AES/GCM/NoPadding` 的模块。`domain/NoteCrypto.kt` 负责 `LVNOTE` 自描述封套与会话密钥缓存，`data/SecureBackup.kt` 负责 `LVSECURE` 备份外层封套。
2. **网络传输（`data/Net.kt`）**：全仓唯一打开 `HttpURLConnection` 的模块。提供两类重定向安全策略：
   - **任意 HTTPS 主机跳转（≤3 跳）**：用于网页头部、正文快照、图片及应用更新下载，拒绝降级到明文 `http://`。
   - **严格同源 HTTPS 跳转（≤3 跳）**：用于携带 `Authorization: Bearer` 的 AI 接口请求，阻断跨域重定向泄露密钥。
3. **AI 协议与脱敏（`data/AiClient.kt` + `core/Hashes.kt`）**：统一管理 `AiConfig`、服务商预设适配、Chat Completions JSON 响应解析及错误消息中的 API Key 脱敏。
4. **本地配置与会话键（`data/VaultPreferences.kt` + `data/VaultSavedState.kt`）**：全仓唯一访问 `SharedPreferences`（`appearance`、`settings`、`draft`）与 `SavedStateHandle` 键名的入口。
5. **主题背景色（`ui/Design.kt` + `res/values(-night)/colors.xml`）**：冷启动 XML 窗口背景、Compose `ColorScheme.background` 与 CustomTabs 顶栏色严格一致，由 `ThemeTest` 自动核验。

## 3. 多 Agent 并行开发分界指南

- **改收藏列表/详情/编辑器交互**：仅触碰 `ui/Collection.kt`、`ui/Detail.kt`、`ui/Editor.kt`、`ui/TagInput.kt`。
- **改笔记与主密码流程**：仅触碰 `ui/Notes.kt`、`state/NotesController.kt`、`domain/NoteCrypto.kt`。
- **改 AI 阅读助手或翻译**：仅触碰 `ui/AnalysisUi.kt`、`ui/AnalysisConversation.kt`、`state/AnalysisController.kt`、`data/AiClient.kt`、`data/Analysis.kt`、`data/Translate.kt`。
- **改备份导出格式或导入合并**：仅触碰 `data/Backup.kt`、`data/SecureBackup.kt`、`state/BackupCoordinator.kt`。
- **改自更新检查/下载安装**：仅触碰 `data/Updater.kt`、`state/UpdateController.kt`。

## 4. 机器强制门禁（Enforceable Architecture）

`app/src/test/java/cn/linkvault/ArchitectureContractTest.kt` 在每次测试执行时自动校验：
- 所有主源码文件均归属五个分层目录之一，且跨层引用严格遵循单向 DAG；
- `getSharedPreferences`、`HttpURLConnection`、`PBKDF2WithHmacSHA256`、`AES/GCM/NoPadding`、`MessageDigest.getInstance("SHA-256")` 仅出现在各自唯一权威文件中，`SimpleDateFormat` 在主源码中零出现；
- `AndroidManifest.xml` 权限、`allowBackup="false"` 与 `file_paths.xml` 路径范围未被放宽。
