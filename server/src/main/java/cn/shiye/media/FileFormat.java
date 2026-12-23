package cn.shiye.media;

import cn.shiye.http.Problem;
import java.nio.charset.StandardCharsets;
import java.util.*;

enum FileFormat {
    PDF("pdf","application/pdf","pdf"),
    JPG("photo","image/jpeg","jpg","jpeg"),
    PNG("photo","image/png","png"),
    WEBP("photo","image/webp","webp"),
    MP4("video","video/mp4","mp4"),
    WEBM("video","video/webm","webm");

    final String kind;
    final String mime;
    final Set<String> extensions;

    FileFormat(String kind, String mime, String... extensions) {
        this.kind = kind;
        this.mime = mime;
        this.extensions = Set.of(extensions);
    }

    static FileFormat of(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 1 || name.contains("/") || name.contains("\\") || name.chars().anyMatch(Character::isISOControl))
            throw Problem.invalid("文件名无效");
        String extension = name.substring(dot+1).toLowerCase(Locale.ROOT);
        for (FileFormat f : values()) if (f.extensions.contains(extension)) return f;
        throw Problem.invalid("请上传 PDF、JPEG、PNG、WebP、MP4 或 WebM");
    }

    void checkHeader(byte[] data) {
        String head = new String(data, 0, Math.min(16, data.length), StandardCharsets.ISO_8859_1);
        boolean match = switch (this) {
            case PDF -> head.startsWith("%PDF-");
            case PNG -> head.startsWith("\211PNG\r\n\032\n");
            case JPG -> head.startsWith("\377\330\377");
            case WEBP -> head.startsWith("RIFF") && head.startsWith("WEBP",8);
            case MP4 -> head.startsWith("ftyp",4);
            case WEBM -> head.startsWith("\032\105\337\243");
        };
        if (!match) throw Problem.invalid("文件内容与扩展名不匹配");
    }
}
