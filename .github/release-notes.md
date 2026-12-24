JCM Yanyang **2.3.1-1.0.14**：脚本性能优化 — API 调用二进制快路径与分派缓存、连续四边形绘制合批、确定性 C++ 内容未变化时跳过重绘与像素级增量纹理上传、Rhino 内容哈希编译缓存。main（MTR 4.0.x）与 port（MTR 4.1.x）同步实施。

## 本次优化（简略）

- **调用通道**：常见 native API 调用改用紧凑二进制请求与缓存的方法解析，减少 JSON 解析/重载扫描开销
- **绘制合批**：连续同纹理同层的四边形合并为单个调度回调，保持原绘制顺序与变换
- **增量重绘/上传**：确定性脚本显示输入未变时复用上次绘制；纹理仅写入并上传变化像素区域
- **JS 编译**：内容哈希键的编译缓存（修复热重载旧字节码）、编译类实例缓存与上下文复用
- **动态脚本保护**：使用时间/随机/到站状态等动态值的脚本始终正常执行，不会冻结动画

详细改动与验证见 [CHANGELOG](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
