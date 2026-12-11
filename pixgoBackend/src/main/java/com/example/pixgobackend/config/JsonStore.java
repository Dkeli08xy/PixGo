package com.example.pixgobackend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * JSON 文件存储：所有数据都存在 {@code <data>/store/*.json}，不依赖数据库。
 * 写入走「临时文件 + 原子移动」，断电时最坏留下一个 .tmp，不会写坏原文件。
 */
@Component
public class JsonStore {

    private static final Logger log = LoggerFactory.getLogger(JsonStore.class);

    private final Path dir;
    private final ObjectMapper json;
    private volatile String lastError;

    public JsonStore(AppPaths paths, ObjectMapper json) {
        this.dir = paths.storeDir();
        this.json = json;
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            lastError = e.getMessage();
            log.error("创建存储目录失败：{}", dir, e);
        }
    }

    public Path dir() {
        return dir;
    }

    public String lastError() {
        return lastError;
    }

    /** 存储是否可用：目录能建、能写。 */
    public boolean ping() {
        Path probe = dir.resolve(".probe");
        try {
            Files.createDirectories(dir);
            Files.writeString(probe, "ok", StandardCharsets.UTF_8);
            Files.deleteIfExists(probe);
            lastError = null;
            return true;
        } catch (Exception e) {
            lastError = e.getMessage();
            log.warn("存储目录不可写：{}（{}）", dir, e.getMessage());
            return false;
        }
    }

    /** 读一个 JSON 文件；文件不存在或解析失败都返回 null（失败原因记在 lastError）。 */
    public <T> T read(String name, Class<T> type) {
        Path f = dir.resolve(name);
        if (!Files.isRegularFile(f)) {
            return null;
        }
        try {
            return json.readValue(Files.readString(f, StandardCharsets.UTF_8), type);
        } catch (Exception e) {
            lastError = name + " 解析失败：" + e.getMessage();
            log.warn("读取 {} 失败：{}", f, e.getMessage());
            return null;
        }
    }

    public void write(String name, Object value) {
        Path f = dir.resolve(name);
        Path tmp = dir.resolve(name + ".tmp");
        try {
            Files.createDirectories(dir);
            Files.writeString(tmp, json.writeValueAsString(value), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            lastError = name + " 写入失败：" + e.getMessage();
            log.error("写入 {} 失败", f, e);
        }
    }
}
