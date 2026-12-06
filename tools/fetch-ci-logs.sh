#!/bin/bash
# 拉取 CI 失败日志（GitHub job logs 接口需 admin 权限，故 CI 推到 ci-logs 分支）
# 用法: bash tools/fetch-ci-logs.sh
set -e
REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="/tmp/ci-logs"
mkdir -p "$OUT_DIR"
cd "$REPO_DIR"
echo "== 拉取 ci-logs 分支 =="
git fetch --quiet origin '+refs/heads/ci-logs/*:refs/remotes/origin/ci-logs/*' 2>/dev/null || true
for ref in $(git branch -r | grep 'origin/ci-logs/' | tr -d ' '); do
  name="${ref##*/}"
  path="ci-logs/${name}.log"
  if git cat-file -e "$ref:$path" 2>/dev/null; then
    git show "$ref:$path" > "$OUT_DIR/${name}.log"
    echo "  $name -> $OUT_DIR/${name}.log"
  fi
done
echo
echo "== 错误摘要 =="
for f in "$OUT_DIR"/*.log; do
  [ -e "$f" ] || continue
  echo "--- $(basename "$f") ---"
  awk '/What went wrong/{flag=1} flag{print; c++} c>14{exit}' "$f" | sed 's/^/  /'
  echo
done
