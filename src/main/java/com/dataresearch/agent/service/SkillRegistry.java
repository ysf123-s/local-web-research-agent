package com.dataresearch.agent.service;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 研究技巧（Skills）的注册表：启动时加载 classpath 下的 skills/名称/SKILL.md。
 * 渐进式披露：系统提示里只放每个技巧的名称和一句话说明，模型调用 read_skill 时才把正文加入上下文。
 * SKILL.md 开头用 --- 包围的 YAML 头写 name 和 description，其余部分是正文。
 */
@Component
public final class SkillRegistry {

    static final String DEFAULT_LOCATION = "classpath*:skills/*/SKILL.md";
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{1,40}");

    private final Map<String, Skill> skills;

    public SkillRegistry() {
        this(DEFAULT_LOCATION);
    }

    SkillRegistry(String location) {
        this(load(location));
    }

    SkillRegistry(List<Skill> skills) {
        Map<String, Skill> byName = new LinkedHashMap<>();
        for (Skill skill : skills) {
            if (byName.putIfAbsent(skill.name(), skill) != null) {
                throw new IllegalStateException("技巧名称重复: " + skill.name());
            }
        }
        this.skills = Map.copyOf(byName);
    }

    public List<Skill> list() {
        return skills.values().stream().sorted(java.util.Comparator.comparing(Skill::name)).toList();
    }

    public Optional<Skill> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(skills.get(name.trim()));
    }

    public boolean isEmpty() {
        return skills.isEmpty();
    }

    /** 放进系统提示的目录：每个技巧一行。 */
    public String catalog() {
        StringBuilder text = new StringBuilder();
        for (Skill skill : list()) {
            text.append("- ").append(skill.name()).append("：").append(skill.description()).append('\n');
        }
        return text.toString().strip();
    }

    static Skill parse(String source, String raw) {
        String text = raw.replace("\r\n", "\n").strip();
        if (!text.startsWith("---\n")) throw new IllegalStateException(source + " 缺少 --- 开头的 YAML 头");
        int end = text.indexOf("\n---", 4);
        if (end < 0) throw new IllegalStateException(source + " 的 YAML 头没有结束标记");
        Map<String, String> fields = new LinkedHashMap<>();
        for (String line : text.substring(4, end).split("\n")) {
            int colon = line.indexOf(':');
            if (line.isBlank()) continue;
            if (colon <= 0) throw new IllegalStateException(source + " 的 YAML 头格式不正确: " + line);
            fields.put(line.substring(0, colon).trim(), unquote(line.substring(colon + 1).trim()));
        }
        String name = fields.getOrDefault("name", "");
        String description = fields.getOrDefault("description", "");
        String body = text.substring(end + 4).strip();
        if (!NAME.matcher(name).matches()) throw new IllegalStateException(source + " 的 name 只能用小写字母、数字和短横线");
        if (description.isBlank()) throw new IllegalStateException(source + " 缺少 description");
        if (body.isBlank()) throw new IllegalStateException(source + " 没有正文");
        return new Skill(name, description, body);
    }

    private static List<Skill> load(String location) {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(location);
            List<Skill> loaded = new ArrayList<>();
            for (Resource resource : resources) {
                String raw = new String(resource.getContentAsByteArray(), StandardCharsets.UTF_8);
                loaded.add(parse(resource.getDescription(), raw));
            }
            return loaded;
        }
        catch (IOException exception) {
            throw new IllegalStateException("无法加载研究技巧: " + location, exception);
        }
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                || value.startsWith("'") && value.endsWith("'"))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    public record Skill(String name, String description, String body) {
    }
}