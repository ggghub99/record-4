package com.example.data.model

enum class VideoResolution(val label: String, val width: Int, val height: Int, val description: String) {
    FULL_HD("1080p Full HD", 1080, 1920, "Crisp high definition for crisp gaming and app demos"),
    HD("720p HD", 720, 1280, "Balanced quality and smaller file size"),
    SD("480p SD", 480, 854, "Compact file size, ideal for fast sharing"),
    NATIVE("Match Screen", 0, 0, "Uses the exact native display resolution of your device");

    companion object {
        fun fromName(name: String?): VideoResolution {
            return entries.firstOrNull { it.name == name } ?: FULL_HD
        }
    }
}

enum class VideoFps(val fps: Int, val label: String) {
    FPS_60(60, "60 FPS (Ultra Smooth)"),
    FPS_30(30, "30 FPS (Standard)"),
    FPS_24(24, "24 FPS (Cinematic)");

    companion object {
        fun fromFps(fps: Int): VideoFps {
            return entries.firstOrNull { it.fps == fps } ?: FPS_30
        }
    }
}

enum class VideoBitrate(val bitrateBps: Int, val label: String) {
    BITRATE_16M(16_000_000, "16 Mbps (Highest Quality)"),
    BITRATE_12M(12_000_000, "12 Mbps (High Quality)"),
    BITRATE_8M(8_000_000, "8 Mbps (Recommended)"),
    BITRATE_4M(4_000_000, "4 Mbps (Low Size)");

    companion object {
        fun fromBitrate(bitrate: Int): VideoBitrate {
            return entries.firstOrNull { it.bitrateBps == bitrate } ?: BITRATE_8M
        }
    }
}

enum class AudioSourceOption(val label: String, val hasMic: Boolean) {
    MIC("Microphone Audio", true),
    MUTE("No Audio (Muted)", false);

    companion object {
        fun fromName(name: String?): AudioSourceOption {
            return entries.firstOrNull { it.name == name } ?: MIC
        }
    }
}

data class RecordSettings(
    val resolution: VideoResolution = VideoResolution.FULL_HD,
    val fps: VideoFps = VideoFps.FPS_30,
    val bitrate: VideoBitrate = VideoBitrate.BITRATE_8M,
    val audioSource: AudioSourceOption = AudioSourceOption.MIC,
    val countdownSeconds: Int = 3,
    val shakeToStop: Boolean = true,
    val stopOnScreenOff: Boolean = true,
    val autoHideFloatingBubble: Boolean = false
)
