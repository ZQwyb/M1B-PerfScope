#!/usr/bin/env bash
# 产物质检：jar 编出来不等于能用。这里检查元数据是否与目标组合一致。
#
# 用法：bash tools/verify-jar.sh <jar 路径...> <mc 版本> <加载器>
#
# 注意：build/libs/*.jar 会同时匹配到 sources jar，所以要从参数里
# 挑出主 jar（文件名不以 -sources.jar 结尾），并且不能把参数位置搞错
# —— 位置错了会「什么都没检还显示通过」，比不检更危险。
set -u

# --- 解析参数：最后一个是加载器，倒数第二个是 MC 版本，前面全是 jar 路径 ---
if [ "$#" -lt 3 ]; then
  echo "FAIL 用法: $0 <jar 路径...> <mc 版本> <加载器>"
  exit 1
fi

PLATFORM="${!#}"
set -- "${@:1:$(($# - 1))}"
MC="${!#}"
set -- "${@:1:$(($# - 1))}"

JAR=""
for a in "$@"; do
  case "$a" in
    *.jar)
      case "$a" in
        *-sources.jar) continue ;;
      esac
      if [ -f "$a" ]; then
        JAR="$a"
        break
      fi
      ;;
  esac
done

if [ -z "$JAR" ]; then
  echo "FAIL 找不到主 jar（非 sources 的 .jar 文件）"
  exit 1
fi

if [ -z "$MC" ] || [ -z "$PLATFORM" ]; then
  echo "FAIL 参数解析失败（mc='$MC' platform='$PLATFORM'）"
  exit 1
fi

fail=0
ok()  { echo "  PASS  $1"; }
bad() { echo "  FAIL  $1"; fail=1; }

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
unzip -q "$JAR" -d "$tmp"

echo "== 检查 $(basename "$JAR")（mc=$MC platform=$PLATFORM）=="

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

# 3) 字节码版本必须与目标 JDK 对上（玩家 JVM 跑不动就等于废 jar）
case "$MC" in
  26.*) EXPECT_MAJOR=69 ;;   # Java 25
  *)   EXPECT_MAJOR=65 ;;   # Java 21
esac
MAJOR=$(unzip -p "$JAR" com/zqwyb/perfscope/core/Json.class 2>/dev/null | od -An -tu1 -j6 -N2 | awk '{print $1*256+$2}')
if [ -z "$MAJOR" ]; then
  bad "读不到字节码主版本"
elif [ "$MAJOR" != "$EXPECT_MAJOR" ]; then
  bad "字节码主版本 $MAJOR，应为 $EXPECT_MAJOR（MC $MC）"
else
  ok "字节码主版本 $MAJOR（MC $MC 对应 JDK 正确）"
fi
if [ "$PLATFORM" = "fabric" ]; then
  f="$tmp/fabric.mod.json"
  if [ -f "$f" ]; then
    ok "fabric.mod.json 存在"
    if grep -q "\"minecraft\"[[:space:]]*:[[:space:]]*\"$MC\"" "$f"; then
      ok "fabric.mod.json 的 minecraft 版本 = $MC"
    else
      bad "fabric.mod.json 的 minecraft 版本不是 $MC"
      grep -n 'minecraft' "$f" | head -3
    fi
    if grep -q 'fabricloader' "$f"; then
      ok "fabric.mod.json 声明了 fabricloader 依赖"
    else
      bad "fabric.mod.json 缺少 fabricloader 依赖"
    fi
    if grep -q 'fabric-api' "$f"; then
      bad "fabric.mod.json 里出现了 fabric-api 依赖（本模组不依赖它，AW 会让构建挂）"
    else
      ok "没有 fabric-api 依赖"
    fi
  else
    bad "缺少 fabric.mod.json"
  fi
fi

if [ "$PLATFORM" = "neoforge" ]; then
  f="$tmp/META-INF/neoforge.mods.toml"
  if [ -f "$f" ]; then
    ok "neoforge.mods.toml 存在"
    if grep -Eq 'modId[[:space:]]*=[[:space:]]*"m1b_perfscope"' "$f"; then
      ok "mods.toml 的 modId 正确"
    else
      bad "mods.toml 的 modId 不对"
      grep -n 'modId' "$f" | head -3
    fi
    if grep -Eq 'versionRange[[:space:]]*=[[:space:]]*"\[' "$f"; then
      ok "mods.toml 的 versionRange 已替换（不是未展开的占位符）"
    else
      bad "mods.toml 的 versionRange 看起来没被替换"
      grep -n 'versionRange' "$f" | head -3
    fi
    if grep -q '\${' "$f"; then
      bad "mods.toml 里还有未展开的占位符"
      grep -n '\${' "$f" | head -3
    else
      ok "mods.toml 没有残留占位符"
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
