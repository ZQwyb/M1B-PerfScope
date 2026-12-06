# M1B-PerfScope

MC 客户端性能遥测模组 —— CPU / GPU / 帧时间 / 区块生成耗时采集与调研。

**多版本 × 多加载器**：15 个 MC 版本（1.21.1 ~ 1.21.11、26.1 ~ 26.3），
Fabric / Forge / NeoForge —— 共 45 个 jar。

> 1.21.2 整版移除：Forge 从 1.21.1 直接跳到 1.21.3，该版本没有 Forge。
> 规则是**三个加载器齐备才支持一个版本**，不做部分加载器的版本。

---

## 这是什么

一个**客户端侧**的性能测量工具。它回答这些问题：

- 你的手机跑 MC，瓶颈在 CPU、GPU 还是内存？
- 世界生成时卡在哪个阶段（地形 / 装饰 / 光照 / 网格）？
- GPU 世界生成（GPUWorldGen 类方案）在真实设备上比 CPU 快还是慢？
- 开了光影后 GPU 占用与帧时间的实际关系？

数据默认**只留在本地**。上传是**可选开关，默认关闭**。

---

## 合规承诺

- 不采集 MC 用户名 / UUID / IP / 聊天内容 / 模组名 / 坐标原值
- install-id 是本地随机 UUID，与游戏账号零关联，可一键重置
- 上传默认关闭；关闭后模组**不发任何网络请求**
- 面板永远能显示「现在上报了什么」，可预览原始 JSON
- 发布到 Modrinth 时按其 2026-08 起的强制披露流程申报
  （勾选 `Contains telemetry` + 选择 `Opt-in` + 列出全部采集项）

---

## 架构

```
core/            纯 Java：采样、聚合、上报、配置。零 MC 依赖，零 loader 依赖
mc/src/main      MC 相关但跨版本通用的部分（反射访问 MC API）
mc/src/family121 仅 1.21.1 ~ 1.21.11（混淆，需要 mixin refmap）
mc/src/family26  仅 26.1 ~ 26.3（游戏已去混淆，不需要 refmap）
loader/fabric    加载器入口 + fabric.mod.json
loader/forge     加载器入口 + META-INF/mods.toml
loader/neoforge  加载器入口 + META-INF/neoforge.mods.toml
gradle/          版本矩阵表 + 单组合构建模板
```

所有组合共用同一份业务代码：`settings.gradle` 从 `gradle/versions.gradle`
的矩阵表动态生成 (MC版本 × 加载器) 子项目，每个子项目只叠加自己需要的源目录。

---

## 本地构建

需要 JDK 21（1.21.x）或 JDK 25（26.x）以及 Gradle Wrapper。

```bash
# 只构建一个组合（Phase 0 用）
./gradlew :mc-26.3-fabric:build

# 构建全部组合
./gradlew build

# 列出所有会被构建的组合
./gradlew projects
```

工具链：1.21.x 需要 JDK 21，26.x 需要 JDK 25。
装了 foojay resolver 后 Gradle 会自动下载所需 JDK，CI 上只需预装 JDK 25。

---

## 许可

MIT
