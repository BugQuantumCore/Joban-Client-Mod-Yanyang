JCM Yanyang **2.3.0-1.0.7**：修复 1.0.6 在 Sinytra Connector（NeoForge 1.21.1）下**启动即崩溃、无法进入游戏**的问题。两个系列版本号对齐，发布于同一 Release。

## 更新内容

- **修复启动崩溃（mtr4.1.x）**：`DoorBlockChangeMixin` 原先注入 `Level.setBlock(BlockPos,BlockState,int,int)` 并写明四参描述符。Connector 会把 Fabric 模组的 reference map 二次改写到 Mojang 命名空间，遇到**重载方法名**时会丢掉描述符、退化为按名字匹配，落到三参 `setBlock(BlockPos,BlockState,int)`，回调参数与目标不符，Mixin 在 `Level` 上抛 `InvalidInjectionException` —— `Level` 是启动必经类，客户端直接起不来。现改注入**名字唯一**的 `LevelChunk.setBlockState(BlockPos,BlockState,int)`（所有世界 API 写入都汇聚于此），选择器不带描述符，不可能解析错成员；并从返回值直接取被替换的旧方块状态
- **mixin `compatibilityLevel` 回退到 `JAVA_17`**：1.0.6 把它从 `JAVA_17` 提到 `JAVA_21`，这是 1.0.4/1.0.5（同选择器可正常启动）与 1.0.6 之间唯一相关变更。现回退到经实机验证可启动的级别，Mixin 的 `Class version 65` 提示属 DEBUG 级已知无害告警
- **mtr4.0.x**：无代码变更，仅版本号对齐重新构建（该线走 yarn 映射、不经过 Connector）
- **验证**：port 线 1.21.1 / 1.21.4 × fabric / neoforge 四组合编译通过

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
