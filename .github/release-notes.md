JCM Yanyang **2.3.1-1.0.8**（mtr4.1.x 线）：同步上游 2.3.1 的脚本 API 与修复，并包含 1.0.8 的 PIDS 放置/光照修复。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **脚本 API（上游 2.3.1）**：`QuadDrawCall.light(int)` / `alpha(float)`、`Text.alpha(float)`、`Texture.alpha(float)`；`Text`/`Texture` 的 `italic`、`bold`、`shadowed`、`naturalLight` 支持布尔参数重载；修复 `Text.shadowed()` 阴影绘制在文字前面的问题；`EntityWrapper.isNoClip()`、`isDead()`、`ridingEntity()` 与 `PlayerEntityWrapper.health()`、`maxHealth()`、`isInLava()`；`LiftWrapper.getCurrentFloor()`；车辆脚本 `isRendered()`/`isCarRendered()` 在乘坐本车时返回 true；`ctx.setDebugInfo` 捕获调用时的字符串；脚本类黑白名单收紧。
- **方块修复（上游 2.3.1）**：PIDS Projector 预览/放弃时不再清空已选平台（传入 `LongAVLTreeSet` 副本）。`IntegerTextField` 数字输入崩溃、`SoundLooper` 畸形配置、`FareSaver` 前缀/货币读取在本线已先行修复。
- **1.0.8 保留项**：双块 PIDS 放置崩溃修复（低头/抬头放置时 `HORIZONTAL_FACING` 被写成 `UP`/`DOWN`）、PIDS 1A 光照等级 5 恢复、朝向审查、脚本实例空指针加固、原生构建默认 `Release` 且非 Debug 全部 `-O3`（GCC/Clang）/`/O2`（MSVC）+ `-DNDEBUG`。
- **验证**：`MTR 4.1 Port Build` 的 `natives` + 1.21.1/1.21.4 × fabric/neoforge 全部 success；native bridge、示例与 bench 在 `-O3` 下编译通过。本机无法实机启动游戏，PIDS 修复证据链见 CHANGELOG。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
