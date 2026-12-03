package com.tripplanner.push;

import java.util.Locale;

/** Tên thiết bị hiển thị trong "Thiết bị đã bật" (vd "iPhone · Safari"), suy ra thô từ User-Agent. Class thuần. */
public final class DeviceLabels {

    private DeviceLabels() {
    }

    public static String fromUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "Thiết bị không rõ";
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        String device;
        if (ua.contains("iphone")) {
            device = "iPhone";
        } else if (ua.contains("ipad")) {
            device = "iPad";
        } else if (ua.contains("android")) {
            device = ua.contains("mobile") ? "Điện thoại Android" : "Máy tính bảng Android";
        } else if (ua.contains("windows")) {
            device = "Windows";
        } else if (ua.contains("mac os x") || ua.contains("macintosh")) {
            device = "Mac";
        } else if (ua.contains("linux")) {
            device = "Linux";
        } else {
            device = "Thiết bị khác";
        }
        String browser;
        if (ua.contains("edg/") || ua.contains("edga/") || ua.contains("edgios/")) {
            browser = "Edge";
        } else if (ua.contains("samsungbrowser")) {
            browser = "Samsung Internet";
        } else if (ua.contains("opr/") || ua.contains("opera")) {
            browser = "Opera";
        } else if (ua.contains("firefox") || ua.contains("fxios")) {
            browser = "Firefox";
        } else if (ua.contains("crios") || ua.contains("chrome")) {
            browser = "Chrome";
        } else if (ua.contains("safari")) {
            browser = "Safari";
        } else {
            browser = null;
        }
        return browser == null ? device : device + " · " + browser;
    }
}
