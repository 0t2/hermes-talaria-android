package me.zerot2.talaria.voice

import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO as BLUETOOTH
import android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE as EARPIECE
import android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER as SPEAKER
import android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET as WIRED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallOutputTest {
    private class Memory : CallOutputMemory {
        private val picks = mutableMapOf<Boolean, Int>()
        override fun picked(headset: Boolean): Int? = picks[headset]
        override fun pick(headset: Boolean, type: Int?) {
            if (type == null) picks.remove(headset) else picks[headset] = type
        }
    }

    private val alone = listOf(EARPIECE, SPEAKER)

    @Test fun theSpeakerIsUsedWithoutAHeadset() = assertEquals(SPEAKER, pickCallOutput(alone, Memory()))

    @Test fun aConnectedHeadsetIsUsedAndAWiredOneBeforeBluetooth() {
        assertEquals(BLUETOOTH, pickCallOutput(alone + BLUETOOTH, Memory()))
        assertEquals(WIRED, pickCallOutput(alone + BLUETOOTH + WIRED, Memory()))
    }

    @Test fun whatWasPickedAloneIsKeptAndLeavesHeadsetsAlone() {
        val memory = Memory().apply { pick(false, EARPIECE) }
        assertEquals(EARPIECE, pickCallOutput(alone, memory))
        assertEquals(WIRED, pickCallOutput(alone + WIRED, memory))
    }

    @Test fun whatWasPickedWithAHeadsetIsKeptAndLeavesTheRestAlone() {
        val memory = Memory().apply { pick(true, SPEAKER) }
        assertEquals(SPEAKER, pickCallOutput(alone + BLUETOOTH, memory))
        assertEquals(SPEAKER, pickCallOutput(alone, memory))
        assertNull(memory.picked(false))
    }

    @Test fun aPickThatIsNotThereGivesWayToTheUsualChoice() {
        val memory = Memory().apply { pick(true, BLUETOOTH) }
        assertEquals(WIRED, pickCallOutput(alone + WIRED, memory))
    }

    @Test fun theSpeakerSwitchGoesBetweenSpeakerAndEarpiece() {
        val memory = Memory()
        pickSpeaker(alone, memory, false)
        assertEquals(EARPIECE, pickCallOutput(alone, memory))
        pickSpeaker(alone, memory, true)
        assertEquals(SPEAKER, pickCallOutput(alone, memory))
    }

    @Test fun theSpeakerSwitchedOffWithAHeadsetGivesTheHeadsetBack() {
        val memory = Memory()
        pickSpeaker(alone + WIRED, memory, true)
        assertEquals(SPEAKER, pickCallOutput(alone + WIRED, memory))
        pickSpeaker(alone + WIRED, memory, false)
        assertEquals(WIRED, pickCallOutput(alone + WIRED, memory))
        assertNull(memory.picked(false))
    }

    @Test fun aDeviceWithNoSpeakerOrHeadsetHasNothingToPick() = assertNull(pickCallOutput(listOf(EARPIECE), Memory()))
}
