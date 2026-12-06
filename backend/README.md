# 遥测收集端（Cloudflare Worker + D1）

M1B-PerfScope 的数据**全部落在先生自己这里**：mod 默认**不上传**，玩家在设置里显式开启后，
批次才会 POST 到这个 Worker。

## 目录

| 文件 | 作用 |
|---|---|
| `worker.js` | Worker 本体：接收上报 + 聚合查询 |
| `schema.sql` | D1 表结构 |
| `wrangler.toml` | 部署配置 |

## 端点

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/v1/ingest` | 接收批次（gzip 的 JSON），幂等（按 batch_id 去重） |
| GET | `/v1/stats` | 聚合查询 |
| GET | `/v1/health` | 健康检查 |

### 上报请求

```
POST /v1/ingest
Content-Type: application/json
Content-Encoding: gzip
X-Batch-Id: <批次号>

<gzip 后的 JSON>
```

载荷结构（与 `core/.../Aggregator.java#build` 完全对应）：

```json
{
  "schema": 1,
  "batch_id": "...",
  "profile": { "gpu_renderer": "...", "mc_version": "1.21.1", "loader": "fabric", "...": "..." },
  "window": { "from": 1700000000000, "to": 1700000900000 },
  "metrics": { "frame_ms": { "n": 900, "p50": 12.3, "p95": 18.9, "p99": 25.1, "min": 9.8, "max": 40.2, "avg": 13.1 } },
  "events": [ { "t": 1700000000000, "type": "chunk_gen", "v": 12.5, "ctx": {} } ]
}
```

### 查询示例

```bash
# 各 MC 版本的帧时间 p95（近 7 天）
curl 'https://<worker>.workers.dev/v1/stats?metric=frame_ms&since=7d'

# 只看某个版本 + 加载器
curl 'https://<worker>.workers.dev/v1/stats?metric=frame_ms&mc_version=1.21.1&loader=fabric'

# 按 GPU 厂商分组
curl 'https://<worker>.workers.dev/v1/stats?metric=frame_ms&group=gpu_vendor'
```

返回：

```json
{
  "metric": "frame_ms",
  "group": "mc_version",
  "groups": [ { "key": "1.21.1", "batches": 128, "p50": 12.4, "p95": 19.2, "p99": 25.0, "avg": 13.3, "min": 9.8, "max": 40.2 } ]
}
```

## 部署

```bash
cd backend
npx wrangler d1 create m1b-perfscope          # 记下 database_id，填进 wrangler.toml
npx wrangler d1 execute m1b-perfscope --file=schema.sql
npx wrangler deploy
```

部署完把 worker 域名填进 mod 的配置：

```json
{
  "endpoint": "https://<worker>.workers.dev/v1/ingest",
  "uploadEnabled": true
}
```

（`uploadEnabled` 默认 **false**，必须玩家自己改。）

## 隐私边界（不可协商）

本端点只收硬件画像与性能指标。**不收、也不允许收**：

- MC 用户名 / UUID / 邮箱
- IP 地址（Worker 会看到，但代码里不落库、不记录）
- 聊天内容 / 坐标 / 实体信息
- 模组列表（只存 `modpack_hash`，不存模组名）

`device_id` 是客户端本地生成的随机 UUID，与账号无关。

## 数据保留

D1 免费额度有限，建议定期清理：

```sql
DELETE FROM metric_samples WHERE batch_id IN (
  SELECT batch_id FROM batches WHERE received_at < <毫秒时间戳>
);
DELETE FROM events WHERE ts < <毫秒时间戳>;
DELETE FROM batches WHERE received_at < <毫秒时间戳>;
```
