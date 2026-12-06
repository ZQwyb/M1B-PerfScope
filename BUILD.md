# 构建指南（2026-12-06 实测定稿）

这份文档记录的是真跑通过的构建方式，不是设想。

## 一个 build = 一个组合

    ./gradlew build -PmcVersion=26.3   -Pplatform=fabric
    ./gradlew build -PmcVersion=1.21.1 -Pplatform=neoforge

为什么不开 32 个子项目：Loom 把 minecraft 依赖绑在 Gradle build 级别，
一个 build 里编不了多个 MC 版本。所以用单工程加参数化，由 CI 矩阵逐格调用，
源码目录按 family / loader 叠加（见 build.gradle 的 srcDirs）。

## 环境要求

| 项 | 值 | 原因 |
|---|---|---|
| 运行 Gradle 的 JVM | JDK 25 | Fabric Loom 1.19 插件要求 JVM >= 25 |
| 编译目标 JDK | 1.21.x 用 21，26.x 用 25 | Gradle toolchain 自动下载（foojay） |
| Gradle | 9.8.0 | wrapper 已固定 |

> 构建 JVM 与编译目标 JDK 是两件事，别混。

## Fabric 侧：两个 plugin id 是两个变体

同一个 fabric-loom jar 里有两套 plugin id：

| plugin id | 实现类 | 用途 |
|---|---|---|
| fabric-loom | LoomGradlePlugin | remap 变体，给混淆版 MC（1.21.x）用，可配 mappings |
| net.fabricmc.fabric-loom | LoomNoRemapGradlePlugin | no-remap 变体，给已去混淆的 MC（26.x）用 |

用错变体会报 Cannot use Mojang mappings in a non-obfuscated environment，
因为 no-remap 变体会把 disableObfuscation 置 true，此时不允许再配 mappings。

所以：

- 1.21.x（混淆版，downloads 里有 client_mappings）：
  apply plugin fabric-loom，加 mappings net.fabricmc:yarn:<mc>+build.1:v2，依赖用 modImplementation
  为什么用 yarn 而不是 Mojang 官方映射：fabric-api 各子模块的 access widener 写的是
  intermediary 命名空间，官方映射期望 official 命名空间，会报
  Expected official namespace for access widener entry, found: intermediary。
  本模组访问 MC API 全靠反射（源码零 MC 导入），用哪套命名空间都一样。
- 26.x（已去混淆，元数据里没有 client_mappings）：
  apply plugin net.fabricmc.fabric-loom，不配 mappings，依赖用 implementation

## NeoForge 侧：版本号与插件版本都要按 MC 版本定

版本号方案（两代位数不同）：

| MC | NeoForge | 例 |
|---|---|---|
| 1.21.1 ~ 1.21.11 | 21.<minor>.<build>（三段） | 21.1.268 / 21.11.48 |
| 26.1 ~ 26.3 | 26.<minor>.<patch>.<build>（四段） | 26.1.2.130 / 26.3.0.119 |

26.x 每个 MC 补丁版本各有一支：MC 26.1 对应 26.1.0.x，MC 26.1.1 对应 26.1.1.x。

ModDevGradle 版本也随 MC 版本变化（照抄 NeoForge 官方各发布分支的 gradle.properties），
存在 gradle/mdg.properties，由 build.gradle 的 buildscript 块按 -PmcVersion 动态取。

有 6 个 MC 版本的 NeoForge 至今没有正式版，只有 beta：
1.21.2、1.21.6、1.21.7、1.21.9、26.1、26.1.1。

全部版本号写死在 gradle/versions.gradle，不在构建时联网解析，动态解析不可复现。

## 两个把全矩阵打挂的坑（都实测踩过）

### 1. Loom 1.19 的 access widener 只认 official 命名空间

fabric-api 的各子模块带 access widener，写的是 intermediary 命名空间。
Loom 1.19 处理时直接报：

    Expected official namespace for access widener entry, found: intermediary
    in mod: fabric-biome-api-v1

Mojang 官方映射和 yarn 都躲不掉（两种都试过，同样报错）。
新版 fabric-api 也不再单独发布子模块（fabric-lifecycle-events-v1 只剩 4.1.x 老版本），
所以没法只依赖需要的那个模块。

**结论：Fabric 侧不依赖 fabric-api，只依赖 fabric-loader。**
本模组访问 MC 全靠反射 + 自带 1 Hz 采样线程，onTick 本来就是空实现，去掉零损失。

### 2. ModDevGradle 不能太老

2.0.48-beta 这类老 MDG 依赖已经下线的 gradle-idea-ext 插件，在 Gradle 9 下解析失败：

    Could not resolve gradle.plugin.org.jetbrains.gradle.plugin.idea-ext:
    gradle-idea-ext:1.1.8

**结论：1.21.2 及以后统一用 MDG 2.0.124**（1.21.11 实测通过）；1.21.1 用 2.0.115（实测通过）。

## CI


| workflow | 触发 | 内容 |
|---|---|---|
| build.yml | push / PR | 6 格快速回归（1.21.1、1.21.11、26.3 乘 fabric、neoforge） |
| build-full.yml | 手动 / 每周 | 32 格全矩阵 |
| probe.yml | push / 手动 / 每周 | 抓官方版本清单到 ci-logs/probe 分支，是版本表的数据来源 |

### 怎么看 CI 失败日志

GitHub 的 job logs 接口需要仓库 admin 权限，公开仓库也拿不到。所以 CI 失败时会把日志
推到 ci-logs 分支，用 bash tools/fetch-ci-logs.sh 通过 SSH 拉取并打印错误摘要。

### 注意 YAML 里的反斜杠

run 块标量里反斜杠是字面量。shell 续行必须写单个反斜杠；写成两个会被 shell 当成
「转义反斜杠加换行」，命令直接被拼坏，而且日志里看不到任何 Gradle 输出，
极易误判成配置问题。

## 版本数据从哪来

probe.yml 在 CI 里抓官方 maven.neoforged.net 的 maven-metadata.xml
（1883 个版本号）和 meta.fabricmc.net 的 loader 推荐版本，
推到 ci-logs/probe 分支。本机 DNS 被污染拿不到这些，所以让 CI 当网络 oracle。
