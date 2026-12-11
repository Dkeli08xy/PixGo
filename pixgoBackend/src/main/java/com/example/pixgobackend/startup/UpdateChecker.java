package com.example.pixgobackend.startup;

import com.example.pixgobackend.config.PixgoVersion;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 启动前的版本检查（jpackage 用 --win-console 打包，所以这些中文输出用户看得见）。
 * <p>
 * 读 exe 同级的 {@code update.properties}（{@code repo=owner/repo}），查 GitHub 最新 release：
 * 比当前版本新就问 Y/N；Y 下载 zip 后交给 cmd 脚本替换文件并重启，N 或无更新则继续启动。
 */
public final class UpdateChecker {

    /** GitHub API 根地址；国内可用 -Dpixgo.update.api=https://<镜像> 换源（下载地址仍以发布里的为准）。 */
    private static final String API_BASE = System.getProperty("pixgo.update.api", "https://api.github.com");

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern DOWNLOAD_URL =
            Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"");

    private UpdateChecker() {
    }

    /** 检查并（按需）更新；用户选择更新时本方法会启动替换脚本并退出进程。 */
    public static void checkAndMaybeUpdate(Path appRoot) {
        try {
            String repo = repoOf(appRoot);
            if (repo.isBlank()) {
                say("未配置更新源（" + appRoot.resolve("update.properties") + "），跳过版本检查");
                return;
            }
            String current = PixgoVersion.current();
            say("正在检查更新：" + repo + "（当前版本 v" + current + "）");
            String body = get(API_BASE + "/repos/" + repo + "/releases/latest");
            if (body == null) {
                say("检查更新失败（网络不通或仓库不存在），直接启动");
                return;
            }
            String tag = first(TAG, body);
            if (tag.isBlank()) {
                say("这个仓库还没有发布版本，直接启动");
                return;
            }
            String latest = tag.replaceFirst("^[vV]", "");
            if (!isNewer(latest, current)) {
                say("已是最新版本 v" + current);
                return;
            }
            List<String> zips = new ArrayList<>();
            Matcher m = DOWNLOAD_URL.matcher(body);
            while (m.find()) {
                String url = m.group(1);
                if (url.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    zips.add(url);
                }
            }
            String url = pickZip(zips);
            if (url == null) {
                say("发现新版本 v" + latest + "，但发布里没有 zip 包，直接启动");
                return;
            }
            say("");
            say("发现新版本：v" + latest + "（当前 v" + current + "）");
            say("更新包：" + fileName(url));
            String answer = ask("按 Y 下载并更新，按 N 直接启动（直接回车 = N）：");
            if (!answer.equalsIgnoreCase("y")) {
                say("已跳过更新，继续启动 v" + current);
                return;
            }
            apply(appRoot, latest, url);
        } catch (Exception e) {
            say("检查更新出错（" + e.getMessage() + "），直接启动");
        }
    }

    private static void apply(Path appRoot, String latest, String url) throws IOException, InterruptedException {
        Path work = Path.of(System.getProperty("java.io.tmpdir"), "pixgo-update-" + latest);
        Files.createDirectories(work);
        Path zip = work.resolve(fileName(url));
        say("正在下载 " + url);
        try {
            HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS)
                    .connectTimeout(TIMEOUT).build().send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10))
                            .header("User-Agent", "PixGo-Updater").GET().build(),
                    HttpResponse.BodyHandlers.ofFile(zip, StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE));
        } catch (IOException | RuntimeException e) {
            say("更新包下载失败（" + e + "），已取消更新，继续启动 v" + PixgoVersion.current());
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            say("更新被中断，继续启动 v" + PixgoVersion.current());
            return;
        }
        long size = Files.size(zip);
        if (size < 1024) {
            say("下载的文件不像 zip（" + size + " 字节），取消更新，直接启动");
            return;
        }
        Path unpack = work.resolve("unpack");
        Path script = work.resolve("apply.cmd");
        Files.writeString(script, applyScript(zip, unpack, appRoot), StandardCharsets.US_ASCII);
        say(String.format(Locale.ROOT, "下载完成（%.1f MB），正在替换文件并重启…", size / 1024.0 / 1024.0));
        new ProcessBuilder("cmd.exe", "/c", "start", "PixGo 更新", "cmd.exe", "/c", script.toString())
                .start();
        System.exit(0);
    }

    private static String applyScript(Path zip, Path unpack, Path appRoot) {
        long self = ProcessHandle.current().pid();
        long parent = ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(self);
        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\r\n");
        sb.append("chcp 65001 >nul\r\n");
        sb.append("title PixGo Update\r\n");
        sb.append("echo Waiting for PixGo to exit...\r\n");
        sb.append(":wait\r\n");
        sb.append("timeout /t 1 /nobreak >nul\r\n");
        sb.append("tasklist /FI \"PID eq ").append(self).append("\" /NH | findstr /C:\"").append(self)
                .append("\" >nul\r\n");
        sb.append("if not errorlevel 1 goto wait\r\n");
        if (parent != self) {
            sb.append("tasklist /FI \"PID eq ").append(parent).append("\" /NH | findstr /C:\"")
                    .append(parent).append("\" >nul\r\n");
            sb.append("if not errorlevel 1 goto wait\r\n");
        }
        sb.append("echo Extracting...\r\n");
        sb.append("powershell -NoProfile -ExecutionPolicy Bypass -Command \"Expand-Archive -LiteralPath '")
                .append(zip).append("' -DestinationPath '").append(unpack).append("' -Force\"\r\n");
        sb.append("set SRC=").append(unpack.resolve("PixGo")).append("\r\n");
        sb.append("if not exist \"%SRC%\" set SRC=").append(unpack).append("\r\n");
        sb.append("echo Copying files...\r\n");
        sb.append("robocopy \"%SRC%\" \"").append(appRoot).append("\" /E /R:1 /W:1 /NFL /NDL /NJH /NJS\r\n");
        sb.append("echo Starting PixGo...\r\n");
        sb.append("start \"\" \"").append(appRoot.resolve("PixGo.exe")).append("\"\r\n");
        sb.append("rd /s /q \"").append(unpack).append("\" 2>nul\r\n");
        sb.append("del \"%~f0\"\r\n");
        return sb.toString();
    }

    private static String get(String url) {
        try {
            HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(TIMEOUT).build();
            HttpResponse<String> res = client.send(HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "PixGo-Updater").GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return res.statusCode() == 200 ? res.body() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String repoOf(Path appRoot) {
        String prop = System.getProperty("pixgo.update.repo");
        if (prop != null && !prop.isBlank()) {
            return prop.trim();
        }
        Path file = appRoot.resolve("update.properties");
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String s = line.trim();
                if (s.startsWith("repo=")) {
                    return s.substring(5).trim();
                }
            }
        } catch (IOException ignored) {
            // 读不到就当没配置
        }
        return "";
    }

    /** 优先挑 Windows 的包（win64 / windows / win32），其次排除 macOS、Linux 的包，最后才取第一个。 */
    private static String pickZip(List<String> urls) {
        String fallback = null;
        for (String u : urls) {
            String n = fileName(u).toLowerCase(Locale.ROOT);
            if (n.contains("win64") || n.contains("windows") || n.contains("win32")) {
                return u;
            }
            if (fallback == null && !n.contains("macos") && !n.contains("darwin") && !n.contains("linux")) {
                fallback = u;
            }
        }
        return fallback != null ? fallback : (urls.isEmpty() ? null : urls.get(0));
    }

    private static String fileName(String url) {
        String name = url.substring(url.lastIndexOf('/') + 1);
        int q = name.indexOf('?');
        return q < 0 ? name : name.substring(0, q);
    }

    private static String first(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    /** a 是否比 b 新（都按 1.2.3 这种点分数字比，忽略 -beta 之类后缀）。 */
    static boolean isNewer(String a, String b) {
        int[] x = nums(a);
        int[] y = nums(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int left = i < x.length ? x[i] : 0;
            int right = i < y.length ? y[i] : 0;
            if (left != right) {
                return left > right;
            }
        }
        return false;
    }

    private static int[] nums(String version) {
        if (version == null || version.isBlank()) {
            return new int[0];
        }
        String s = version.trim().replaceFirst("^[vV]", "");
        int cut = s.indexOf('-');
        if (cut > 0) {
            s = s.substring(0, cut);
        }
        String[] parts = s.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].replaceAll("\\D", ""));
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static String ask(String prompt) {
        Console console = System.console();
        String line = null;
        if (console != null) {
            line = console.readLine("%s", prompt);
        } else {
            System.out.print(prompt);
            System.out.flush();
            try {
                line = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
            } catch (IOException ignored) {
                // 读不到就当回车
            }
        }
        return line == null ? "" : line.trim();
    }

    private static void say(String text) {
        System.out.println(text);
        System.out.flush();
    }
}
