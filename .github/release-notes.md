JCM Yanyang **2.3.1-1.0.11**：修复 1.21.1 NeoForge 下 MTR 覆盖 JCM 事件回调导致脚本管线不运行（`pids_1a` 不可用、vehicle 等脚本全部不显示），以及矮屏蔽门、关门指示器、信号灯等渲染错位。mtr4.0.x 线仅版本号对齐。

## 本次修复（简略）

- **NeoForge 事件覆盖**：JCM 改用自有事件桥（Fabric API / NeoForge 事件总线），不再写入 MTR 的单槽位 `EventRegistryClient/Server`；脚本重载管线、脚本维护、C++ 编译挂载、无编译器提示与服务端门方向/PSD 事件恢复
- **APG DRL 矮屏蔽门**：补回门开合 tick、增加视锥剔除、移除错贴图 45° 底裙板、关门指示灯回到原高度、补齐 `noOcclusion` 等方块属性
- **贴图半格错位**：蝴蝶灯（关门指示器）、静态信号灯、八达通查阅机、发车计时器、KCR 站名牌去除 MTR 4.1 预居中后的重复平移
- **mtr4.0.x**：无代码变更，仅版本对齐

详细改动、原因与验证记录见 [CHANGELOG](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
