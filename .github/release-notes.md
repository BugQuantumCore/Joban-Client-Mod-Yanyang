JCM Yanyang **2.3.1-1.0.9**（mtr4.1.x 线）：新增 JavaScript Compiler Mode 与离线编译 `.class` 直接加载。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **Compiler Mode**：JCM 设置 → 脚本中新增 **Compiler Mode** 开关（默认开启）。开启时，脚本在游戏启动或资源包重载的 `parse` 阶段即由 Rhino 编译为 JVM 字节码；JVM JIT 再把字节码编译为本地机器码，从而提升性能。关闭时使用解释模式；Android 等无字节码生成的平台会自动回退。修改后重载资源包（F3+T）或重进世界生效。
- **离线编译 `.class`**：`vehicleScripts`（以及 lift / eyecandy / PSD / PIDS 脚本）的 `scriptLocations` 支持直接写 `.class` 相对路径，例如 `"scriptLocations": ["demo:js/sp1900_lcd.class"]`。加载时实例化其 Rhino `Script` 并在脚本作用域执行，照常收集 `create` / `render` / `dispose`。主类及全部辅助类需一起放入资源包，`scriptLocations` 只指向主类。
- **离线编译工具**：`java -cp JCM-Yanyang-fabric-<version>.jar com.lx862.jcm.tools.CompileJsClass js/sp1900_lcd.js out/`，生成主类与所有辅助类。必须使用与游戏内相同 JCM 版本的 jar（class 引用 JCM 内置的 shaded Rhino 包）。**只加载可信资源包的 .class**：预编译字节码不受 MTR 类访问限制约束。
- **验证**：`MTR 4.1 Port Build` 的 `natives` + 1.21.1/1.21.4 × fabric/neoforge 全部 success。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
