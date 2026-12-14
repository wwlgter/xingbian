#!/usr/bin/env node
// 用真实 ffmpeg 逐条验证引擎生成的参数：编译引擎 → 跑命令 → ffprobe 检查产物。
// 用法：node run.js
import { execFileSync, spawnSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.join(HERE, '..')
const OUT = path.join(HERE, 'out')
const MEDIA = path.join(HERE, 'media')
fs.mkdirSync(OUT, { recursive: true })

// ---- 编译引擎 ----
const classes = path.join(HERE, 'classes')
fs.rmSync(classes, { recursive: true, force: true })
fs.mkdirSync(classes, { recursive: true })
const engineSrc = path.join(ROOT, 'app/src/com/dsh/convert/engine')
const files = ['Spec.java', 'FfmpegArgs.java', 'Presets.java']
  .map((f) => path.join(engineSrc, f))
execFileSync('javac', ['-proc:none', '-nowarn', '-source', '8', '-target', '8', '-encoding', 'UTF-8',
  '-d', classes, ...files], { stdio: 'inherit' })

// ---- 生成 Java 驱动：读 JSON 配置，逐条 build + 打印参数 ----
const harness = `
import com.dsh.convert.engine.*;
import java.nio.file.*;
import java.util.*;

public class Harness {
    public static void main(String[] args) throws Exception {
        // 每个用例：id, 源文件, 输出名, 预设id 或 "spec", 额外参数
        List<String> lines = Files.readAllLines(Paths.get(args[0]));
        List<Presets.Preset> presets = Presets.all();
        for (String line : lines) {
            if (line.trim().isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\\\t");
            String id = p[0], in = p[1], out = p[2], presetId = p[3];
            Spec s = null;
            for (Presets.Preset pr : presets) if (pr.id.equals(presetId)) { s = Spec.audio(in, out); pr.apply(s); }
            if (s == null) {
                s = presetId.equals("video") ? Spec.video(in, out)
                  : presetId.equals("image") ? Spec.image(in, out)
                  : presetId.equals("remux") ? Spec.remux(in, out)
                  : Spec.audio(in, out);
            }
            s.input = in; s.output = out;
            for (int i = 4; i < p.length; i++) {
                String[] kv = p[i].split("=", 2);
                apply(s, kv[0], kv[1]);
            }
            System.out.println("@@CASE\\t" + id);
            try {
                String[] a = FfmpegArgs.build(s);
                System.out.println("@@ARGS\\t" + String.join("\\u0001", a));
            } catch (Exception e) {
                System.out.println("@@REJECT\\t" + e.getMessage());
            }
        }
    }

    static void apply(Spec s, String k, String v) {
        switch (k) {
            case "codec": s.audioCodec = v; break;
            case "br": s.bitrateKbps = Integer.parseInt(v); break;
            case "vbr": s.vbrQuality = Integer.parseInt(v); break;
            case "sr": s.sampleRate = Integer.parseInt(v); break;
            case "ch": s.channels = Integer.parseInt(v); break;
            case "loud": s.loudnorm = v.equals("1"); break;
            case "lufs": s.targetLufs = Integer.parseInt(v); break;
            case "denoise": s.denoise = v.equals("1"); break;
            case "nr": s.denoiseStrength = Integer.parseInt(v); break;
            case "bass": s.bassDb = Integer.parseInt(v); break;
            case "treble": s.trebleDb = Integer.parseInt(v); break;
            case "surround": s.surround = Integer.parseInt(v); break;
            case "gain": s.gainDb = Double.parseDouble(v); break;
            case "tempo": s.tempo = Double.parseDouble(v); break;
            case "fadein": s.fadeIn = Double.parseDouble(v); break;
            case "fadeout": s.fadeOut = Double.parseDouble(v); break;
            case "dur": s.duration = Double.parseDouble(v); break;
            case "trimEnd": s.trimEnd = Double.parseDouble(v); break;
            case "vcodec": s.videoCodec = v; break;
            case "crf": s.crf = Integer.parseInt(v); break;
            case "scale": s.scaleHeight = Integer.parseInt(v); break;
            case "fps": s.fps = Integer.parseInt(v); break;
            case "icodec": s.imageCodec = v; break;
            case "q": s.quality = Integer.parseInt(v); break;
            case "maxside": s.maxSide = Integer.parseInt(v); break;
            case "faststart": s.faststart = v.equals("1"); break;
            case "strip": s.stripMetadata = v.equals("1"); break;
            default: throw new IllegalArgumentException("未知参数 " + k);
        }
    }
}
`
fs.writeFileSync(path.join(HERE, 'Harness.java'), harness)
execFileSync('javac', ['-proc:none', '-nowarn', '-encoding', 'UTF-8', '-cp', classes,
  '-d', classes, path.join(HERE, 'Harness.java')], { stdio: 'inherit' })

// ---- 用例表 ----
const S = (f) => path.join(MEDIA, f)
const O = (f) => path.join(OUT, f)
const cases = [
  // id, 源, 输出, 预设/模式, 额外参数..., 期望
  { id: 'asmr-voice', in: S('stereo48k.mp4'), out: O('asmr-voice.mp3'), preset: 'asmr-voice',
    want: { codec: 'mp3', channels: 1, sampleRate: 48000 } },
  { id: 'asmr-stereo', in: S('stereo48k.mp4'), out: O('asmr-stereo.mp3'), preset: 'asmr-stereo',
    want: { codec: 'mp3', channels: 2, sampleRate: 48000 } },
  { id: 'music-hifi', in: S('stereo48k.mp4'), out: O('music.mp3'), preset: 'music-hifi',
    want: { codec: 'mp3', channels: 2 } },
  { id: 'podcast', in: S('mono44k.mp4'), out: O('podcast.mp3'), preset: 'podcast',
    want: { codec: 'mp3', channels: 1, sampleRate: 44100 } },
  { id: 'audiobook', in: S('audio.m4a'), out: O('audiobook.mp3'), preset: 'audiobook',
    want: { codec: 'mp3', channels: 1 } },
  { id: 'lossless-flac', in: S('stereo48k.mp4'), out: O('lossless.flac'), preset: 'lossless-flac',
    want: { codec: 'flac' } },
  { id: 'lossless-wav', in: S('stereo48k.mp4'), out: O('lossless.wav'), preset: 'lossless-wav',
    want: { codec: 'pcm_s16le' } },
  { id: 'voice-m4a', in: S('stereo48k.mp4'), out: O('voice.m4a'), preset: 'voice-m4a',
    want: { codec: 'aac', channels: 2 } },
  { id: 'ringtone', in: S('stereo48k.mp4'), out: O('ringtone.mp3'), preset: 'ringtone', extra: ['dur=6'],
    want: { codec: 'mp3' } },
  { id: 'surround6-to-stereo', in: S('surround6ch.flac'), out: O('s6.mp3'), preset: 'spec',
    extra: ['codec=libmp3lame', 'br=192', 'ch=2'], want: { codec: 'mp3', channels: 2 } },
  { id: 'opus-48k', in: S('stereo48k.mp4'), out: O('opus48.opus'), preset: 'spec',
    extra: ['codec=libopus', 'br=128', 'sr=48000'], want: { codec: 'opus', sampleRate: 48000 } },
  { id: 'vbr-v2', in: S('stereo48k.mp4'), out: O('vbr.mp3'), preset: 'spec',
    extra: ['codec=libmp3lame', 'vbr=2'], want: { codec: 'mp3' } },
  { id: 'all-effects', in: S('stereo48k.mp4'), out: O('fx.mp3'), preset: 'spec',
    extra: ['codec=libmp3lame', 'br=192', 'denoise=1', 'nr=20', 'loud=1', 'lufs=-16',
      'bass=4', 'treble=3', 'surround=2', 'gain=2', 'tempo=1.2', 'fadein=1', 'fadeout=1', 'dur=6'],
    want: { codec: 'mp3' } },
  { id: 'tempo-slow', in: S('stereo48k.mp4'), out: O('slow.mp3'), preset: 'spec',
    extra: ['codec=libmp3lame', 'br=128', 'tempo=0.6'], want: { codec: 'mp3' } },
  { id: 'video-copy', in: S('stereo48k.mp4'), out: O('vcopy.mp4'), preset: 'video-copy',
    want: { codec: 'h264' } },
  { id: 'video-720p', in: S('stereo48k.mp4'), out: O('v720.mp4'), preset: 'video-720p',
    want: { codec: 'h264', height: 720 } },
  { id: 'video-1080p', in: S('stereo48k.mp4'), out: O('v1080.mp4'), preset: 'video-1080p',
    want: { codec: 'h264', height: 1080 } },
  { id: 'image-jpg', in: S('big.png'), out: O('img.jpg'), preset: 'image-jpg', want: { codec: 'mjpeg' } },
  { id: 'image-webp', in: S('big.png'), out: O('img.webp'), preset: 'image-webp', want: { codec: 'webp' } },
  { id: 'image-png', in: S('plain.jpg'), out: O('img.png'), preset: 'image-png', want: { codec: 'png' } },
  { id: 'image-maxside', in: S('big.png'), out: O('img-small.jpg'), preset: 'image',
    extra: ['icodec=mjpeg', 'q=90', 'maxside=1000'], want: { codec: 'mjpeg', maxSide: 1000 } },
  // 错误路径
  { id: 'err-opus-44k', in: S('stereo48k.mp4'), out: O('x.opus'), preset: 'spec',
    extra: ['codec=libopus', 'sr=44100'], expectReject: true },
  { id: 'err-tempo', in: S('stereo48k.mp4'), out: O('x.mp3'), preset: 'spec',
    extra: ['codec=libmp3lame', 'tempo=3'], expectReject: true },
]

const cfg = cases.map((c) => [c.id, c.in, c.out, c.preset, ...(c.extra || [])].join('\t')).join('\n')
fs.writeFileSync(path.join(HERE, 'cases.tsv'), cfg)

const h = spawnSync('java', ['-cp', classes, 'Harness', path.join(HERE, 'cases.tsv')],
  { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
if (h.status !== 0) { console.error(h.stderr); process.exit(1) }

const built = new Map()
let cur = null
for (const line of h.stdout.split('\n')) {
  if (line.startsWith('@@CASE\t')) { cur = { id: line.slice(7) }; built.set(cur.id, cur) }
  else if (line.startsWith('@@ARGS\t')) cur.args = line.slice(7).split('\u0001')
  else if (line.startsWith('@@REJECT\t')) cur.reject = line.slice(9)
}

// ---- 逐条真跑 ----
let pass = 0, fail = 0
const failures = []

const probe = (file) => {
  const r = spawnSync('ffprobe', ['-v', 'error', '-show_format', '-show_streams', '-of', 'json', file],
    { encoding: 'utf8' })
  if (r.status !== 0) return null
  return JSON.parse(r.stdout)
}

for (const c of cases) {
  const b = built.get(c.id)
  if (c.expectReject) {
    if (b && b.reject) { console.log(`PASS ${c.id}（按预期拒绝：${b.reject}）`); pass++ }
    else { console.log(`FAIL ${c.id}：应该拒绝却生成了参数`); fail++; failures.push(c.id) }
    continue
  }
  if (!b || !b.args) {
    console.log(`FAIL ${c.id}：引擎没生成参数 ${b?.reject || ''}`)
    fail++; failures.push(c.id); continue
  }
  // 拒绝用例之外的输出要先删，避免旧文件骗人
  try { fs.unlinkSync(c.out) } catch {}
  const r = spawnSync('ffmpeg', b.args, { encoding: 'utf8' })
  if (r.status !== 0) {
    console.log(`FAIL ${c.id}：ffmpeg 退出码 ${r.status}`)
    console.log('     ' + (r.stderr || '').split('\n').filter((l) => /error|Error|Invalid|No such/i.test(l)).slice(-2).join('\n     '))
    fail++; failures.push(c.id); continue
  }
  if (!fs.existsSync(c.out) || fs.statSync(c.out).size < 512) {
    console.log(`FAIL ${c.id}：产物不存在或过小`)
    fail++; failures.push(c.id); continue
  }
  // 完整解码校验
  const dec = spawnSync('ffmpeg', ['-v', 'error', '-i', c.out, '-f', 'null', '-'], { encoding: 'utf8' })
  if (dec.status !== 0 || (dec.stderr || '').trim()) {
    console.log(`FAIL ${c.id}：解码有错 ${(dec.stderr || '').slice(0, 120)}`)
    fail++; failures.push(c.id); continue
  }
  const info = probe(c.out)
  if (!info) { console.log(`FAIL ${c.id}：ffprobe 读不出`); fail++; failures.push(c.id); continue }

  const v = (info.streams || []).find((s) => s.codec_type === 'video')
  const a = (info.streams || []).find((s) => s.codec_type === 'audio')
  const primary = c.want.codec === 'h264' || c.want.codec === 'mjpeg' || c.want.codec === 'png' || c.want.codec === 'webp' ? v : a
  const problems = []
  if (c.want.codec && primary && primary.codec_name !== c.want.codec) {
    problems.push(`编码 ${primary.codec_name} ≠ ${c.want.codec}`)
  }
  if (c.want.channels && a && Number(a.channels) !== c.want.channels) {
    problems.push(`声道 ${a.channels} ≠ ${c.want.channels}`)
  }
  if (c.want.sampleRate && a && Number(a.sample_rate) !== c.want.sampleRate) {
    problems.push(`采样率 ${a.sample_rate} ≠ ${c.want.sampleRate}`)
  }
  if (c.want.height && v && Number(v.height) !== c.want.height) {
    problems.push(`高度 ${v.height} ≠ ${c.want.height}`)
  }
  if (c.want.maxSide && v) {
    const big = Math.max(Number(v.width), Number(v.height))
    if (big > c.want.maxSide) problems.push(`长边 ${big} > ${c.want.maxSide}`)
  }
  if (problems.length) {
    console.log(`FAIL ${c.id}：${problems.join('；')}`)
    fail++; failures.push(c.id); continue
  }
  const size = (fs.statSync(c.out).size / 1024).toFixed(0)
  console.log(`PASS ${c.id}  (${size} KB)`)
  pass++
}

// 没有音轨的输入
const noAudio = path.join(MEDIA, 'noaudio.mp4')
spawnSync('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-y', '-f', 'lavfi',
  '-i', 'color=c=blue:s=320x180:d=2', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', noAudio])
{
  const b = built.get('asmr-voice')
  const args = [...b.args]
  const i = args.indexOf('-i')
  args[i + 1] = noAudio
  const outIdx = args.length - 1
  args[outIdx] = path.join(OUT, 'noaudio.mp3')
  try { fs.unlinkSync(args[outIdx]) } catch {}
  const r = spawnSync('ffmpeg', args, { encoding: 'utf8' })
  const produced = fs.existsSync(args[outIdx]) && fs.statSync(args[outIdx]).size > 512
  if (r.status !== 0 && !produced) { console.log('PASS err-no-audio（按预期失败）'); pass++ }
  else { console.log('FAIL err-no-audio：应该失败却成功了'); fail++; failures.push('err-no-audio') }
}

// 输入不存在
{
  const b = built.get('asmr-voice')
  const args = [...b.args]
  args[args.indexOf('-i') + 1] = '/nonexistent/zzz.mp4'
  const r = spawnSync('ffmpeg', args, { encoding: 'utf8' })
  if (r.status !== 0) { console.log('PASS err-missing-input（按预期失败）'); pass++ }
  else { console.log('FAIL err-missing-input：应该失败'); fail++; failures.push('err-missing-input') }
}

console.log(`\n${pass} 通过 / ${fail} 失败（共 ${pass + fail} 条）`)
if (failures.length) console.log('失败用例：' + failures.join(', '))
process.exit(fail === 0 ? 0 : 1)
