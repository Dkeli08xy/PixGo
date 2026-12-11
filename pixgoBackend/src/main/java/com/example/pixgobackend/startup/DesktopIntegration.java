package com.example.pixgobackend.startup;

import com.example.pixgobackend.config.AppPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;
import java.net.URI;
import java.util.Locale;

/**
 * 桌面整合：启动后自动打开浏览器，并在系统托盘留一个出口
 * （打包成 exe 后没有控制台，用户需要一个「退出」的地方）。
 */
@Component
public class DesktopIntegration {

    private static final Logger log = LoggerFactory.getLogger(DesktopIntegration.class);

    private final AppPaths paths;
    private final int port;
    private final boolean openBrowser;
    private final boolean withTray;

    public DesktopIntegration(AppPaths paths,
                              @Value("${server.port:8080}") int port,
                              @Value("${pixgo.open-browser:true}") boolean openBrowser,
                              @Value("${pixgo.tray:true}") boolean withTray) {
        this.paths = paths;
        this.port = port;
        this.openBrowser = openBrowser;
        this.withTray = withTray;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        String url = "http://127.0.0.1:" + port + "/";
        log.info("PixGo 已启动：{}", url);
        if (openBrowser) {
            openBrowser(url);
        }
        if (withTray) {
            installTray(url);
        }
    }

    private void openBrowser(String url) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                log.info("已打开系统浏览器：{}", url);
                return;
            }
        } catch (Exception e) {
            log.warn("调用系统浏览器失败，改用命令行：{}", e.getMessage());
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            ProcessBuilder pb;
            if (os.contains("win")) {
                pb = new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
            } else if (os.contains("mac")) {
                pb = new ProcessBuilder("open", url);
            } else {
                pb = new ProcessBuilder("xdg-open", url);
            }
            pb.start();
            log.info("已用命令行打开浏览器：{}", url);
        } catch (Exception e) {
            log.warn("打开浏览器失败（可以手动访问 {}）：{}", url, e.getMessage());
        }
    }

    private void installTray(String url) {
        if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) {
            log.info("当前环境不支持系统托盘，退出请直接结束进程");
            return;
        }
        try {
            PopupMenu menu = new PopupMenu();

            MenuItem open = new MenuItem("打开 PixGo");
            open.addActionListener(e -> openBrowser(url));
            menu.add(open);

            MenuItem data = new MenuItem("打开数据目录");
            data.addActionListener(e -> openBrowser(paths.dataDir().toUri().toString()));
            menu.add(data);

            menu.addSeparator();

            MenuItem quit = new MenuItem("退出");
            quit.addActionListener(e -> {
                log.info("用户从托盘退出");
                System.exit(0);
            });
            menu.add(quit);

            TrayIcon icon = new TrayIcon(iconImage(), "PixGo", menu);
            icon.setImageAutoSize(true);
            icon.addActionListener(e -> openBrowser(url));
            SystemTray.getSystemTray().add(icon);
            log.info("系统托盘图标已就绪（右键可退出）");
        } catch (Exception e) {
            log.warn("创建托盘图标失败：{}", e.getMessage());
        }
    }

    /** 不额外带图片资源：托盘图标现画一个（粉底 + P）。 */
    private static Image iconImage() {
        int size = 32;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xF2, 0x6C, 0x8A));
        g.fillRoundRect(1, 1, size - 2, size - 2, 10, 10);
        g.setColor(Color.WHITE);
        g.setFont(new Font("Segoe UI", Font.BOLD, 20));
        g.drawString("P", 9, 24);
        g.dispose();
        return img;
    }
}
