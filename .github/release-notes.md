JCM Yanyang **2.3.0-1.0.8**：修复 PIDS 放置崩溃与 PIDS 1A 不发光，并完成一轮朝向/稳定性审查与原生构建优化。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **修复手持 PIDS 放置时客户端崩溃（打掉再放就闪退）**：双块 PIDS（PIDS 1A、LCD PIDS、RV PIDS、RV PIDS SIL）放置时，`Horizontal2MirroredBlock.getStateForPlacement` 把 `FACING` 设成玩家最近视线方向的反向；低头/抬头放置时该值是 `UP`/`DOWN`，而 `FACING` 是只含四个水平方向的 `HORIZONTAL_FACING`，`StateHolder.setValue` 抛 `IllegalArgumentException: Cannot set property facing to up on Block{mtr:pids_1a}`，客户端在放置管道里直接崩溃。打掉后低头看着地面再放，必然复现。现改用玩家的水平朝向（与 4.0 线一致）。
- **修复 PIDS 1A 放置后不亮**：port 的方块注册用 `settings -> new PIDS1ABlock(settings)`，而该构造器直接 `super(settings)`、忽略注册器属性；4.0 线使用无参构造器 `createDefaultBlockSettings(true, state -> 5)`，因此 PIDS 1A 丢失了光照等级 5、强度、`noOcclusion` 和活塞推动属性。现补回这些属性并保留 1.21.4 的 registry id。
- **朝向审查**：`DirectionalBlock.getStateForPlacement` 不再把最近视线方向折成 2D 值（低头/抬头会静默变成 EAST，导致所有朝向方块贴错墙）；`HorizontalDoubleBlockBehavior.canBePlaced` 改用水平朝向的顺时针方向检查双块结构。
- **稳定性加固**：脚本实例失效判断对已卸载/已移除的方块实体加入 `level == null` 与 `isRemoved()` 保护，避免客户端 tick 的实例清扫在断线、换维度或打掉重放时 NPE；`PIDSBlockEntity.setData` 恢复数组空值保护；`PIDSScreen` 对畸形包的行数组按较短长度对齐。
- **原生 C++ 优化**：未指定构建类型时默认 `Release`，所有非 Debug 配置启用 `-O3`（GCC/Clang）/`/O2`（MSVC）与 `-DNDEBUG`；新增 `-fno-semantic-interposition`、`-fno-math-errno` 与 MSVC `/Gy /Gw`。PIDS/PSD 的 `Text::draw`、`Texture::draw`、`Gfx2D::font_metrics` 与 `CycleTracker` 去掉逐帧重复 `strlen`；`frame.hpp` 的 bump arena 与 `gfx2d.hpp` 的 scratch 复用保持不变。
- **验证**：原生 bridge、4 个示例与 native/bench 目标在 `-O3 -DNDEBUG -fno-semantic-interposition -fno-math-errno` 下编译通过；修改过的 Java 源文件经语法解析检查通过。本机无法实机启动游戏，PIDS 修复的证据链见 CHANGELOG。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
