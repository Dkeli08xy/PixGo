package com.example.pixgobackend.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 目录约定：程序目录（exe 同级）放 downloads/、update.properties，
 * 数据目录 data/ 放 JSON 存储、缓存和日志。整个 PixGo 文件夹可以直接拷走。
 */
@Component
public class AppPaths {

    private static final Logger log = LoggerFactory.getLogger(AppPaths.class);

    private final Path rootDir;
    private final Path dataDir;
    private final Path imgCacheDir;
    private final Path gifCacheDir;
    private final Path tmpDir;
    private final Path downloadDir;
    private final Path storeDir;

    public AppPaths(@Value("${pixgo.data-dir:}") String dir) {
        this.rootDir = resolveAppRoot(dir);
        this.dataDir = resolveDataDir(dir);
        this.imgCacheDir = dataDir.resolve("cache").resolve("img");
        this.gifCacheDir = dataDir.resolve("cache").resolve("gif");
        this.tmpDir = dataDir.resolve("tmp");
        this.downloadDir = rootDir.resolve("downloads");
        this.storeDir = dataDir.resolve("store");
    }

    /** 显式配置优先；否则用 exe 同级的 data 目录，再退回到工作目录下的 data。 */
    public static Path resolveDataDir(String configured) {
        if (configured != null && !configured.isBlank()) {
            return Paths.get(configured.trim()).toAbsolutePath().normalize();
        }
        return resolveAppRoot(configured).resolve("data");
    }

    /** 程序目录：打包后是 exe 所在目录；开发时是工作目录。 */
    public static Path resolveAppRoot(String configured) {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) {
            Path base = Paths.get(appPath).toAbsolutePath().normalize().getParent();
            if (base != null) {
                return base;
            }
        }
        if (configured != null && !configured.isBlank()) {
            Path parent = Paths.get(configured.trim()).toAbsolutePath().normalize().getParent();
            if (parent != null) {
                return parent;
            }
        }
        return Paths.get(".").toAbsolutePath().normalize();
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(imgCacheDir);
            Files.createDirectories(gifCacheDir);
            Files.createDirectories(tmpDir);
            Files.createDirectories(downloadDir);
            Files.createDirectories(storeDir);
            log.info("程序目录：{}，数据目录：{}，下载目录：{}", rootDir, dataDir, downloadDir);
        } catch (IOException e) {
            log.error("创建目录失败：{} / {}", dataDir, downloadDir, e);
        }
    }

    /** 程序目录（exe 同级）：downloads/ 和 update.properties 都在这。 */
    public Path rootDir() {
        return rootDir;
    }

    public Path dataDir() {
        return dataDir;
    }

    public Path imgCacheDir() {
        return imgCacheDir;
    }

    public Path gifCacheDir() {
        return gifCacheDir;
    }

    public Path tmpDir() {
        return tmpDir;
    }

    /** 「拉取并下载」的落盘目录：PixGo/downloads/&lt;批次&gt;-&lt;标签&gt;/。 */
    public Path downloadDir() {
        return downloadDir;
    }

    /** JSON 存储目录：data/store。 */
    public Path storeDir() {
        return storeDir;
    }
}
