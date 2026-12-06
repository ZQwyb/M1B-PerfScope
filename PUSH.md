# 推送到 GitHub

本机（DSH 手机）没有 GitHub 凭据，但**不需要电脑**——
已在手机上生成 SSH 密钥对，只要先生把公钥加进 GitHub 账号即可。

## 一次性设置（手机浏览器即可）

1. 打开 https://github.com/settings/keys
2. 点 **New SSH key**，Title 随便填（例如 `dsh-phone`）
3. Key 粘贴下面这一整行：

```
ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIJIGRNR3bmQtMqFyP4jJRTWL29zWS20JmSF5zz/TljD0 dsh@phone-m1b-perfscope
```

4. 点 **Add SSH key**（需要输入 GitHub 密码或 2FA 验证）

## 每次推送

在 DSH 上直接跑：

```bash
cd /root/workspace/M1B-PerfScope && ./push.sh
```

`push.sh` 会自动：
- 确认 remote 指向 `git@github.com:ZQwyb/M1B-PerfScope.git`
- 把当前分支改名 main
- 推送（远端若已有 README/LICENSE 会用 --force-with-lease 覆盖成我们这份）

## 建仓库时的注意事项

在 GitHub 新建仓库页面：

- 仓库名：`M1B-PerfScope`
- 可见性：**Public**
- **不要勾**「添加自述文件」「添加 .gitignore」「添加许可证」
  —— 我们本地已经有 README.md / .gitignore / LICENSE，
  远端自动生成会造成冲突（push.sh 已用 --force-with-lease 兜底，但干净些更好）

## 推送后

仓库的 Actions 会自动触发 `build` workflow（3 代表版本 × 2 加载器 = 6 格）。
第一次跑完就能看到 Architectury Loom 到底支不支持 26.3 这个去混淆版本。
