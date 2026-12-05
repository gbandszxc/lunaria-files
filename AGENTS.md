## 核心规约

0. 开始任何修改前：执行 `git pull --rebase` 同步远端。出现冲突时，以双方共同基线为准做语义合并，保留双方有效改动。
1. 你可以通过 @README.md 快速了解项目，涉及项目级别变更和重大变化时及时同步并维护此文档。
2. Git 提交信息格式：`<类型>([<范围>]): <中文改动说明>`。英文前缀（如 `feat`、`fix`、`refactor`、`docs`、`style`、`chore`、`perf`、`test`）表示改动大类，范围可选，中文部分写明改动内容和原因，避免过于简略。示例：`feat(api): 新增用户查询接口，支持按邮箱模糊搜索`。
3. 涉及 UI、交互变更时，务必先读取并同步维护 @DESIGN.md。该文件作为当前 UI/交互设计规范，设计样式时必须优先使用 @DESIGN.md 中注明的公共样式 token。
4. 验证截图、临时脚本等临时文件，存放在项目根路径 tmp/ 目录下（该目录需要 gitignore），根据功能、分类等按需划分子目录存放。

## 开发脚本

- 日常开发用 `.\dev.ps1 start` 构建、覆盖安装并启动 Debug 应用。连接多台设备时先运行 `devices`，再用 `start -Serial <序列号>` 选定目标。
- 只打包时用 `.\dev.ps1 build debug`，明确需要 Release 时用 `.\dev.ps1 build release`。打包选项查阅 `.\dev.ps1 build -h`，其余命令查阅 `.\dev.ps1 -h`。
- Agent 可在开发过程中自行迭代 `dev.ps1`，把复杂且反复执行的项目操作封装为子命令。新增或修改命令时同步更新 `-h` 并实际验证。带二级命令的命令组在省略二级命令或传入 `-h` 时显示该组的帮助。

## 版本迭代

- 接到版本迭代请求时，同步更新 `gradle.properties` 的 `appVersionName` 和 `appVersionCode`。发版由 CI 将新 tag 指向包含这两个值的提交。验收时核对 `main`、新 tag 和 APK 的版本信息。

## 统一持久化约束

1. 所有需要跨进程、重启或页面重建保存的业务状态，必须使用 `app/src/main/java/com/github/gbandszxc/lunariafiles/data/persistence/` 中的 Room / SQLite 公共存储层。
2. 新增持久化功能时，必须同时补齐 Entity、DAO、Repository、测试、`docs/architecture.md` 的“统一持久化”章节；必要时更新 README。
3. UI、Activity、ViewModel、domain 层不得直接访问 Room DAO、SQLite、DataStore、SharedPreferences 或自行读写配置文件；只能调用 Repository。
4. 不得新增 DataStore、SharedPreferences 或临时文件配置作为业务状态存储。缓存文件仍可使用 `cacheDir`，但不得承担配置、连接或导航恢复职责。
5. 删除具有来源标识的业务实体时，必须在同一事务中清理其关联的持久化状态。
6. SMB 密码必须以 Android Keystore 保护的密文保存到 SQLite，加解密只能在公共持久化层完成；不得打印、记录或在错误信息中暴露密码，密文格式演进必须提供 Room 迁移并保持 Repository 接口稳定。

## 交付要求

- 除非用户明确要求使用 Release 构建，或当前任务是发版打包，日常开发、调试和测试一律只使用 Debug 构建。向模拟器或实体设备覆盖安装时，也必须使用 Debug 安装包。
- 修改持久化结构后必须运行 Debug 构建、单元测试和相关 instrumentation 测试。
- 日常开发和验收环境必须使用当前平台支持的覆盖安装方式更新应用，不得先卸载再安装，以免删除 Room 数据库和 Android Keystore 密钥。
- 只有明确进行需要卸载或清理数据的测试时，才允许在独立、可丢弃数据的测试环境中卸载应用；不得对保留业务数据的设备执行此类测试。
- 每个独立逻辑改动单独提交，提交信息使用规范前缀与中文说明。

## 测试规约

**Tests are evidence, not process: no TDD, quotas, or coverage targets.**
A committed test is admitted only when it is necessary, reusable, very likely to break under a plausible future change, and non-trivial as defined above. Verification that does not meet the bar is run once inline and never committed.
