package com.streamyourphone.control

import com.streamyourphone.capture.CaptureMode
import com.streamyourphone.capture.ScaleMode
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandHandlerTest {

    @Test
    fun parsesStopPriorityOverMirror() {
        assertEquals(VoiceCommand.Stop, VoiceCommandHandler.parse("stop mirroring"))
        assertEquals(VoiceCommand.Stop, VoiceCommandHandler.parse("Stop casting now"))
        assertEquals(VoiceCommand.Stop, VoiceCommandHandler.parse("turn off"))
    }

    @Test
    fun parsesStartMirrorAndCast() {
        assertEquals(
            VoiceCommand.Start(CaptureMode.FULL_MIRROR),
            VoiceCommandHandler.parse("start mirroring my screen")
        )
        assertEquals(
            VoiceCommand.Start(CaptureMode.APP_CAST),
            VoiceCommandHandler.parse("start casting app")
        )
        assertEquals(
            VoiceCommand.Start(null),
            VoiceCommandHandler.parse("start streaming")
        )
    }

    @Test
    fun parsesModeRotationAndScaleCommands() {
        assertEquals(VoiceCommand.SetMode(CaptureMode.APP_CAST), VoiceCommandHandler.parse("cast mode"))
        assertEquals(VoiceCommand.SetMode(CaptureMode.FULL_MIRROR), VoiceCommandHandler.parse("mirror mode"))
        assertEquals(VoiceCommand.ToggleMode, VoiceCommandHandler.parse("switch mode"))
        assertEquals(VoiceCommand.Rotate, VoiceCommandHandler.parse("rotate screen"))
        assertEquals(VoiceCommand.SetScale(ScaleMode.FILL), VoiceCommandHandler.parse("fill screen"))
        assertEquals(VoiceCommand.SetScale(ScaleMode.FIT), VoiceCommandHandler.parse("fit screen"))
        assertEquals(VoiceCommand.ToggleScale, VoiceCommandHandler.parse("toggle scale"))
    }

    @Test
    fun parsesShortcutDeepLinkFeatures() {
        assertEquals(
            VoiceCommand.Start(CaptureMode.FULL_MIRROR),
            VoiceCommandHandler.parseShortcutFeature("start_mirror")
        )
        assertEquals(
            VoiceCommand.Start(CaptureMode.APP_CAST),
            VoiceCommandHandler.parseShortcutFeature("start_cast")
        )
        assertEquals(VoiceCommand.Stop, VoiceCommandHandler.parseShortcutFeature("stop"))
        assertEquals(VoiceCommand.Rotate, VoiceCommandHandler.parseShortcutFeature("rotate"))
    }

    @Test
    fun returnsUnknownForEmptyOrUnrecognized() {
        assertEquals(VoiceCommand.Unknown, VoiceCommandHandler.parse(""))
        assertEquals(VoiceCommand.Unknown, VoiceCommandHandler.parse(null))
        assertEquals(VoiceCommand.Unknown, VoiceCommandHandler.parse("play some music"))
    }
}
