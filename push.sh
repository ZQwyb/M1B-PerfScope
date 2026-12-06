#!/bin/bash
# 推到 GitHub（ZSQwyb/M1B-PerfScope）
# 前置：已把 /root/.ssh/id_ed25519_gh.pub 添加到 GitHub 账号的 SSH keys
set -e
cd "$(dirname "$0")"

git remote set-url origin git@github.com:ZQwyb/M1B-PerfScope.git
git branch -M main

# 远端若已有 README/LICENSE（建仓时勾了自动生成），会挡推送；
# 这里用 --force-with-lease 覆盖成我们本地这份完整历史。
if git ls-remote --heads origin main >/dev/null 2>&1; then
    git push --force-with-lease origin main
else
    git push -u origin main
fi

echo "推送完成： https://github.com/ZQwyb/M1B-PerfScope"
