JCM Yanyang **2.3.0-1.0.4**：双产品线完整交叉审查与修复基线对齐。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **mtr4.0.x（main / MTR 4.0.5 / MC 1.17.1–1.20.4）**：回移此前只落在 mtr4.1.x 的原生桥加固——未知/重复模块句柄的 UAF 与二次释放、并发 close 与渲染竞态、FFM host 表撕裂读、不可信长度上限、Reclaimer 静态析构 UAF、ABI 范围门；补回空站台列表守卫（渲染线程 `IndexOutOfBoundsException` 崩溃）、Rhino 10 秒看门狗（脚本顶层死循环永久挂住重载线程）、tint/translucent 缓存键碰撞与每帧 GPU 缓冲重建、交易记录原子写与损坏文件保留、`sound_category` 越界导致的服务器 tick 崩溃与零音量除零；`psd_glass` SDK 示例的 `snprintf` 栈溢出修复并纳入 CI 编译；native Release 优化级别 `-O2` → `-O3`（实测绘图原语几何平均快约 17%）
- **mtr4.1.x（port / MTR-Yanyang 4.1 / MC 1.21.1 / 1.21.4）**：恢复 4.1 移植时遗漏的四张车辆数据缓存 `synchronizedMap`（跨渲染/网络包/主线程并发写会 CME 崩客户端）与缓存空值守卫；1.0.3 deferred 重载管线改为 `AtomicBoolean` 消费并对每一步异常隔离，避免任一步抛异常导致「C++ 已 dispose、JS 未 reset」的静默半重置；`RawMesh.applyScale` 零缩放不再产出 `NaN` 法线；跑马灯字体缓存键改为 null-safe；native Release 同步 `-O3`
- **构建与工具链**：两条线统一维持 **C++17**（八平台 CI 工具链唯一都完整支持的标准；C++26 尚未定稿、cmake 3.16 不识别、MSVC / AppleClang / Android NDK 支持碎片化），性能优化由 Release-only 优化级别承担；`-march=native` 与 LTO 因产物需分发到任意 CPU 而显式不采用。MSVC Debug 的 `/O2` 与 `/RTC` 冲突、POSIX Debug 断言被关闭一并修正。本地构建使用 Zulu JDK 25
- **发布链**：修复 CurseForge 发布工作流把聚合 tag 同时当作 jar 文件名（缺 `-mtr4.0.x`/`-mtr4.1.x` 后缀）导致 12 条矩阵腿全部找不到资产的问题；Modrinth 发布脚本与默认 tag 从 `2.3.0-1.0.2` 同步到本版；`main` 线的 release notes 此前停留在 `2.3.0-1.0.2-hotfix.1`，已同步

## 审查与验证

本次对两条分支共约 2,900 个文件做了交叉比对与专项审查（渲染、重载/Mixin/线程、native C++ ABI、业务逻辑、构建/CI、近期提交回归六路并行），并以本机 Zulu JDK 25 + CMake 4.5.1 + Ninja + GCC 15.2 完成两线 native Release 构建与仓库自带无头回归（main 22/22、port 7/7 通过）。1.0.3 的红屏 deferred-reload 修复、`pids_1a` 注册修复、MTR 4.1 的 180° X 补偿与退化四边形发射均已逐行复核仍在，未回退。

**本机不具备实机启动游戏的条件**：崩溃/渲染类修复的证据链为静态调用路径 + 两线分支对照 + 无头回归，最终以 CI 多平台 Release Build 与实机安装为准。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
