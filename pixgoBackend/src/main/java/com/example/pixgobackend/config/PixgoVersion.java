package com.example.pixgobackend.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** 版本号唯一来源：pom.xml 的 <version> 在构建时写进 version.properties。 */
public final class PixgoVersion {

    private static final String VERSION = load();

    private PixgoVersion() {
    }

    public static String current() {
        return VERSION;
    }

    private static String load() {
        try (InputStream in = PixgoVersion.class.getResourceAsStream("/version.properties")) {
            if (in != null) {
                Properties p = new Properties();
                p.load(in);
                String v = p.getProperty("version");
                if (v != null && !v.isBlank() && !v.startsWith("@")) {
                    return v.trim();
                }
            }
        } catch (IOException ignored) {
            // 读不到就退回占位版本
        }
        return "0.0.0";
    }
}
