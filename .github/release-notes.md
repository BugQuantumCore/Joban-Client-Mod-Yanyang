JCM Yanyang **2.3.1-1.0.10**：新增直接导入 `.cpp` 脚本 —— 资源包写 C++ 源文件即可，由系统编译器在加载时编译。（同时包含 1.0.9 的 Compiler Mode 与离线 `.class` 脚本。）两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **直接导入 `.cpp`（mtr4.1.x / mtr4.0.x）**：`scriptLocations` 可直接写 `.cpp` / `.cc` / `.cxx` / `.c++`。无论 Compiler Mode 开启与否，未编译的 C++ 脚本一律先由系统 C++ 编译器（优先 GCC `g++`，其次 Clang `clang++`，Windows 缺失或过老时回退 MSVC）编译为动态库再执行（C++ 不走解释器），并按既有 native 模块路径加载；jar 自带与当前 ABI 一致的 SDK 头文件。预编译库直接加载、不经过编译。Compiler Mode 仅影响 Rhino 的 JavaScript
- **编译选项**：`compilerOptimization` = `O0` / `O1` / `O2` / `O3` / `Os`（默认 `O2`；MSVC 映射 `/Od` `/O2` `/O1`）；`unableNativeOptimization` / `unablePGO` / `unableLTO` 设为 `false` 可分别禁用 `-march=native`（MSVC `/arch`）/ PGO / LTO。默认开启 `-march=native`、PGO 与 LTO；MSVC 使用 `/GL /LTCG` 并按 CPUID 探测加 `/arch:AVX2` 或 `/arch:AVX`
- **PGO 自动两阶段**：首次启动使用普通优化版，之后一次启动以插桩版运行并把采样写入 `<config>/jcm/native_cpp/pgo/`，再下次启动自动以 `-fprofile-use` 重编为优化版；工具链缺特性时自动降级（PGO → LTO → `-march=native`）并记录
- **缓存**：`<config>/jcm/native_cpp/`，按源码/选项/编译器/头文件哈希分目录，保留最近 48 个
- **文档**：文档站 7 种语言脚本入门页新增「直接导入 .cpp 脚本（C++）」章节
- **验证**：port 1.21.1 / 1.21.4 × fabric / neoforge 四组合 + natives 通过；main 6 个 MC 版本 × fabric / forge 通过；本机以 `CppScriptCompiler` 实跑 SDK 示例完成编译、dlopen（ABI 17）、PGO gen→use 与缓存验证

- **【修复（1.0.10 审查第二轮）】**：
  - **`disable_rendering` 弃用并忽略**：该配置为 `true` 时所有 JCM 方块实体渲染器（PIDS、信号灯、标志牌、APG/PSD 门等）直接跳过，旧配置残留 `true` 会表现为“屏蔽门变石头、PIDS 不渲染”。现渲染始终执行，启动日志会提示该配置已失效，配置界面移除对应复选框。
  - **客户端注册链隔离**：`JCMClient.initialize` 与 `JCMRegistryClient.register` 的每一步（配置迁移、脚本初始化、事件、方块、方块实体渲染器、网络、按键、内建资源包、注册收尾、`JCMScripting`）各自隔离，单个步骤或单个渲染器注册失败（如客户端初始化阶段 `ObjectHolder` 尚未就绪）不再跳过后续 PIDS/PSD 渲染器与 `JCMScripting.register`；Fabric/NeoForge 入口点的其余初始化同样隔离。
  - **APG 门方块回退模型**：方块状态不再使用 `block/stone` 占位，新增 `apg_door_drl` 方块模型（使用 `jsblock:block/psdapg/drlapg/apg_door_bottom_left` 纹理），渲染器缺失时也不会显示为石头。
  - **脚本解析失败不再返回半初始化脚本**：`RhinoParsedScript.parse` 捕获 `Throwable` 后清理上下文并抛出（`VirtualMachineError` 原样重抛），由资源提供者跳过该脚本并记录错误，不再注册一个无 `create`/`render` 函数、静默不渲染的空脚本。
  - **PIDS 预设解析失败不再静默丢弃**：脚本解析失败时仍以无脚本状态（`parsedScripts = null`，各渲染路径已支持）注册该预设并记录错误，同一 id 的 C++ 模块继续运行。
  - **后台 `.cpp` 编译结果并发安全**：挂起队列改为 `ConcurrentLinkedQueue`，修复编译线程添加结果与客户端 tick 遍历并发时的 `ConcurrentModificationException` 与模块丢失；挂载失败最多重试 5 次，仍失败时放弃并记录原因。
  - **`SKIPPED` 状态清理**：后台编译失败、重载取消或挂载失败时更新/移除“compiling”状态，调试覆盖层不再长期显示正在编译。
  - **客户端 tick 隔离与顺序**：后台编译挂载、无编译器提示与实例心跳移到其它 tick 任务之后并各自隔离，单步异常不再跳过 `JCMScripting.tick()` 等脚本实例维护。
  - **PGO 首次运行不再使用插桩版**：首次启动直接使用普通优化版（`pgo=none`），下次启动才执行一次插桩版训练（`MAX_GEN_LAUNCHES` 仍限制训练次数），采样写出后再次启动切换为 `-fprofile-use`；同一进程内重载不会切换到插桩版。
  - **多实例缓存保护加强**：运行中的实例每 5 秒写入 `<config>/jcm/native_cpp/instances/<id>.lease` 心跳（正常退出时删除），检测到其它活跃实例时完全跳过缓存裁剪，无 `.used` 标记的旧版本缓存也不会在另一实例运行时被删除。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
