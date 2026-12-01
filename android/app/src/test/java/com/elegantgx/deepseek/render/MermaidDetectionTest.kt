package com.elegantgx.deepseek.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MermaidDetectionTest {

    @Test
    fun `首行是 Mermaid 图类型才认`() {
        assertTrue(looksLikeMermaid("flowchart LR\nA --> B"))
        assertTrue(looksLikeMermaid("graph TD\nA --> B"))
        assertTrue(looksLikeMermaid("flowchart-elk RL\nA --> B"))
        assertTrue(looksLikeMermaid("sequenceDiagram\nA->>B: hi"))
        assertTrue(looksLikeMermaid("stateDiagram-v2\n[*] --> A"))
        assertTrue(looksLikeMermaid("  flowchart LR  "))
    }

    @Test
    fun `注释和空行不参与首行判断`() {
        assertTrue(looksLikeMermaid("%%{init: {'theme':'dark'}}%%\nflowchart LR\nA --> B"))
        assertTrue(looksLikeMermaid("\n\n  %% comment\ngraph LR\nA --> B"))
    }

    @Test
    fun `普通代码不被误判`() {
        assertFalse(looksLikeMermaid("const flowchart = 1"))
        assertFalse(looksLikeMermaid("fun main() {}"))
        assertFalse(looksLikeMermaid("graph = build_graph()"))
        assertFalse(looksLikeMermaid("flowchart"))
        assertFalse(looksLikeMermaid("pie = 3"))
        assertFalse(looksLikeMermaid("timeline = []"))
        assertFalse(looksLikeMermaid("A --> B"))
        assertFalse(looksLikeMermaid(""))
    }
}
