
import io.github.wwlgter.xingbian.engine.*;
import java.nio.file.*;
import java.util.*;

public class Harness {
    public static void main(String[] args) throws Exception {
        // 每个用例：id, 源文件, 输出名, 预设id 或 "spec", 额外参数
        List<String> lines = Files.readAllLines(Paths.get(args[0]));
        List<Presets.Preset> presets = Presets.all();
        for (String line : lines) {
            if (line.trim().isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\t");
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
            System.out.println("@@CASE\t" + id);
            try {
                String[] a = FfmpegArgs.build(s);
                System.out.println("@@ARGS\t" + String.join("\u0001", a));
            } catch (Exception e) {
                System.out.println("@@REJECT\t" + e.getMessage());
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
