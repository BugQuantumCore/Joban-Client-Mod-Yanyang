JCM Yanyang **2.3.1-1.0.13**（MTR 4.1 线）：C++ 脚本内存/GC 专项修复（纹理画布移出 Java 堆、直接写原生纹理、池化纹理/模型、字体/字符串按最终显示内容缓存去重、invoke_api 无 String 快速路径）与 JS `RawMesh` 白名单修复；MTR 4.0 线同步白名单与版本。

## 本次修复（简略）

- **纹理画布**：C++ 纹理不再各占 Java 堆 `BufferedImage`（单实例约 157 MiB），直接写入 NativeImage 并复用纹理池
- **GC 分配**：复用车辆 wrapper/帧列表/内容快照/字体缓存，invoke_api 按内容字节查会话并复用输出缓冲
- **内容缓存去重**：字体掩码、文本、帧字符串以最终显示内容为键共享；不同脚本同显示内容复用，同一脚本不同内容不合并
- **RawMesh 白名单**：恢复 JS `DisplayHelper` 脚本解析
- **C++ 示例脚本**：缓存 API/RenderManager 对象，避免每帧 JSON 通道垃圾

详细改动、原因与验证记录见 [CHANGELOG](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
