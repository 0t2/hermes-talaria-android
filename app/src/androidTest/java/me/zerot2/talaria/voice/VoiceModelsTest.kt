package me.zerot2.talaria.voice

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bundled LiteRT models, loaded from the APK as a conversation loads them. */
class VoiceModelsTest {
    private val models = runBlocking { VoiceModels.get(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun sileroHearsNoSpeechInSilenceOrHiss() {
        val detector = assertLoaded().detector()
        val random = Random(1)
        repeat(30) { assertTrue(detector.speech(FloatArray(SpeechGate.FRAME)) < 0.2f) }
        repeat(30) { assertTrue(detector.speech(FloatArray(SpeechGate.FRAME) { random.nextFloat() * 0.01f - 0.005f }) < 0.3f) }
    }

    @Test fun smartTurnGivesAChanceQuickly() {
        val judge = assertLoaded().judge
        assertNotNull("Smart Turn loads", judge)
        val tone = FloatArray(TurnFeatures.SAMPLES) { (0.2 * sin(2 * PI * 220 * it / 16000)).toFloat() }
        judge!!.finished(tone)
        val began = System.nanoTime()
        val chance = judge.finished(tone)
        val took = (System.nanoTime() - began) / 1_000_000
        Log.i("VoiceModelsTest", "Smart Turn took $took ms")
        assertTrue("chance $chance", chance in 0f..1f)
        assertTrue("took $took ms", took < 2000)
    }

    private fun assertLoaded(): VoiceModels {
        assertNotNull("the models load", models)
        return models!!
    }
}
