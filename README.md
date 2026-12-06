# M1B-PerfScope

MC 客户端性能遥测模组 —— CPU / GPU / 帧时间 / 区块生成耗时采集与调研。

**多版本 × 多加载器**：16 个 MC 版本（1.21.1 ~ 1.21.11、26.1 ~ 26.3），
Fabric + NeoForge —— 共 32 个 jar。

> 加载器只做 Fabric 与 NeoForge，Forge 不做（2026-12-06 定案）。
> 所以 1.21.2 没有 Forge 这件事不再影响它 —— 该版本照常支持 Fabric + NeoForge。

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
loader/neoforge  加载器入口 + META-INF/neoforge.mods.toml
gradle/          版本矩阵表 + 依赖解析
```

所有组合共用同一份业务代码，构建方式是**单工程 + 参数化**：

    ./gradlew build -PmcVersion=26.3   -Pplatform=fabric
    ./gradlew build -PmcVersion=1.21.1 -Pplatform=neoforge

之所以不开 32 个子项目：**Loom 把 minecraft 依赖绑在 Gradle build 级别**，
一个 build 里编不了多个 MC 版本。所以由 CI 矩阵逐格调用，源码目录按 family/加载器叠加。

加载器只有 **Fabric** 与 **NeoForge**。Forge 不做 —— 这样 1.21.2 没有 Forge
也不影响它照常支持。

---

## 本地构建

需要 JDK 21（1.21.x）或 JDK 25（26.x）以及 Gradle Wrapper。

```bash
# 构建一个组合（Phase 0 用）
./gradlew build -PmcVersion=26.3 -Pplatform=fabric

# 全部 32 个组合由 CI 矩阵逐格构建：
#   .github/workflows/build.yml       6 格快速回归（push / PR）
#   .github/workflows/build-full.yml  32 格全矩阵（手动 / 每周）
#   .github/workflows/probe.yml       抓取官方版本清单（版本号表的来源）
```

构建 JVM 一律用 JDK 25（Loom 1.19 插件要求运行 Gradle 的 JVM >= 25）；
1.21.x 的**编译目标** JDK 21 由 Gradle toolchain 自动下载。

> 排查 CI 失败：`bash tools/fetch-ci-logs.sh` —— GitHub 的日志接口需要仓库 admin 权限，
> 所以 CI 失败时会把日志推到 `ci-logs/<mc>-<platform>` 分支，用 SSH 就能拉到完整报错。

工具链：1.21.x 需要 JDK 21，26.x 需要 JDK 25。
装了 foojay resolver 后 Gradle 会自动下载所需 JDK，CI 上只需预装 JDK 25。

---

## 数据收集端

数据落在自己的 Cloudflare Worker + D1 上（`backend/` 目录）：

- `POST /v1/ingest` —— 接收批次（gzip 的 JSON），按 `batch_id` 幂等去重
- `GET /v1/stats` —— 聚合查询（按 MC 版本 / 加载器 / GPU 厂商等维度分组）
- `GET /v1/health` —— 健康检查

```bash
cd backend
npx wrangler d1 create m1b-perfscope          # 把 database_id 填进 wrangler.toml
npx wrangler d1 execute m1b-perfscope --file=schema.sql
npx wrangler deploy
```

本地契约自测（假 D1，21 项断言）：

```bash
node backend/test/worker.test.mjs
```

详细说明见 `backend/README.md`。

## 许可


MIT
