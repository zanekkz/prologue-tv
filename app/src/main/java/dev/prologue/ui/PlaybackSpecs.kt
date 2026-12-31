package dev.prologue.ui

import androidx.media3.common.C
import androidx.media3.common.Format

// Decoder input only. Neither display output nor receiver support is implied.
internal fun playbackSpecs(video: Format?, audio: Format?) = buildList {
    video?.let { v ->
        if (v.width > 0 && v.height > 0) {
            add(when {
                v.width >= 7680 && v.height >= 4320 -> "8K"
                v.width >= 3840 && v.height >= 2160 -> "4K"
                v.width == 1920 && v.height == 1080 -> "1080p"
                v.width == 1280 && v.height == 720 -> "720p"
                else -> "${v.width}×${v.height}"
            })
        }
        when (v.sampleMimeType) {
            "video/avc" -> add("H.264")
            "video/hevc" -> add("HEVC")
            "video/av01" -> add("AV1")
            "video/x-vnd.on2.vp9" -> add("VP9")
        }
        if (v.sampleMimeType == "video/dolby-vision") add("Dolby Vision")
        else when (v.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> add("HDR · PQ")
            C.COLOR_TRANSFER_HLG -> add("HDR · HLG")
            else -> Unit
        }
    }
    audio?.let { a ->
        when (a.sampleMimeType) {
            "audio/eac3-joc" -> add("Dolby Atmos")
            "audio/eac3" -> add("Dolby Digital Plus")
            "audio/ac3" -> add("Dolby Digital")
            "audio/true-hd" -> add("TrueHD")
            "audio/vnd.dts" -> add("DTS")
            "audio/vnd.dts.hd" -> add("DTS-HD")
            "audio/mp4a-latm" -> add("AAC")
            "audio/flac" -> add("FLAC")
            "audio/opus" -> add("Opus")
        }
        if (a.channelCount > 0) add("${a.channelCount} 声道")
    }
}
