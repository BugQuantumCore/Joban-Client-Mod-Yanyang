JCM Yanyang **2.3.0-1.0.5**：修复 1.0.4 在 NeoForge 1.21.1 上卡在红色 Mojang 载入界面、无法进入主界面的问题。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **修复卡红屏（mtr4.1.x，NeoForge 1.21.1 / MC 1.21.1 实机日志）**：`RenderEyeCandyMixin` 的私有嵌套类 `TransformCache` 位于 mixin 包 `com.lx862.jcm.mixin` 下，Mixin 框架禁止该包内类被普通加载。MTR 在资源重载期间解析 eyecandy 渲染器时抛 `IllegalClassLoadError`，整次资源重载失败、原版移除全部资源包并反复回滚，客户端停在红色载入界面。现把缓存提取到普通包 `com.lx862.jcm.mod.render.EyeCandyTransformCache`，mixin 只引用它；缓存语义（弱键、原始值捕获、世界锚点、NBT 变化才重建）不变
- **mtr4.0.x**：fabric / forge 模块存在同一嵌套类结构，一并修复（该线未收到同类报告）
- **两条干扰项说明**：日志中的 `JcmMixinPlugin ... Skipped TianjinRenderRouteBaseMixin` 是未安装 Tianjin Metro 时的正常跳过，不是残留渲染类；`Iris ... Unknown variable: BIOME_PALE_GARDEN` 是光影包与 1.21.1 的兼容 WARN，与卡死无关
- **验证**：port 线 1.21.1 / 1.21.4 × fabric / neoforge 四组合编译通过；main 线 6 个 MC 版本 × fabric / forge 全部通过

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
