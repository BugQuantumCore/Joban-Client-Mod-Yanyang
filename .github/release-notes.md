JCM Yanyang **2.3.0-1.0.6**：修复旺角车站牌放置崩溃、Sinytra Connector 下所有脚本不绘制、迪士尼线低屏蔽门渲染为石头。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **修复手持/放置旺角车站牌（`kcr_name_sign`）崩溃（mtr4.1.x）**：天花板附着方块的 `FACING` 是水平四向属性，但放置时把 `getNearestLookingDirection()` 原样写入，玩家仰头/俯视时得到 UP/DOWN，`setValue` 抛 `IllegalArgumentException`。现折叠为 `Direction.from2DDataValue(...)`，所有继承该基类的方块（站名牌、出口牌、吊装牌等）一并修复
- **修复所有脚本不绘制（mtr4.1.x）**：脚本管线的唯一触发点是 MTR `CustomResourceLoader.reload()` 的 mixin TAIL 注入；在 Sinytra Connector 下该类在 mixin 挂载前就被加载，注入不生效且不报错，管线从不执行。现改为注册 Minecraft 自己的客户端资源重载监听器（Fabric / NeoForge 1.21.1 / NeoForge 1.21.4 三套 API），重载完成后必定触发
- **修复迪士尼线低屏蔽门渲染为石头（mtr4.1.x）**：`RenderDRLAPGDoor` 引用了不存在的 `apg_door_1_*.png`，四张面板全部加载失败、回退到 `block/stone` 占位；现改指实际资源 `psdapg/drlapg/apg_door_*.png`
- **mixin `compatibilityLevel` 改为 `JAVA_21`**：jar 以 release 21 编译，此前的 `JAVA_17` 声明会让 Mixin 报 class version 警告
- **mtr4.0.x**：无代码变更，仅版本号对齐重新构建
- **加载时长说明**：本次修复不会让载入界面变慢（脚本管线仍在主菜单后的第一个 tick 执行）。日志中的 5 分钟级启动主要来自 MTR 解析 526 辆车 / 166 条轨 / 18 个物件，以及 `eyelib` 的 `attachment` 未知键错误（单次会话 12 840 行刷屏），与 JCM 无关
- **验证**：port 线 1.21.1 / 1.21.4 × fabric / neoforge 四组合编译通过

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
