package com.dataresearch.agent.service;

import java.net.URI;
import java.util.Locale;

/**
 * 为 URL 生成比较键，去重指向同一网页、仅写法略有不同的地址：
 * 协议和主机名转为小写，去掉片段标识、默认端口和末尾斜杠。
 * 保留查询参数，因为它们通常用于选择不同内容。
 * 此键只用于比较；实际抓取和展示仍使用原始 URL。
 */
public final class UrlKeys {

    private UrlKeys() {
    }

    // 将同一URL的不同表达的进行清理
    public static String key(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String trimmed = url.strip();
        try {
            URI uri = new URI(trimmed);
            if (uri.getScheme() == null || uri.getRawAuthority() == null) {
                return fallback(trimmed);
            }
            // 转小写
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String authority = uri.getRawAuthority().toLowerCase(Locale.ROOT);
            // 剥离无意义的默认端口
            if (("http".equals(scheme) && authority.endsWith(":80"))
                    || ("https".equals(scheme) && authority.endsWith(":443"))) {
                authority = authority.substring(0, authority.lastIndexOf(':'));
            }
            // 剥离尾部斜杠
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            while (path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return scheme + "://" + authority + path + query;
        }
        catch (Exception exception) {
            return fallback(trimmed);
        }
    }

    public static boolean same(String first, String second) {
        String a = key(first);
        return !a.isEmpty() && a.equals(key(second));
    }

    /** URL 无法解析时，仍去掉片段标识和末尾斜杠，以识别明显的重复地址。 */
    private static String fallback(String url) {
        int hash = url.indexOf('#');
        String value = hash >= 0 ? url.substring(0, hash) : url;
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
