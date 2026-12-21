package com.streamyourphone.control

import com.streamyourphone.capture.CaptureMode
import com.streamyourphone.capture.ScaleMode

sealed class VoiceCommand {
    data class Start(val mode: CaptureMode? = null) : VoiceCommand()
    data object Stop : VoiceCommand()
    data class SetMode(val mode: CaptureMode) : VoiceCommand()
    data object ToggleMode : VoiceCommand()
    data object Rotate : VoiceCommand()
    data class SetScale(val scaleMode: ScaleMode) : VoiceCommand()
    data object ToggleScale : VoiceCommand()
    data object Unknown : VoiceCommand()
}

/**
 * Pure Kotlin parser that maps spoken phrases or Assistant shortcut parameters
 * into strongly typed [VoiceCommand] actions.
 */
object VoiceCommandHandler {

    fun parse(rawTranscript: String?): VoiceCommand {
        val text = rawTranscript
            ?.trim()
            ?.lowercase()
            ?.replace(Regex("[^a-z0-9\\s]"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?: return VoiceCommand.Unknown

        if (text.isBlank()) return VoiceCommand.Unknown

        // Stop commands take priority so phrases like "stop mirroring" never start capture.
        if (containsAny(text, "stop", "end stream", "end mirror", "end cast", "turn off", "disconnect", "cancel")) {
            return VoiceCommand.Stop
        }

        if (containsAny(text, "rotate", "turn screen", "flip orientation", "landscape", "portrait")) {
            return VoiceCommand.Rotate
        }

        if (containsAny(text, "fill screen", "zoom in", "crop")) {
            return VoiceCommand.SetScale(ScaleMode.FILL)
        }
        if (containsAny(text, "fit screen", "letterbox", "original size", "show all")) {
            return VoiceCommand.SetScale(ScaleMode.FIT)
        }
        if (containsAny(text, "toggle scale", "switch scale", "change scale")) {
            return VoiceCommand.ToggleScale
        }

        val mentionsCast = containsAny(text, "cast", "single app", "app mode")
        val mentionsMirror = containsAny(text, "mirror", "full screen", "entire screen", "mirror mode")
        val mentionsStart = containsAny(text, "start", "begin", "resume", "share", "stream", "open")

        if (containsAny(text, "switch mode", "toggle mode", "change mode")) {
            return VoiceCommand.ToggleMode
        }

        if (mentionsStart) {
            return when {
                mentionsCast -> VoiceCommand.Start(CaptureMode.APP_CAST)
                mentionsMirror -> VoiceCommand.Start(CaptureMode.FULL_MIRROR)
                else -> VoiceCommand.Start(mode = null)
            }
        }

        if (mentionsCast) return VoiceCommand.SetMode(CaptureMode.APP_CAST)
        if (mentionsMirror) return VoiceCommand.SetMode(CaptureMode.FULL_MIRROR)

        return VoiceCommand.Unknown
    }

    fun parseShortcutFeature(feature: String?): VoiceCommand =
        when (feature?.trim()?.lowercase()) {
            "start_mirror", "mirror" -> VoiceCommand.Start(CaptureMode.FULL_MIRROR)
            "start_cast", "cast" -> VoiceCommand.Start(CaptureMode.APP_CAST)
            "start" -> VoiceCommand.Start(null)
            "stop", "stop_stream" -> VoiceCommand.Stop
            "rotate" -> VoiceCommand.Rotate
            "fit" -> VoiceCommand.SetScale(ScaleMode.FIT)
            "fill" -> VoiceCommand.SetScale(ScaleMode.FILL)
            else -> parse(feature)
        }

    private fun containsAny(text: String, vararg phrases: String): Boolean =
        phrases.any { text.contains(it) }
}
