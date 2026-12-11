package com.deskdeck.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

/** Icons a tile can use, stored in the layout by key. */
object TileIcons {
    val all: List<Pair<String, ImageVector>> = listOf(
        "apps" to Icons.Rounded.Apps,
        "web" to Icons.Rounded.Language,
        "video" to Icons.Rounded.SmartDisplay,
        "tv" to Icons.Rounded.Tv,
        "headset" to Icons.Rounded.HeadsetMic,
        "play_pause" to Icons.Rounded.PlayArrow,
        "pause" to Icons.Rounded.Pause,
        "skip_next" to Icons.Rounded.SkipNext,
        "skip_previous" to Icons.Rounded.SkipPrevious,
        "stop" to Icons.Rounded.Stop,
        "volume_up" to Icons.Rounded.VolumeUp,
        "volume_down" to Icons.Rounded.VolumeDown,
        "volume_off" to Icons.Rounded.VolumeOff,
        "mic" to Icons.Rounded.Mic,
        "mic_off" to Icons.Rounded.MicOff,
        "videocam" to Icons.Rounded.Videocam,
        "videocam_off" to Icons.Rounded.VideocamOff,
        "keyboard" to Icons.Rounded.Keyboard,
        "desktop" to Icons.Rounded.DesktopWindows,
        "computer" to Icons.Rounded.Computer,
        "terminal" to Icons.Rounded.Terminal,
        "code" to Icons.Rounded.Code,
        "mail" to Icons.Rounded.Mail,
        "chat" to Icons.Rounded.Chat,
        "call" to Icons.Rounded.Call,
        "music" to Icons.Rounded.MusicNote,
        "camera" to Icons.Rounded.PhotoCamera,
        "photo" to Icons.Rounded.Photo,
        "calendar" to Icons.Rounded.CalendarToday,
        "timer" to Icons.Rounded.Timer,
        "alarm" to Icons.Rounded.Alarm,
        "cloud" to Icons.Rounded.Cloud,
        "map" to Icons.Rounded.Place,
        "search" to Icons.Rounded.Search,
        "settings" to Icons.Rounded.Settings,
        "lock" to Icons.Rounded.Lock,
        "screenshot" to Icons.Rounded.Screenshot,
        "copy" to Icons.Rounded.ContentCopy,
        "paste" to Icons.Rounded.ContentPaste,
        "undo" to Icons.Rounded.Undo,
        "save" to Icons.Rounded.Save,
        "light" to Icons.Rounded.Lightbulb,
        "home" to Icons.Rounded.Home,
        "star" to Icons.Rounded.Star,
        "bolt" to Icons.Rounded.Bolt,
        "game" to Icons.Rounded.SportsEsports,
        "notes" to Icons.Rounded.EditNote,
    )
    private val map = all.toMap()
    fun get(key: String): ImageVector = map[key] ?: Icons.Rounded.Apps
}
