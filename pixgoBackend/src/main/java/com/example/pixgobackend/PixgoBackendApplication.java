package com.example.pixgobackend;

import com.example.pixgobackend.config.AppPaths;
import com.example.pixgobackend.config.PixgoVersion;
import com.example.pixgobackend.startup.UpdateChecker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.nio.file.Path;

/**
 * 便携版入口：双击 PixGo.exe 起服务并自动打开浏览器。
 * 数据目录默认是 exe 同级的 data/，整个文件夹可以直接拷走。
 */
@SpringBootApplication
public class PixgoBackendApplication {

    private static final Logger log = LoggerFactory.getLogger(PixgoBackendApplication.class);

    public static void main(String[] args) {
        // Spring Boot 默认把 AWT 设成 headless，托盘和系统浏览器就都用不了，这里先关掉
        System.setProperty("java.awt.headless", "false");
        System.out.println("PixGo v" + PixgoVersion.current());
        Path appRoot = AppPaths.resolveAppRoot(System.getProperty("pixgo.data-dir"));
        // 先查更新（有新版会在这里问 Y/N，选 Y 就下载并重启），再起服务
        UpdateChecker.checkAndMaybeUpdate(appRoot);
        Path data = AppPaths.resolveDataDir(System.getProperty("pixgo.data-dir"));
        Path logFile = data.resolve("logs").resolve("pixgo.log");
        // 打包后没有控制台，日志落盘才能排查问题
        System.setProperty("logging.file.name", logFile.toString());
        try {
            SpringApplication.run(PixgoBackendApplication.class, args);
        } catch (RuntimeException e) {
            log.error("启动失败", e);
            showError(e, logFile);
            throw e;
        }
    }

    private static void showError(Throwable e, Path logFile) {
        String hint = e.getMessage() != null && e.getMessage().contains("Port")
                ? "\n\n可能 PixGo 已经在运行，或 8080 端口被别的程序占用。"
                + "\n已在运行时直接用浏览器打开 http://127.0.0.1:8080/"
                : "";
        String msg = "PixGo 启动失败：\n" + e.getMessage() + hint + "\n\n日志：" + logFile;
        try {
            SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(null, msg, "PixGo",
                    JOptionPane.ERROR_MESSAGE));
        } catch (Exception ignored) {
            System.err.println(msg);
        }
    }
}
