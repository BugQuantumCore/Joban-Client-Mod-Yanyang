JCM Yanyang **2.3.1-1.0.12**：修复 MTR 4.1 线类白名单拒绝 `ResourceLocation` 导致 `pids_1a` 与车辆脚本全部失效、世界贴图旋转 90°、APG 矮屏蔽门显示灰色方块、1.21.1 提示页文字模糊；新增 Windows / Linux / macOS 内置 GCC 编译器回退，并修正无 `.cpp` 脚本时误弹提示的问题。

## 本次修改（简略）

- **脚本解析（mtr4.1.x）**：脚本类白名单放行 `ResourceLocation` 等 MC 值类型，`Resources.id(...)` 不再解析失败
- **贴图旋转（mtr4.1.x）**：按 MTR 4.1 的 UV 约定修正 `drawTextureInWorld`、脚本贴图与四边形绘制，PIDS/蝴蝶灯/脚本贴图不再旋转 90°
- **APG 矮屏蔽门（mtr4.1.x）**：`apg_door_drl` 改为实体渲染形态 + 空模型，门板/贴图不再被 `cube_all` 方块遮挡
- **1.21.1 界面文字**：`TitledScreen` 等界面抑制自动二次 `renderBackground`，提示页正文改为自动换行不再缩小模糊
- **内置 GCC 回退**：系统编译器仍优先；未找到系统编译器时自动解压并调用 jar 内 Windows / Linux / macOS 的 GCC（首次解压设置可执行权限），内置 GCC 解压或启动失败时显示提示页并在加入游戏后聊天提示
- **提示条件**：仅在资源包实际声明 `.cpp` 脚本时提示编译器缺失
- **无内置编译器版**：另提供文件名带 `-no-compiler` 后缀的 jar（如 `JCM-Yanyang-fabric-2.3.1-1.0.12-mtr4.1.x+1.21.1-no-compiler.jar`），不包含随包内置的 GCC 归档、体积更小；仍优先使用系统编译器，未找到时按原逻辑提示

详细改动、原因与验证记录见 [CHANGELOG](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.20+

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
