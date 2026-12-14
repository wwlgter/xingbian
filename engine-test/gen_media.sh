#!/usr/bin/env bash
# 用 ffmpeg lavfi 生成真实测试素材到 media/。全部离线、确定性。
set -euo pipefail
cd "$(dirname "$0")"
FF=/usr/bin/ffmpeg
L="-hide_banner -loglevel error -y"
mkdir -p media

gen() {
  local name="$1"; shift
  if [ -s "media/$name" ]; then
    echo "  [skip] $name"
    return 0
  fi
  echo "  [gen ] $name"
  "$FF" $L "$@" "media/$name"
}

echo "生成测试素材："

# 1. 立体声 48k，带音视频的 mp4（左右声道不同频率，环绕/增益类测试才有意义）
gen stereo48_av.mp4 \
  -f lavfi -i "sine=f=300:d=5:r=48000" \
  -f lavfi -i "sine=f=900:d=5:r=48000" \
  -f lavfi -i "testsrc2=s=640x360:r=15:d=5" \
  -filter_complex "[0:a][1:a]amerge=inputs=2,pan=stereo|c0=c0|c1=c1[a]" \
  -map "[a]" -map 2:v \
  -c:a aac -b:a 192k -c:v libx264 -crf 23 -shortest

# 2. 单声道 44.1k 的 mp4
gen mono441_av.mp4 \
  -f lavfi -i "sine=f=440:d=5:r=44100" \
  -f lavfi -i "testsrc2=s=320x240:r=15:d=5" \
  -c:a aac -b:a 128k -ac 1 -c:v libx264 -crf 23 -shortest

# 3. 5.1 声道的 mkv
gen surround51.mkv \
  -f lavfi -i "sine=f=200:d=4:r=48000" \
  -f lavfi -i "testsrc2=s=320x240:r=15:d=4" \
  -c:a aac -b:a 256k -ac 6 -c:v libx264 -crf 23 -shortest

# 4. 纯音频的 m4a
gen audio_only.m4a \
  -f lavfi -i "sine=f=523:d=5:r=48000" -ac 2 -c:a aac -b:a 160k

# 5. 没有音轨的视频（错误路径要用）
gen noaudio.mp4 \
  -f lavfi -i "testsrc2=s=320x240:r=15:d=3" -an -c:v libx264 -crf 23

# 6. 2000x1500 的 png
gen photo_2000x1500.png \
  -f lavfi -i "testsrc2=s=2000x1500:r=1:d=1" -frames:v 1 -c:v png

# 7. 带 EXIF 旋转（Orientation=6，即顺时针 90°）的 jpg
if [ ! -s media/photo_exif_rot90.jpg ]; then
  echo "  [gen ] photo_exif_rot90.jpg"
  tmp=$(mktemp -d)
  "$FF" $L -f lavfi -i "testsrc2=s=2000x1500:r=1:d=1" -frames:v 1 -q:v 2 "$tmp/base.jpg"
  python3 - "$tmp/base.jpg" "media/photo_exif_rot90.jpg" <<'PY'
import struct, sys
src, dst = sys.argv[1], sys.argv[2]
d = open(src, 'rb').read()
assert d[:2] == b'\xff\xd8', 'not a jpeg'
# 大端 TIFF：1 个 IFD 条目，Orientation(0x0112) = SHORT = 6
entries = struct.pack('>HHI', 0x0112, 3, 1) + struct.pack('>HH', 6, 0)
ifd = struct.pack('>H', 1) + entries + struct.pack('>I', 0)
tif = b'Exif\x00\x00' + b'MM\x00\x2a\x00\x00\x00\x08' + ifd
app1 = b'\xff\xe1' + struct.pack('>H', len(tif) + 2) + tif
open(dst, 'wb').write(d[:2] + app1 + d[2:])
PY
  rm -rf "$tmp"
fi

# 8. 带字幕的 mkv（验证 -c:s mov_text / copy）
if [ ! -s media/with_subtitle.mkv ]; then
  echo "  [gen ] with_subtitle.mkv"
  printf '1\n00:00:00,000 --> 00:00:02,000\nhello\n\n2\n00:00:02,000 --> 00:00:04,000\nworld\n\n' > media/sub.srt
  "$FF" $L -i media/stereo48_av.mp4 -i media/sub.srt -map 0:v -map 0:a -map 1:s -c:v copy -c:a copy -c:s srt media/with_subtitle.mkv
fi

# 9. 奇数宽高的视频（验证偶数化）
gen odd_321x241.mkv \
  -loop 1 -i media/photo_2000x1500.png -t 2 -r 10 \
  -vf "format=rgb24,crop=321:241:10:10,format=yuv444p" -c:v ffv1

# 10. 带时间码数据流的 mp4（验证 -dn）
if [ ! -s media/with_timecode.mp4 ]; then
  echo "  [gen ] with_timecode.mp4"
  "$FF" $L -i media/stereo48_av.mp4 -map 0 -c copy -timecode 00:00:00:00 media/with_timecode.mp4
fi

echo "素材就绪："
ls -l media/ | awk 'NR>1 {printf "  %-28s %8s bytes\n", $9, $5}'
