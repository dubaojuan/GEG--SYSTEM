package com.geg.gastrodia.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * 图片存储工具：负责保存上传文件、生成掩码叠加图。
 */
public final class ImageStorage {

    private ImageStorage() {}

    public static void ensureDirs(Path uploadPath) {
        try {
            Files.createDirectories(uploadPath);
            Files.createDirectories(uploadPath.resolve("masks"));
        } catch (IOException e) {
            System.err.println("[存储] 创建目录失败: " + e.getMessage());
        }
    }

    /**
     * 保存上传文件，返回相对 uploads 的路径，如 "20261117/a1b2c3.jpg"。
     */
    public static String save(Path uploadPath, String originalFilename, byte[] bytes) throws IOException {
        String ext = extensionOf(originalFilename);
        String sub = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
        String name = UUID.randomUUID().toString().replace("-", "") + ext;
        Path dir = uploadPath.resolve(sub);
        Files.createDirectories(dir);
        Path target = dir.resolve(name);
        Files.write(target, bytes);
        return sub + "/" + name;
    }

    public static Path resolve(Path uploadPath, String relative) {
        return uploadPath.resolve(relative).normalize();
    }

    public static String extensionOf(String filename) {
        if (filename == null) return ".bin";
        int dot = filename.lastIndexOf('.');
        if (dot < 0) return ".bin";
        String ext = filename.substring(dot).toLowerCase();
        return ext.matches("\\.[a-z0-9]{1,6}") ? ext : ".bin";
    }

    /** 供掩码文件命名 */
    public static String newMaskName(String suffix) {
        return UUID.randomUUID().toString().replace("-", "") + "_" + suffix + ".png";
    }
}
