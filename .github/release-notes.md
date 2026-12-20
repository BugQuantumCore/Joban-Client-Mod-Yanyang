JCM Yanyang **2.3.1-1.0.10**（mtr4.0.x 线）：新增直接导入 `.cpp` 脚本 —— 资源包写 C++ 源文件即可，由系统编译器在加载时编译。

## 更新内容（本线）

- **直接导入 `.cpp`**：`vehicleScripts`（及 lift / eyecandy / PSD / PIDS 脚本）的 `scriptLocations` 可直接写 `.cpp` / `.cc` / `.cxx` / `.c++`。无论 Compiler Mode 开启与否，未编译的 C++ 脚本一律先由系统 C++ 编译器（GCC → Clang → MSVC）编译为原生模块再执行（C++ 不走解释器），并按既有 native 路径加载；jar 内自带与当前 ABI 一致的 SDK 头文件
- **编译选项**：`compilerOptimization`（`O0`–`O3` / `Os`，默认 `O2`；MSVC 映射 `/Od` `/O2` `/O1`）；`unableNativeOptimization` / `unablePGO` / `unableLTO` 设为 `false` 分别禁用 `-march=native`（MSVC `/arch`）/ PGO / LTO。默认开启 `-march=native`、PGO 与 LTO；MSVC 按 CPUID 探测加 `/arch:AVX2` 或 `/arch:AVX`
- **PGO 自动两阶段**：首次插桩编译，运行后写采样到 `<config>/jcm/native_cpp/pgo/`，下次启动自动用采样优化重编；工具链缺特性时自动降级并记录日志
- **缓存**：`<config>/jcm/native_cpp/`，按源码/选项/编译器/头文件哈希分目录，保留最近 48 个
- **Compiler Mode** 只决定 Rhino 的 JavaScript 走字节码还是解释模式；预编译 `.so` / `.dll` / `.dylib` 直接加载、不经过编译
- **文档**：文档站 7 种语言脚本入门页新增「直接导入 .cpp 脚本（C++）」章节
- **验证**：6 个 MC 版本 × fabric / forge 编译通过；本机实跑 `CppScriptCompiler` 完成编译、dlopen（ABI 17）、PGO gen→use 与缓存验证

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/main/CHANGELOG.md)
