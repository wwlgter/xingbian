#!/usr/bin/env bash
# 一键跑完：生成素材 → 编译引擎与测试 → 用真实 ffmpeg 跑全部用例。
# 全绿（退出码 0）才算通过。
set -uo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
ENGINE_SRC="$ROOT/engine/src/main/java/io/github/wwlgter/xingbian/engine"
OUT="$PWD/out"
MEDIA="$PWD/media"

echo "########## 环境 ##########"
java -version 2>&1 | head -1
javac -version 2>&1
/usr/bin/ffmpeg -version 2>&1 | head -1
echo

echo "########## 1. 生成素材 ##########"
./gen_media.sh || { echo "素材生成失败"; exit 1; }
echo

echo "########## 2. 编译引擎（-source 8 -target 8）##########"
rm -rf "$OUT"
mkdir -p "$OUT"
# Probe.java 依赖 ffmpeg-kit 与 Android，桌面端跑不了，只编译纯 Java 的四个
PURE="$ENGINE_SRC/Spec.java $ENGINE_SRC/FfmpegArgs.java $ENGINE_SRC/Presets.java $ENGINE_SRC/MediaInfo.java $ENGINE_SRC/SpatialSpec.java $ENGINE_SRC/HrtfBank.java $ENGINE_SRC/Segment.java $ENGINE_SRC/Clip.java $ENGINE_SRC/LoudnessMeter.java"
if ! javac -source 8 -target 8 -encoding UTF-8 -d "$OUT" $PURE 2>&1 | grep -v 'bootstrap class path' | grep -v '^1 warning$'; then
  :
fi
# 引擎必须编译通过：确认 class 产物齐全
for c in Spec FfmpegArgs Presets MediaInfo; do
  if [ ! -f "$OUT/io/github/wwlgter/xingbian/engine/$c.class" ]; then
    echo "引擎编译失败：缺 $c.class"
    exit 1
  fi
done
# 引擎源码不许出现 android.*
if grep -rn 'import android\.\|android\.app\.\|android\.content\.\|android\.os\.' $PURE >/dev/null 2>&1; then
  echo "引擎源码里出现了 android.* 引用"
  exit 1
fi
echo "引擎编译通过，且没有 android.* 引用"
echo

echo "########## 3. 编译测试入口 ##########"
javac -source 8 -target 8 -encoding UTF-8 -cp "$OUT" -d "$OUT" EngineTest.java 2>&1 \
  | grep -v 'bootstrap class path' | grep -v '^1 warning$'
if [ ! -f "$OUT/EngineTest.class" ]; then
  echo "测试入口编译失败"
  exit 1
fi
echo "测试入口编译通过"
echo

echo "########## 4. 跑用例（真实 ffmpeg）##########"
java -cp "$OUT" EngineTest "$MEDIA" "$OUT/work"
rc=$?

echo
echo "########## 结束 ##########"
if [ $rc -eq 0 ]; then
  echo "ALL GREEN"
else
  echo "有失败用例，退出码 $rc"
fi
exit $rc
