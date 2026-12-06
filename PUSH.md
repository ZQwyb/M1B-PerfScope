# 推送到 GitHub

本机（DSH 手机）没有 GitHub 凭据，所以推送需要先生在自己电脑上执行。

## 1. 在 GitHub 上建空仓库

仓库名：`M1B-PerfScope`
归属：ZQwyb（先生自己名下，不放 ZyNova 组织）

**不要**勾选 README / .gitignore / license（本地已有，勾了会冲突）。

## 2. 在先生电脑上推送

```bash
# 把 /root/workspace/M1B-PerfScope 打包拷到电脑
# （scp / 微信文件传输均可）
cd M1B-PerfScope
git remote add origin https://github.com/ZQwyb/M1B-PerfScope.git
git branch -M main
git push -u origin main
```

## 3. 推完之后

仓库的 Actions 会自动触发 `build` workflow（3 代表版本 × 3 加载器 = 9 格）。
第一次跑完就能看到 Architectury Loom 到底支不支持 26.3 这个去混淆版本。
