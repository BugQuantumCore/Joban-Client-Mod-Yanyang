JCM Yanyang **2.3.1-1.0.15**：修复 review-6 审查发现的调用通道缓存截断、合批/缓存线程安全、增量重绘冻结与点击丢失、Rhino 缓存碰撞、画布复用残留等问题，并补齐 main 分支 native canvas/model pool。

## 本次修复（简略）

- **API 通道**：数值适配分区缓存避免 long→int 截断；解析缓存有界；错误回复缓冲清理；二进制读取边界安全
- **渲染合批**：批处理数组池化，稳态零分配
- **增量重绘**：默认所有模块动态不跳过；确定性脚本需显式标记；eyecandy 点击事件强制渲染；跳过帧轻量重置
- **Rhino 缓存**：SHA-256 内容寻址，清理联动
- **画布/模型池**：port 复用画布清零 GL 纹理防串车；main 同步 native canvas 与模型池；字形掩码预算准确
- **并发/可见性**：车辆相机可见性每帧重算；PSD/Stops 缓存并发安全、强签名与只读视图
- **DisplayHelper / MTR .28 补丁（2026-12-26 重打包）**：修正未配置 `offsets` 时的字段拼写错误与 `paintingSize` 纵向缩放误用 `texArea[4]`（应为 `texArea[3]`，否则出现 NaN/错位/空白）；补齐未知槽位与错误版本提示；`getThisRouteStops()` 对空停靠数据/非法索引安全返回空列表；依赖升级并适配 MTR-Yanyang **yanyang.28**（`RenderVehicles` 车辆级/转向架与 `RenderLifts` 每梯 `lambda$render$` 按 Fabric / NeoForge 条件编译）

详细改动见 [CHANGELOG](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)。

## 下载与兼容

- `*-mtr4.0.x+<MC 版本>.jar`：MTR 4.0.x（Fabric / Forge，MC 1.17.1–1.20.4）
- `*-mtr4.1.x+<MC 版本>.jar`：MTR 4.1.x（Fabric / NeoForge，MC 1.21.1 / 1.21.4），依赖 MTR-Yanyang 4.1.0-beta-2.yanyang.28+（Mixin 已适配 .28 各加载器的 `lambda$render$` 编号）

与原版 JCM 共用 `jsblock`，**只能安装其中一个**；Fabric 版另需 Fabric API。

[开发文档](https://bugquantumcore.github.io/Joban-Client-Mod-Yanyang/) · [完整更新日志](https://github.com/BugQuantumCore/Joban-Client-Mod-Yanyang/blob/port/mtr-4.1.0/CHANGELOG.md)
