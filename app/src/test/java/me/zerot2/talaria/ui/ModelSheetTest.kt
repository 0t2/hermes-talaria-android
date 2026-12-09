package me.zerot2.talaria.ui

import me.zerot2.talaria.chat.ModelCapability
import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSheetTest {
    @Test
    fun usesTheDeclaredLevelsInOrderAndHonorsOffAvailability() {
        val capability = HermesJson.decodeFromString<ModelCapability>(
            """{"reasoning_efforts":["none","high","low"],"can_disable_reasoning":false}""",
        )
        assertEquals(listOf("none", "high", "low"), capability.reasoningEfforts)
        assertEquals(listOf("high", "low"), reasoningChoices(capability, "low"))
        assertEquals(listOf("none", "high", "low"), reasoningChoices(capability.copy(canDisableReasoning = true), "low"))
    }

    @Test
    fun fallsBackToTheFullLadderWhenTheFieldIsAbsent() {
        val capability = HermesJson.decodeFromString<ModelCapability>("""{"reasoning":true}""")
        assertNull(capability.reasoningEfforts)
        assertEquals(REASONING_LEVELS, reasoningChoices(capability, ""))
        assertEquals(REASONING_LEVELS.drop(1), reasoningChoices(capability.copy(canDisableReasoning = false), "low"))
    }

    @Test
    fun fallsBackToTheFullLadderWhenTheFieldIsEmpty() {
        val capability = HermesJson.decodeFromString<ModelCapability>("""{"reasoning_efforts":[]}""")
        assertEquals(REASONING_LEVELS, reasoningChoices(capability, "medium"))
    }

    @Test
    fun keepsTheCurrentLevelWhenItIsNotOffered() {
        val capability = ModelCapability(reasoningEfforts = listOf("low", "high"), canDisableReasoning = false)
        assertEquals(listOf("low", "high", "medium"), reasoningChoices(capability, "medium"))
        assertEquals(listOf("low", "high", "none"), reasoningChoices(capability, "none"))
    }
}
