package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.mapper.ResearchTaskProgressMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SkillRegistryTest {

    @Test
    void loadsTheBundledResearchSkills() {
        var registry = new SkillRegistry();

        assertEquals(List.of("comparison", "local-notes", "numeric-limits", "version-check"),
                registry.list().stream().map(SkillRegistry.Skill::name).toList());
        String catalog = registry.catalog();
        assertEquals(4, catalog.lines().count());
        assertTrue(catalog.lines().allMatch(line -> line.startsWith("- ") && line.contains("：")));
        registry.list().forEach(skill -> assertTrue(skill.body().startsWith("# ")));
    }

    @Test
    void catalogIsMuchSmallerThanTheFullInstructions() {
        var registry = new SkillRegistry();
        var budget = ModelInputBudget.standalone();
        long catalog = budget.userTokens(registry.catalog());
        long bodies = budget.userTokens(String.join("\n\n",
                registry.list().stream().map(SkillRegistry.Skill::body).toList()));

        assertTrue(catalog * 3 < bodies, "catalog=" + catalog + " bodies=" + bodies);
    }

    @Test
    void parsesFrontMatterWithWindowsLineEndingsAndQuotes() {
        var skill = SkillRegistry.parse("test", "---\r\nname: demo-skill\r\ndescription: \"演示用途\"\r\n---\r\n# 标题\r\n正文");

        assertEquals("demo-skill", skill.name());
        assertEquals("演示用途", skill.description());
        assertEquals("# 标题\n正文", skill.body());
    }

    @Test
    void rejectsMalformedSkills() {
        assertThrows(IllegalStateException.class, () -> SkillRegistry.parse("a", "# 没有头"));
        assertThrows(IllegalStateException.class, () -> SkillRegistry.parse("b", "---\nname: x\ndescription: d\n# 未结束"));
        assertThrows(IllegalStateException.class, () -> SkillRegistry.parse("c", "---\nname: Bad Name\ndescription: d\n---\n正文"));
        assertThrows(IllegalStateException.class, () -> SkillRegistry.parse("d", "---\nname: ok-name\n---\n正文"));
        assertThrows(IllegalStateException.class, () -> SkillRegistry.parse("e", "---\nname: ok-name\ndescription: d\n---\n"));
        var skill = new SkillRegistry.Skill("same", "d", "b");
        assertThrows(IllegalStateException.class, () -> new SkillRegistry(List.of(skill, skill)));
    }

    @Test
    void readingSkillsDoesNotCountTowardsTheToolBudgetAfterResume() {
        var mapper = mock(ResearchTaskProgressMapper.class);
        when(mapper.calls("thread", "turn")).thenReturn(List.of(
                new ResearchTaskProgressMapper.ToolCallRow("T1", "ai_web_search", 2),
                new ResearchTaskProgressMapper.ToolCallRow("T1", "read_skill", 3),
                new ResearchTaskProgressMapper.ToolCallRow("T1", "web_source_check", 1)));
        var store = new ResearchTaskProgressStore(mapper, new com.fasterxml.jackson.databind.ObjectMapper());

        var calls = store.calls("thread", "turn");

        assertEquals(3, calls.total());
        assertEquals(new ResearchTaskProgressStore.Counts(0, 2, 1), calls.tasks().get("T1"));
    }
}