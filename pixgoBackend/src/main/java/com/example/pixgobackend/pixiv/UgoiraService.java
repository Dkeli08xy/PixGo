package com.example.pixgobackend.pixiv;

import com.example.pixgobackend.common.BizException;
import com.example.pixgobackend.config.AppPaths;
import com.example.pixgobackend.net.HttpFetcher;
import com.example.pixgobackend.setting.SettingsEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * pixiv 动图（ugoira）合成：拉 zip → 按 frames 顺序解码 → 缩放 → 合成循环 GIF。
 * 思路与浏览器扩展「Pixiv工具箱」（gif.js / whammy.js 客户端合成）一致，只是放在后端做。
 */
@Service
public class UgoiraService {

    private static final Logger log = LoggerFactory.getLogger(UgoiraService.class);
    private static final long MAX_ZIP_BYTES = 200L * 1024 * 1024;
    private static final int MAX_FRAMES = 400;

    private final HttpFetcher fetcher;
    private final PixivClient pixiv;
    private final AppPaths paths;

    public UgoiraService(HttpFetcher fetcher, PixivClient pixiv, AppPaths paths) {
        this.fetcher = fetcher;
        this.pixiv = pixiv;
        this.paths = paths;
    }

    public record Result(Path file, int frames, int width, int height, long bytes, boolean cached, int delayUsed) {
    }

    public Path cachePath(String pid, int maxWidth, int delayMs) {
        return paths.gifCacheDir().resolve(pid + "_w" + maxWidth + "_d" + delayMs + ".gif");
    }

    public Result build(SettingsEntity s, String pid, int maxWidth, int delayMs) {
        if (pid == null || !pid.matches("\\d{1,12}")) {
            throw new BizException("PID 不合法：" + pid);
        }
        int w = Math.max(64, Math.min(1920, maxWidth <= 0 ? s.gifMaxWidth : maxWidth));
        int d = Math.max(20, Math.min(1000, delayMs <= 0 ? s.gifDefaultDelay : delayMs));
        Path target = cachePath(pid, w, d);
        if (Files.isRegularFile(target)) {
            try {
                long size = Files.size(target);
                if (size > 0) {
                    Map<String, Object> info = readGifSize(target);
                    return new Result(target, 0, (Integer) info.get("width"), (Integer) info.get("height"),
                            size, true, d);
                }
            } catch (IOException e) {
                log.warn("动图缓存不可用，重建：{}", target);
            }
        }

        Map<String, Object> meta = pixiv.ugoiraMeta(s, pid);
        String zipUrl = String.valueOf(meta.get("zipUrl"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> frameMeta = (List<Map<String, Object>>) meta.get("frames");

        Path zip = paths.tmpDir().resolve("ugoira_" + pid + "_" + System.currentTimeMillis() + ".zip");
        Map<String, byte[]> entries;
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Referer", "https://www.pixiv.net/");
            headers.put("Accept", "*/*");
            if (s.pixivCookie != null && !s.pixivCookie.isBlank()) {
                headers.put("Cookie", s.pixivCookie.trim());
            }
            fetcher.download(zipUrl, headers, s.proxy(), zip, MAX_ZIP_BYTES);
            entries = unzip(zip);
        } finally {
            try {
                Files.deleteIfExists(zip);
            } catch (IOException ignored) {
                // 忽略
            }
        }

        List<String> order = new ArrayList<>();
        List<Integer> delays = new ArrayList<>();
        if (frameMeta != null && !frameMeta.isEmpty()) {
            for (Map<String, Object> f : frameMeta) {
                String name = String.valueOf(f.get("file"));
                Object delay = f.get("delay");
                if (name != null && entries.containsKey(name)) {
                    order.add(name);
                    delays.add(delay instanceof Number n ? n.intValue() : d);
                }
            }
        }
        if (order.isEmpty()) {
            List<String> names = new ArrayList<>(entries.keySet());
            names.sort(Comparator.naturalOrder());
            for (String n : names) {
                order.add(n);
                delays.add(d);
            }
        }
        if (order.isEmpty()) {
            throw new BizException("动图 zip 里没有可用的图片帧（PID " + pid + "）");
        }
        if (order.size() > MAX_FRAMES) {
            order = order.subList(0, MAX_FRAMES);
            delays = delays.subList(0, MAX_FRAMES);
            log.warn("动图帧数超过 {}，已截断（PID {}）", MAX_FRAMES, pid);
        }

        List<BufferedImage> frames = new ArrayList<>();
        int[] frameDelays = new int[order.size()];
        for (int i = 0; i < order.size(); i++) {
            BufferedImage img = decode(entries.get(order.get(i)));
            if (img == null) {
                continue;
            }
            frames.add(scale(img, w));
            frameDelays[i] = Math.max(20, Math.min(1000, delays.get(i)));
        }
        if (frames.isEmpty()) {
            throw new BizException("动图帧解码失败（PID " + pid + "）");
        }

        Path tmpOut = paths.tmpDir().resolve("gif_" + pid + "_" + System.currentTimeMillis() + ".gif");
        try {
            writeGif(frames, frameDelays, tmpOut);
            Files.createDirectories(target.getParent());
            Files.move(tmpOut, target, StandardCopyOption.REPLACE_EXISTING);
            long size = Files.size(target);
            log.info("动图合成完成：PID {} / {} 帧 / {}x{} / {} KB", pid, frames.size(),
                    frames.get(0).getWidth(), frames.get(0).getHeight(), size / 1024);
            return new Result(target, frames.size(), frames.get(0).getWidth(), frames.get(0).getHeight(), size,
                    false, d);
        } catch (IOException e) {
            throw new BizException("GIF 写盘失败：" + e.getMessage());
        } finally {
            try {
                Files.deleteIfExists(tmpOut);
            } catch (IOException ignored) {
                // 忽略
            }
        }
    }

    private Map<String, byte[]> unzip(Path zip) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (InputStream in = Files.newInputStream(zip); ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName().replace("\\", "/");
                String base = name.substring(name.lastIndexOf('/') + 1);
                if (base.isBlank()) {
                    continue;
                }
                out.put(base, zis.readAllBytes());
                if (out.size() > 2000) {
                    break;
                }
            }
        } catch (IOException e) {
            throw new BizException("动图 zip 解压失败：" + e.getMessage());
        }
        if (out.isEmpty()) {
            throw new BizException("动图 zip 是空的");
        }
        return out;
    }

    private BufferedImage decode(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            return null;
        }
    }

    private BufferedImage scale(BufferedImage src, int maxWidth) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (maxWidth <= 0 || w <= maxWidth) {
            return toRgb(src.getWidth(), src.getHeight(), src);
        }
        int nw = maxWidth;
        int nh = Math.max(1, (int) Math.round(h * (maxWidth / (double) w)));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    private BufferedImage toRgb(int w, int h, BufferedImage src) {
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return dst;
    }

    private void writeGif(List<BufferedImage> frames, int[] delays, Path out) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out.toFile())) {
            writer.setOutput(ios);
            writer.prepareWriteSequence(null);
            for (int i = 0; i < frames.size(); i++) {
                BufferedImage frame = frames.get(i);
                IIOMetadata meta = writer.getDefaultImageMetadata(
                        ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB), param);
                applyMetadata(meta, delays[i], i == 0);
                writer.writeToSequence(new IIOImage(frame, null, meta), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
    }

    private void applyMetadata(IIOMetadata meta, int delayMs, boolean first) {
        String format = meta.getNativeMetadataFormatName();
        IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(format);
        IIOMetadataNode gce = node(root, "GraphicControlExtension");
        gce.setAttribute("disposalMethod", "none");
        gce.setAttribute("userInputFlag", "FALSE");
        gce.setAttribute("transparentColorFlag", "FALSE");
        gce.setAttribute("transparentColorIndex", "0");
        gce.setAttribute("delayTime", String.valueOf(Math.max(2, Math.round(delayMs / 10.0f))));
        if (first) {
            IIOMetadataNode appExts = node(root, "ApplicationExtensions");
            IIOMetadataNode app = new IIOMetadataNode("ApplicationExtension");
            app.setAttribute("applicationID", "NETSCAPE");
            app.setAttribute("authenticationCode", "2.0");
            app.setUserObject(new byte[]{0x1, 0x0, 0x0});
            appExts.appendChild(app);
        }
        try {
            meta.setFromTree(format, root);
        } catch (Exception e) {
            log.warn("写入 GIF 元信息失败（动图节奏可能不准）：{}", e.getMessage());
        }
    }

    private IIOMetadataNode node(IIOMetadataNode root, String name) {
        for (int i = 0; i < root.getLength(); i++) {
            if (root.item(i).getNodeName().equalsIgnoreCase(name)) {
                return (IIOMetadataNode) root.item(i);
            }
        }
        IIOMetadataNode n = new IIOMetadataNode(name);
        root.appendChild(n);
        return n;
    }

    private Map<String, Object> readGifSize(Path file) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("width", 0);
        m.put("height", 0);
        try (InputStream in = Files.newInputStream(file)) {
            var readers = ImageIO.getImageReadersByFormatName("gif");
            if (readers.hasNext()) {
                var reader = readers.next();
                try (var ios = ImageIO.createImageInputStream(in)) {
                    reader.setInput(ios, true, true);
                    m.put("width", reader.getWidth(0));
                    m.put("height", reader.getHeight(0));
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException ignored) {
            // 忽略
        }
        return m;
    }
}
