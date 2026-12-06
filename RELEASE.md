# 发布清单

发布到 Modrinth / CurseForge 时照这份填。

## 产物清单（16 个 MC 版本 × 2 个加载器 = 32 个 jar）

| MC 版本 | Fabric jar | NeoForge jar |
|---|---|---|
| 1.21.1 | m1b-perfscope-1.21.1-fabric.jar | m1b-perfscope-1.21.1-neoforge.jar |
| 1.21.2 | m1b-perfscope-1.21.2-fabric.jar | m1b-perfscope-1.21.2-neoforge.jar |
| 1.21.3 | m1b-perfscope-1.21.3-fabric.jar | m1b-perfscope-1.21.3-neoforge.jar |
| 1.21.4 | m1b-perfscope-1.21.4-fabric.jar | m1b-perfscope-1.21.4-neoforge.jar |
| 1.21.5 | m1b-perfscope-1.21.5-fabric.jar | m1b-perfscope-1.21.5-neoforge.jar |
| 1.21.6 | m1b-perfscope-1.21.6-fabric.jar | m1b-perfscope-1.21.6-neoforge.jar |
| 1.21.7 | m1b-perfscope-1.21.7-fabric.jar | m1b-perfscope-1.21.7-neoforge.jar |
| 1.21.8 | m1b-perfscope-1.21.8-fabric.jar | m1b-perfscope-1.21.8-neoforge.jar |
| 1.21.9 | m1b-perfscope-1.21.9-fabric.jar | m1b-perfscope-1.21.9-neoforge.jar |
| 1.21.10 | m1b-perfscope-1.21.10-fabric.jar | m1b-perfscope-1.21.10-neoforge.jar |
| 1.21.11 | m1b-perfscope-1.21.11-fabric.jar | m1b-perfscope-1.21.11-neoforge.jar |
| 26.1 | m1b-perfscope-26.1-fabric.jar | m1b-perfscope-26.1-neoforge.jar |
| 26.1.1 | m1b-perfscope-26.1.1-fabric.jar | m1b-perfscope-26.1.1-neoforge.jar |
| 26.1.2 | m1b-perfscope-26.1.2-fabric.jar | m1b-perfscope-26.1.2-neoforge.jar |
| 26.2 | m1b-perfscope-26.2-fabric.jar | m1b-perfscope-26.2-neoforge.jar |
| 26.3 | m1b-perfscope-26.3-fabric.jar | m1b-perfscope-26.3-neoforge.jar |

> 下载：CI 每编好一个组合就推到 `jars/<mc>-<platform>` 分支，
> 在 GitHub 上直接下载该分支里的 jar 即可（不用本地有电脑）。

> 依赖：Fabric 侧只需 fabric-loader（0.20.1），**不依赖 fabric-api**；
> NeoForge 侧只需 NeoForge 本体。

## Modrinth 条目

**分类**：Tools（工具）

**客户端侧**（Client-side）：是

**包含遥测**：**是（Contains telemetry）**，
**遥测类型**：**Opt-in（需玩家主动开启）**

### 简介（英文）

```
Client-side performance telemetry for Minecraft — CPU load, GPU utilization and
temperature, memory, JVM heap, frame time, loaded chunks and entities.

Everything is measured locally by default. Uploading is OFF by default and
requires the player to turn it on explicitly; the in-game panel always shows
exactly what would be sent (the raw JSON payload) before anything leaves the
machine.

No Minecraft username, UUID, IP address, chat content, mod list or raw
coordinates are ever collected.
```

### 遥测披露要列的采集项

| 字段 | 说明 | 是否可关闭 |
|---|---|---|
| `cpu_load` | 系统 CPU 占用率（0~1） | 是（`collectMcMetrics` / `collectGpuMetrics` 之外的总开关） |
| `gpu_util` | GPU 占用率（读不到就不上报，不编造） | 是（`collectGpuMetrics`） |
| `gpu_temp_c` | GPU 温度 | 是（`collectGpuMetrics`） |
| `mem_used_pct` | 内存占用百分比 | 是 |
| `jvm_heap_used_mb` | JVM 堆占用 | 是 |
| `fps` | 帧率 | 是（`collectMcMetrics`） |
| `frame_ms` | 帧时间 | 是（`collectMcMetrics`） |
| `chunks_loaded` | 已加载区块数 | 是（`collectMcMetrics`） |
| `entities_loaded` | 已加载实体数 | 是（`collectMcMetrics`） |
| 设备画像 | GPU 型号/厂商、GL 版本、CPU 型号与核数、内存、OS、屏幕分辨率、渲染距离、是否开光影、MC 版本、加载器、启动器、Java 版本 | 是 |
| `device_id` | 本地随机 UUID，与游戏账号零关联，可一键重置 | — |

### 绝不采集（要在描述里写明）

- Minecraft 用户名 / UUID / 邮箱
- IP 地址
- 聊天内容
- 模组列表（只存 `modpack_hash`）
- 原始坐标

## CurseForge 条目

同样的分类与披露口径；CurseForge 的项目描述里直接贴上面的英文简介，
并在正文首段标注「Opt-in telemetry, disabled by default」。

## 发布前检查清单

- [ ] `tools/verify-jar.sh` 对每个 jar 通过（CI 已自动跑）
- [ ] `core` 与 `McBridge` 自测通过（CI 已自动跑）
- [ ] Modrinth 的 `Contains telemetry` 勾选 + 选 `Opt-in`
- [ ] 遥测数据清单与上面表格一致
- [ ] 收集端地址已填进玩家配置（`endpoint`）
- [ ] 收集端可达（`curl https://<worker>/v1/health` 返回 ok）
- [ ] 面板能预览将上报的 JSON
