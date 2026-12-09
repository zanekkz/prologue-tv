package dev.prologue.v2.playback

import android.view.KeyEvent

internal enum class VideoRemoteAction { Controls, Episodes, Rewind, Forward, Toggle }

internal fun videoRemoteAction(key: Int): VideoRemoteAction? = when (key) {
    KeyEvent.KEYCODE_DPAD_DOWN -> VideoRemoteAction.Controls
    KeyEvent.KEYCODE_DPAD_UP -> VideoRemoteAction.Episodes
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> VideoRemoteAction.Rewind
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> VideoRemoteAction.Forward
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> VideoRemoteAction.Toggle
    else -> null
}

internal enum class VideoWait { Opening, Seeking, Buffering }

internal fun videoWait(
    opening: Boolean, buffering: Boolean, playing: Boolean, seekPending: Boolean, failed: Boolean,
): VideoWait? = when {
    failed -> null
    opening -> VideoWait.Opening
    buffering && seekPending -> VideoWait.Seeking
    buffering && playing -> VideoWait.Buffering
    else -> null
}
