# 发布渠道怎么选（供定案）

| | Modrinth | CurseForge |
|---|---|---|
| 需要账号 | 要 | 要 |
| 上传方式 | API / 网页 | API / 网页 |
| 遥测披露 | 2026-08 起**强制**：勾 `Contains telemetry` + 选 `Opt-in` + 列采集项 | 需要在描述里自行声明 |
| 多版本多加载器 | 一个项目可以挂多个文件，按 loader/game version 打标签 | 一个项目也可以挂多个文件 |
| 读者群 | 偏技术向、爱折腾多版本 | 偏大安装量 |
| 对「一个模组 17 个 MC 版本 × 2 加载器」 | 标签体系更好用（game version + loader + client-side） | 分类粗一些 |

## 我的建议

**先上 Modrinth**，理由：

1. 它的游戏版本 / 加载器标签体系，正好匹配「17 个版本 × 2 加载器」的矩阵，
   下载页能直接筛。
2. 遥测披露是强制的 —— 我们本来就要合规申报，被迫先把采集项写清楚反而是好事。
3. CurseForge 可以之后再补（同一套 jar 直接传）。

## 无论选哪个，都要准备好的

- `RELEASE.md` 里的 33 个 jar 清单（已写好）
- 遥测披露文案与采集项全表（已写好，在 `RELEASE.md`）
- 下载入口：现在 jar 在 GitHub 的 `jars/<mc>-<platform>` 分支，
  发布页可以先指向 GitHub，等上传到平台再换。

## 需要先生提供

- Modrinth（或 CurseForge）账号
- 发布 token（Modrinth API token，在账号设置里生成）

有了 token 我可以直接用 API 把 33 个文件传上去、按版本打标签、填描述。
