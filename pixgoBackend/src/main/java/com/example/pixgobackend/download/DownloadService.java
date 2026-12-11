package com.example.pixgobackend.download;

import com.example.pixgobackend.common.BizException;
import com.example.pixgobackend.config.AppPaths;
import com.example.pixgobackend.net.ImageService;
import com.example.pixgobackend.pixiv.UgoiraService;
import com.example.pixgobackend.setting.SettingsService;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * 「拉取并下载」：把图片真正落到本机磁盘（PixGo/downloads/&lt;批次&gt;-&lt;标签&gt;/），
 * 顺带写一份 manifest.json 说明这批次都下了什么。不再打包 zip：
 * 直接在资源管理器里打开这个文件夹即可拷走，手机端用「单张下载」。
 * 图片本身走 {@link ImageService}（和 /api/img 共用落盘缓存，所以刚看过的大多秒下）。
 */
@Service
public class DownloadService {

    private static final Logger log = LoggerFactory.getLogger(DownloadService.class);
    private static final int MAX_ITEMS = 50;
    private static final int THREADS = 4;
    private static final long ITEM_TIMEOUT_SECONDS = 150;
    private static final DateTimeFormatter BATCH_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final ImageService images;
    private final UgoiraService ugoira;
    private final SettingsService settings;
    private final AppPaths paths;
    private final ObjectMapper json;
    private final ExecutorService pool = Executors.newFixedThreadPool(THREADS, r -> {
        Thread t = new Thread(r, "pixgo-download");
        t.setDaemon(true);
        return t;
    });

    public DownloadService(ImageService images, UgoiraService ugoira, SettingsService settings,
                           AppPaths paths, ObjectMapper json) {
        this.images = images;
        this.ugoira = ugoira;
        this.settings = settings;
        this.paths = paths;
        this.json = json;
    }

    public Map<String, Object> run(DownloadRequest req) {
        long t0 = System.currentTimeMillis();
        if (req == null || req.items == null || req.items.isEmpty()) {
            throw new BizException("没有要下载的图");
        }
        // 同一次请求里同一张图可能重复（多标签命中同作品），去重后再下
        Map<String, DownloadItem> uniq = new LinkedHashMap<>();
        for (DownloadItem it : req.items) {
            if (it == null || it.pid == null || it.pid.isBlank()) {
                continue;
            }
            if (!it.ugoira && (it.imageUrl == null || it.imageUrl.isBlank())) {
                continue;
            }
            uniq.putIfAbsent(it.pid + "#" + Math.max(0, it.page), it);
        }
        List<DownloadItem> items = new ArrayList<>(uniq.values());
        if (items.isEmpty()) {
            throw new BizException("下载清单里没有有效的作品（缺 pid 或原图地址）");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BizException("一次最多下载 " + MAX_ITEMS + " 张，本次 " + items.size() + " 张");
        }

        String label = safeLabel(req.label);
        String batch = LocalDateTime.now().format(BATCH_FMT) + "-" + label;
        Path dir;
        try {
            dir = Files.createDirectories(paths.downloadDir().resolve(batch));
        } catch (IOException e) {
            throw new BizException("创建下载目录失败：" + e.getMessage());
        }

        List<Future<Map<String, Object>>> futures = new ArrayList<>();
        for (DownloadItem it : items) {
            Callable<Map<String, Object>> task = () -> saveOne(dir, batch, it);
            futures.add(pool.submit(task));
        }

        List<Map<String, Object>> files = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        long bytes = 0L;
        for (int i = 0; i < items.size(); i++) {
            DownloadItem it = items.get(i);
            try {
                Map<String, Object> f = futures.get(i).get(ITEM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                files.add(f);
                bytes += ((Number) f.get("bytes")).longValue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                errors.add(errorOf(it, "下载被中断"));
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                errors.add(errorOf(it, cause.getMessage() == null ? cause.toString() : cause.getMessage()));
            } catch (TimeoutException e) {
                errors.add(errorOf(it, "下载超时（超过 " + ITEM_TIMEOUT_SECONDS + " 秒）"));
            }
        }

        writeManifest(dir, batch, label, files, errors);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batch", batch);
        out.put("label", label);
        out.put("dir", dir.toString());
        out.put("saved", files.size());
        out.put("failed", errors.size());
        out.put("bytes", bytes);
        out.put("files", files);
        out.put("errors", errors);
        out.put("manifest", fileUrl(batch + "/manifest.json"));
        out.put("elapsedMs", System.currentTimeMillis() - t0);
        log.info("下载完成：{}/{} 张，{} 字节，目录 {}，耗时 {} ms", files.size(), items.size(), bytes, dir,
                System.currentTimeMillis() - t0);
        return out;
    }

    /** 存一张：普通图走 ImageService（带缓存），动图先用 UgoiraService 合成 GIF。 */
    private Map<String, Object> saveOne(Path dir, String batch, DownloadItem it) throws IOException {
        int page = Math.max(0, it.page);
        String base = safePid(it.pid) + "_p" + page;
        String name;
        long size;
        if (it.ugoira) {
            UgoiraService.Result r = ugoira.build(settings.get(), it.pid, 0, 0);
            name = base + ".gif";
            Path target = dir.resolve(name);
            Files.copy(r.file(), target, StandardCopyOption.REPLACE_EXISTING);
            size = Files.size(target);
        } else {
            ImageService.Image img = images.get(it.imageUrl, it.pid, page);
            name = base + "." + ImageService.extOf(img.contentType());
            Path target = dir.resolve(name);
            Files.write(target, img.data());
            size = img.data().length;
        }
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("name", name);
        f.put("bytes", size);
        f.put("pid", it.pid);
        f.put("page", page);
        f.put("title", it.title == null ? "" : it.title);
        f.put("author", it.author == null ? "" : it.author);
        f.put("pixivUrl", it.pixivUrl == null || it.pixivUrl.isBlank()
                ? "https://www.pixiv.net/artworks/" + it.pid : it.pixivUrl);
        f.put("url", fileUrl(batch + "/" + name));
        return f;
    }

    private void writeManifest(Path dir, String batch, String label, List<Map<String, Object>> files,
                               List<Map<String, Object>> errors) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("batch", batch);
        m.put("label", label);
        m.put("createdAt", LocalDateTime.now().toString());
        m.put("count", files.size());
        m.put("bytes", files.stream().mapToLong(f -> ((Number) f.get("bytes")).longValue()).sum());
        m.put("items", files);
        m.put("errors", errors);
        try {
            Files.writeString(dir.resolve("manifest.json"),
                    json.writerWithDefaultPrettyPrinter().writeValueAsString(m), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("写 manifest.json 失败：{}", e.getMessage());
        }
    }

    /** 在资源管理器里打开下载目录（可指定某个批次）；打不开就只把路径返回给前端。 */
    public Map<String, Object> openFolder(String batch) {
        Path root = paths.downloadDir();
        Path target = root;
        if (batch != null && !batch.isBlank()) {
            Path p = root.resolve(batch).normalize();
            if (!p.startsWith(root)) {
                throw new BizException("非法的批次名：" + batch);
            }
            if (!Files.isDirectory(p)) {
                throw new BizException("批次不存在：" + batch);
            }
            target = p;
        }
        try {
            Files.createDirectories(target);
        } catch (IOException e) {
            throw new BizException("创建下载目录失败：" + e.getMessage());
        }
        boolean opened;
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target.toFile());
                opened = true;
            } else {
                opened = openWithExplorer(target);
            }
        } catch (Exception e) {
            log.warn("打开下载目录失败（{}），改用命令行：{}", target, e.getMessage());
            opened = openWithExplorer(target);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dir", target.toString());
        out.put("opened", opened);
        return out;
    }

    private static boolean openWithExplorer(Path dir) {
        try {
            new ProcessBuilder("explorer.exe", dir.toString()).start();
            return true;
        } catch (IOException e) {
            log.warn("命令行打开资源管理器失败：{}", e.getMessage());
            return false;
        }
    }

    /** 仅供 /api/download/file 用：把外部传进来的名字限制在 downloads 目录内。 */
    public Path resolve(String name) {
        if (name == null || name.isBlank()) {
            throw new BizException("缺少文件名");
        }
        Path root = paths.downloadDir();
        Path p = root.resolve(name).normalize();
        if (!p.startsWith(root)) {
            throw new BizException("非法的文件路径：" + name);
        }
        if (!Files.isRegularFile(p)) {
            throw new BizException("文件不存在：" + name);
        }
        return p;
    }

    /** 最近的下载批次（给前端展示「已下载」列表用）。 */
    public List<Map<String, Object>> batches(int limit) {
        int max = Math.max(1, Math.min(50, limit));
        List<Map<String, Object>> out = new ArrayList<>();
        Path root = paths.downloadDir();
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> stream = Files.list(root)) {
            List<Path> dirs = new ArrayList<>();
            for (Path p : stream.toList()) {
                if (Files.isDirectory(p)) {
                    dirs.add(p);
                }
            }
            dirs.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
            for (Path d : dirs) {
                if (out.size() >= max) {
                    break;
                }
                String batch = d.getFileName().toString();
                long total = 0L;
                int count = 0;
                try (Stream<Path> fs = Files.list(d)) {
                    for (Path f : fs.toList()) {
                        if (Files.isRegularFile(f) && !f.getFileName().toString().equals("manifest.json")) {
                            total += Files.size(f);
                            count++;
                        }
                    }
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("batch", batch);
                m.put("dir", d.toString());
                m.put("count", count);
                m.put("bytes", total);
                out.add(m);
            }
        } catch (IOException e) {
            log.warn("列下载批次失败：{}", e.getMessage());
        }
        return out;
    }

    private static String fileUrl(String relative) {
        return "/api/download/file?name=" + URLEncoder.encode(relative, StandardCharsets.UTF_8);
    }

    private static Map<String, Object> errorOf(DownloadItem it, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pid", it.pid == null ? "" : it.pid);
        m.put("page", Math.max(0, it.page));
        m.put("title", it.title == null ? "" : it.title);
        m.put("message", message);
        return m;
    }

    /** 目录/批次名：只留字母数字和常见符号，避免 Windows 上出现非法字符。 */
    static String safeLabel(String raw) {
        String s = raw == null ? "" : raw.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "-");
        s = s.replaceAll("^[-.]+|[-.]+$", "");
        if (s.length() > 40) {
            s = s.substring(0, 40);
        }
        return s.isEmpty() ? "pixgo" : s;
    }

    static String safePid(String pid) {
        String s = pid == null ? "" : pid.trim().replaceAll("[^0-9A-Za-z_-]", "");
        return s.isEmpty() ? "unknown" : s;
    }

    /** 下载目录的绝对路径（给前端展示用）。 */
    public String rootPath() {
        return paths.downloadDir().toString().toLowerCase(Locale.ROOT);
    }
}
