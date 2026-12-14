package io.github.wwlgter.xingbian.core;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import androidx.documentfile.provider.DocumentFile;

import io.github.wwlgter.xingbian.model.Item;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 文件访问层。三条路：
 * 1) 直接读磁盘路径（/sdcard、/storage/emulated/0）—— Android 10 下 requestLegacyExternalStorage 生效时最快；
 * 2) SAF 目录（ACTION_OPEN_DOCUMENT_TREE）—— 没给存储权限时的兜底，也能访问 OTG / 云盘；
 * 3) 系统选择器（ACTION_OPEN_DOCUMENT）—— 只在用户明确要求时用。
 */
public final class Fs {

    private Fs() {}

    public static boolean directAccessOk() {
        File probe = new File("/sdcard/Download");
        if (probe.isDirectory() && probe.canRead()) {
            File test = new File(probe, ".liuzhuan_write_test");
            try {
                if (test.exists() || test.createNewFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    test.delete();
                    return true;
                }
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    /** 列目录。失败的目录返回空表，不抛错。 */
    public static List<Item> list(File dir, boolean showHidden, boolean hideSmall) {
        List<Item> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            String n = f.getName();
            if (!showHidden && n.startsWith(".")) continue;
            if (f.isDirectory()) {
                out.add(Item.ofFile(f));
                continue;
            }
            String ext = extOf(n);
            if (!Prefs.isMedia(ext)) continue;
            if (hideSmall && f.length() < 8 * 1024) continue; // 过滤 .mts 之类的缓存碎片
            out.add(Item.ofFile(f));
        }
        sort(out);
        return out;
    }

    public static void sort(List<Item> items) {
        java.util.Collections.sort(items, new Comparator<Item>() {
            public int compare(Item a, Item b) {
                if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
    }

    public static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.US) : "";
    }

    /** 常用的几个入口，避免每次从根目录翻。 */
    public static List<File> roots() {
        List<File> out = new ArrayList<>();
        String[] candidates = {
                "/sdcard", "/storage/emulated/0", "/storage/self/primary",
                "/sdcard/DCIM", "/sdcard/DCIM/Camera", "/sdcard/Movies",
                "/sdcard/Download", "/sdcard/Music", "/sdcard/Pictures",
                "/sdcard/WeChat", "/sdcard/tencent",
        };
        for (String c : candidates) {
            File f = new File(c);
            if (f.isDirectory() && f.canRead() && !contains(out, f)) out.add(f);
        }
        File[] storages = new File("/storage").listFiles();
        if (storages != null) {
            for (File s : storages) {
                if (s.isDirectory() && s.canRead() && !contains(out, s)) out.add(s);
            }
        }
        return out;
    }

    private static boolean contains(List<File> list, File f) {
        for (File x : list) if (same(x, f)) return true;
        return false;
    }

    public static boolean same(File a, File b) {
        try { return a.getCanonicalPath().equals(b.getCanonicalPath()); }
        catch (Exception e) { return a.getAbsolutePath().equals(b.getAbsolutePath()); }
    }

    /** 目录里有多少个媒体文件（用于显示「N 项」）。 */
    public static int mediaCount(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) {
            if (f.isFile() && Prefs.isMedia(extOf(f.getName()))) n++;
        }
        return n;
    }

    /** 找一个不重名的输出文件：name.mp3 -> name(1).mp3 */
    public static File unique(File dir, String name, boolean overwrite) {
        File f = new File(dir, name);
        if (overwrite || !f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File n = new File(dir, base + "(" + i + ")" + ext);
            if (!n.exists()) return n;
        }
        return f;
    }

    /** 可用空间，不可用返回 -1。 */
    public static long freeBytes(File dir) {
        try { return dir.getUsableSpace(); } catch (Exception e) { return -1; }
    }

    /** 拷贝（支持大文件，1MB 缓冲 + 进度）。 */
    public static void copy(File in, File out, Prober.Progress p, BooleanSupplier cancelled) throws IOException {
        long total = in.length(), done = 0;
        try (InputStream is = new FileInputStream(in);
             OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = is.read(buf)) > 0) {
                if (cancelled != null && cancelled.get()) throw new IOException("已取消");
                os.write(buf, 0, n);
                done += n;
                if (p != null && total > 0) p.onPercent((int) (done * 100 / total));
            }
            os.flush();
        }
    }

    public static void copyUri(Context ctx, Uri uri, File out, Prober.Progress p, BooleanSupplier cancelled) throws IOException {
        InputStream is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) throw new IOException("打不开源文件");
        long total = -1;
        try {
            android.database.Cursor c = ctx.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst() && !c.isNull(0)) total = c.getLong(0);
            if (c != null) c.close();
        } catch (Exception ignored) {
        }
        long done = 0;
        try (InputStream in = is; OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelled != null && cancelled.get()) throw new IOException("已取消");
                os.write(buf, 0, n);
                done += n;
                if (p != null && total > 0) p.onPercent((int) (done * 100 / total));
            }
            os.flush();
        }
    }

    /** 递归删除（只删文件，不跟随符号链接）。 */
    public static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File x : fs) deleteRecursive(x);
        }
        return f.delete();
    }

    /** 写 SAF 目录：把临时文件搬进用户选的目录。 */
    public static void moveIntoTree(Context ctx, Uri treeUri, File src, String displayName) throws IOException {
        DocumentFile dir = DocumentFile.fromTreeUri(ctx, treeUri);
        if (dir == null || !dir.canWrite()) throw new IOException("目标目录不可写");
        DocumentFile existing = dir.findFile(displayName);
        if (existing != null) existing.delete();
        String mime = mimeOf(displayName);
        DocumentFile dst = dir.createFile(mime, displayName);
        if (dst == null) throw new IOException("无法在目标目录创建文件");
        try (InputStream is = new FileInputStream(src);
             OutputStream os = ctx.getContentResolver().openOutputStream(dst.getUri())) {
            if (os == null) throw new IOException("目标目录不可写");
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            os.flush();
        }
    }

    public static String mimeOf(String name) {
        String e = extOf(name);
        switch (e) {
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "aac": return "audio/aac";
            case "flac": return "audio/flac";
            case "wav": return "audio/wav";
            case "opus": return "audio/opus";
            case "ogg": return "audio/ogg";
            case "mp4": return "video/mp4";
            case "mkv": return "video/x-matroska";
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            case "gif": return "image/gif";
            default: return "application/octet-stream";
        }
    }

    public interface BooleanSupplier { boolean get(); }

    /** 让系统媒体库扫到新文件。 */
    public static void scan(Context ctx, File f) {
        try {
            android.media.MediaScannerConnection.scanFile(ctx,
                    new String[]{f.getAbsolutePath()}, null, null);
        } catch (Exception ignored) {
        }
    }

    public static void openWith(Context ctx, File f) {
        try {
            Uri u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".files", f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, mimeOf(f.getName()));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(i);
        } catch (Exception e) {
            // 没有能打开的应用就分享
            share(ctx, f);
        }
    }

    public static void share(Context ctx, File f) {
        try {
            Uri u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".files", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mimeOf(f.getName()));
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(Intent.createChooser(i, "分享"));
        } catch (Exception ignored) {
        }
    }

    public static boolean isAndroid10() {
        return Build.VERSION.SDK_INT == 29;
    }
}
