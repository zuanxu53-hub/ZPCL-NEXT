package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComponentExtractSessionTest {
    @Test fun componentPlanContainsShortRequiredLabelsIncludingMinecraft263() {
        val labels = BundledComponents.componentsForTest()
        assertTrue(labels.any { it.startsWith("Java ") })
        assertTrue(labels.contains("LWJGL 3 / authlib-injector"))
        assertTrue(labels.contains("JNA 5.19.1 / Minecraft 26.4"))
        assertTrue(labels.contains("Minecraft 26.3 / SDL3"))
    }

    @Test fun extractionProgressIsStepBased() {
        val job = ComponentExtractJob(1, "解压启动组件", listOf("Java 17", "LWJGL", "Minecraft 26.3"))
        job.currentStep = 2
        job.currentLabel = job.steps[2]
        assertEquals(2, job.currentStep)
        assertEquals("Minecraft 26.3", job.currentLabel)
        assertEquals(ComponentExtractState.Running, job.state)
        assertEquals(0, ComponentExtractSession.activeCount)
    }
}
