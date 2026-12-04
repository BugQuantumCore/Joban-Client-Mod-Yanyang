JCM Yanyang **2.3.0-1.0.3**：修复 NeoForge 1.21.1 启动卡死在红 Mojang 载入界面的问题。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **mtr4.1.x**：修复 NeoForge 1.21.1 启动卡死在红 Mojang 载入界面（MTR 的 `Loaded N lifts` 后无任何日志、blocks 图集之后的全部图集不再加载）——MTR-Yanyang 在 NeoForge 上从 blocks.png 图集缝合事件里同步执行整个自定义资源重载，JCM 又在同一事件里同步重载整条 JS+C++ 脚本管线，载入界面因此被整条管线冻结。现改为重载结束后（主菜单出现前）的第一个客户端 tick 再执行管线，资源重载本体不再被 JCM 阻塞。F3+T 同样受益：重载先完成、脚本下一个 tick 重解析
- **mtr4.0.x**：无代码变更，仅为与 mtr4.1.x 系列保持同一版本号而重新构建
- **故障排查指引**：超大整合包 + 大量车辆资源包下，红 Mojang 屏停留最长约 60 秒属 MTR 侧 `awaitParsing` 的预期解析排空（日志出现 `Timed out waiting for async model parsing` 后继续）；若停留远超 1 分钟且无任何新日志，请抓取线程转储（`jcmd <pid> Thread.print`）反馈
- **说明**：日志中的 `Couldn't load overlays metadata: No key formats ...` 来自第三方资源包 pack.mcmeta 的手写错误（`min_format`/`max_format` 应为 `formats`），原版已自动跳过该 overlays 段、包照常加载，与启动卡死无关

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
