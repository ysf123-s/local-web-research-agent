package com.dataresearch.agent.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 保护 MCP 端点：先拒绝不在白名单里的 Origin（防 DNS 重绑定），再校验 Bearer API Key。
 * 配置里只保存 Key 的 SHA-256；比较时逐个用常量时间比较，不因匹配位置不同而泄露时间差。
 * Spring AI 的 MCP 端点本身不做认证，所以由这个过滤器把关。
 */
public class McpAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(McpAuthFilter.class);
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-fA-F]{64}");
    private static final int MAX_KEY_LENGTH = 512;

    private record Entry(byte[] hash, McpCaller caller) { }

    private final List<Entry> entries = new ArrayList<>();
    private final Set<String> allowedOrigins;

    public McpAuthFilter(McpProperties properties) {
        Set<String> ids = new HashSet<>();
        for (McpProperties.Client client : properties.getClients()) {
            if (client.getId() == null || !CLIENT_ID.matcher(client.getId()).matches() || !ids.add(client.getId())) {
                throw new IllegalStateException("research.mcp.clients 的 id 需为 1–32 位字母、数字、下划线或连字符，且不能重复");
            }
            if (client.getKeySha256() == null || !SHA256_HEX.matcher(client.getKeySha256()).matches()) {
                throw new IllegalStateException("research.mcp.clients[" + client.getId() + "].key-sha256 需为 64 位十六进制");
            }
            entries.add(new Entry(HexFormat.of().parseHex(client.getKeySha256().toLowerCase()),
                    new McpCaller(client.getId(), Set.copyOf(client.getTools()))));
        }
        this.allowedOrigins = Set.copyOf(properties.getAllowedOrigins());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (origin != null && !allowedOrigins.contains(origin)) {
            log.warn("拒绝 MCP 请求：Origin 不在白名单 origin={} remote={}", origin, request.getRemoteAddr());
            reject(response, HttpServletResponse.SC_FORBIDDEN, "不允许的 Origin");
            return;
        }
        McpCaller caller = authenticate(request.getHeader("Authorization"));
        if (caller == null) {
            log.warn("拒绝 MCP 请求：缺少或无效的 API Key remote={}", request.getRemoteAddr());
            response.setHeader("WWW-Authenticate", "Bearer");
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "需要有效的 API Key");
            return;
        }
        request.setAttribute(McpCaller.ATTRIBUTE, caller);
        chain.doFilter(request, response);
    }

    McpCaller authenticate(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) return null;
        String key = authorization.substring(7).trim();
        if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) return null;
        byte[] digest = sha256(key);
        McpCaller found = null;
        for (Entry entry : entries) {
            // 遍历全部条目，不在匹配时提前返回。
            if (MessageDigest.isEqual(entry.hash(), digest)) found = entry.caller();
        }
        return found;
    }

    static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        }
        catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}