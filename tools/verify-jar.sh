#!/usr/bin/env bash
# 产物质检：jar 编出来不等于能用。这里检查元数据是否与目标组合一致。
#
# 用法：bash tools/verify-jar.sh <jar 路径> <mc 版本> <加载器>
set -u

JAR="${1:-}"
MC="${2:-}"
PLATFORM="${3:-}"

if [ -z "$JAR" ] || [ ! -f "$JAR" ]; then
  echo "FAIL 找不到 jar: ${JAR:-<空>}"
  exit 1
fi

fail=0
ok()   { echo "  PASS  $1"; }
bad()  { echo "  FAIL  $1"; fail=1; }

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
unzip -q "$JAR" -d "$tmp"

echo "== 检查 $JAR（mc=$MC platform=$PLATFORM）=="

# 1) 不能打进 MC 自己的类（会跟游戏冲突）
if [ -d "$tmp/net/minecraft" ]; then
  bad "jar 里混入了 net/minecraft 下的游戏本体类"
else
  ok "没有混入游戏本体类"
fi

# 2) 模组自己的类必须在
if [ -d "$tmp/com/zqwyb/perfscope" ]; then
  ok "包含 com/zqwyb/perfscope 下的模组类"
else
  bad "缺少模组自己的类"
fi

if [ "$PLATFORM" = "fabric" ]; then
  f="$tmp/fabric.mod.json"
  if [ -f "$f" ]; then
    ok "fabric.mod.json 存在"
    if grep -q "\"minecraft\": \"${MC}\"" "$f"; then
      ok "fabric.mod.json 的 minecraft 版本 = ${MC}"
    else
      bad "fabric.mod.json 的 minecraft 版本不是 ${MC}"
      grep -n 'minecraft' "$f" | head -3
    fi
    if grep -q 'fabricloader' "$f"; then
      ok "fabric.mod.json 声明了 fabricloader 依赖"
    else
      bad "fabric.mod.json 缺少 fabricloader 依赖"
    fi
  else
    bad "缺少 fabric.mod.json"
  fi
fi

if [ "$PLATFORM" = "neoforge" ]; then
  f="$tmp/META-INF/neoforge.mods.toml"
  if [ -f "$f" ]; then
    ok "neoforge.mods.toml 存在"
    if grep -q "modId=\"m1b_perfscope\"" "$f"; then
      ok "mods.toml 的 modId 正确"
    else
      bad "mods.toml 的 modId 不对"
      grep -n 'modId' "$f" | head -3
    fi
    if grep -q 'versionRange="\[' "$f"; then
      ok "mods.toml 的 versionRange 已替换（不是未展开的占位符）"
    else
      bad "mods.toml 的 versionRange 看起来没被替换"
      grep -n 'versionRange' "$f" | head -3
    fi
  else
    bad "缺少 META-INF/neoforge.mods.toml"
  fi
fi

if [ "$fail" = "0" ]; then
  echo "质检通过"
else
  echo "质检不通过"
fi
exit $fail
