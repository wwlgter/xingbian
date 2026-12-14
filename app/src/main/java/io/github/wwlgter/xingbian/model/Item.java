package io.github.wwlgter.xingbian.model;

import java.io.File;

/** 一个待处理的文件项：来自自建浏览器（磁盘路径）或系统选择器（SAF uri）。 */
public final class Item {

    public final String name;
    public final File file;        // 磁盘文件，优先
    public final android.net.Uri uri; // SAF 文档，file 为 null 时用
    public final long size;
    public final long lastModified;
    public final boolean isDir;

    /** 探测到的媒体信息，懒加载，null 表示还没探测。 */
    public volatile MediaMeta meta;
    public volatile boolean metaFailed;

    private Item(String name, File file, android.net.Uri uri, long size, long mtime, boolean isDir) {
        this.name = name;
        this.file = file;
        this.uri = uri;
        this.size = size;
        this.lastModified = mtime;
        this.isDir = isDir;
    }

    public static Item ofFile(File f) {
        return new Item(f.getName(), f, null, f.length(), f.lastModified(), f.isDirectory());
    }

    public static Item ofUri(android.net.Uri u, String name, long size, long mtime) {
        return new Item(name, null, u, size, mtime, false);
    }

    /** 从 SAF 文档建 Item：查不到显示名就退回路径末段。 */
    public static Item fromUri(android.content.Context ctx, android.net.Uri u) {
        String name = null;
        long size = 0, mtime = 0;
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(u, new String[]{
                    android.provider.OpenableColumns.DISPLAY_NAME,
                    android.provider.OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1)) size = c.getLong(1);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        if (name == null || name.isEmpty()) {
            String p = u.getLastPathSegment();
            name = p == null ? "file" : p.substring(p.lastIndexOf('/') + 1);
        }
        return new Item(name, null, u, size, mtime, false);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Item)) return false;
        Item other = (Item) o;
        if (uri != null && other.uri != null) return uri.equals(other.uri);
        if (file != null && other.file != null) return file.getAbsolutePath().equals(other.file.getAbsolutePath());
        return name.equals(other.name);
    }

    @Override
    public int hashCode() {
        return uri != null ? uri.hashCode() : (file != null ? file.getAbsolutePath().hashCode() : name.hashCode());
    }

    public String path() {
        return file != null ? file.getAbsolutePath() : (uri != null ? uri.toString() : "");
    }

    public String ext() {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot + 1).toLowerCase(java.util.Locale.US) : "";
    }

    public String baseName() {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    public Kind kind() {
        return Kind.of(ext());
    }

    public boolean exists() {
        return file == null || file.exists();
    }

    public enum Kind { VIDEO, AUDIO, IMAGE, OTHER;

        public static Kind of(String ext) {
            switch (ext) {
                case "mp4": case "mkv": case "mov": case "avi": case "webm":
                case "m4v": case "3gp": case "ts": case "mts": case "m2ts":
                case "flv": case "wmv": case "rmvb": case "rm": case "vob":
                case "mpg": case "mpeg": case "asf": case "ogv": case "f4v":
                    return VIDEO;
                case "mp3": case "m4a": case "aac": case "flac": case "wav":
                case "ogg": case "opus": case "wma": case "amr": case "ape":
                case "alac": case "aiff": case "aif": case "mid": case "midi":
                case "mp2": case "ac3": case "dts": case "mka": case "caf":
                    return AUDIO;
                case "jpg": case "jpeg": case "png": case "webp": case "bmp":
                case "gif": case "heic": case "heif": case "tif": case "tiff":
                case "dng": case "cr2": case "nef": case "arw": case "avif":
                    return IMAGE;
                default:
                    return OTHER;
            }
        }
    }
}
