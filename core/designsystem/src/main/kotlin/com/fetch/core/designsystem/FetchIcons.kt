package com.fetch.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * A small hairline icon set (1.5px stroke on a 24 grid), drawn for Fetch in the
 * style of Feather/Lucide so every icon shares one weight with Geist.
 */
object FetchIcons {
    private fun icon(name: String, vararg paths: String, stroke: Float = 1.5f, full: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = if (full) SolidColor(Color.White) else null,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Star = icon("star", "M12 3.500l2.600 5.400 5.900.8-4.300 4.100 1 5.900L12 16.900l-5.200 2.800 1-5.900-4.300-4.100 5.900-.8z")
    val Calendar = icon("calendar", "M4 6h16v14H4z", "M4 10h16", "M8 3v4", "M16 3v4")
    val Heart = icon("heart", "M12 20.500C5 15.500 3 12 3 8.800A4.800 4.800 0 0 1 12 6.700A4.800 4.800 0 0 1 21 8.800C21 12 19 15.500 12 20.500z")
    val HeartFull = icon("heart-full", "M12 20.500C5 15.500 3 12 3 8.800A4.800 4.800 0 0 1 12 6.700A4.800 4.800 0 0 1 21 8.800C21 12 19 15.500 12 20.500z", full = true)
    val Flame = icon("flame", "M12 21a6 6 0 0 0 6-6c0-3.500-2.500-5-3-8-2 1-3 2.500-3 4.500C10.500 10.500 10 8.500 10.500 6 8 8 6 11 6 15a6 6 0 0 0 6 6z", "M12 21a2.500 2.500 0 0 0 2.500-2.600c0-1.500-1.500-2.400-2.500-3.900-1 1.500-2.500 2.400-2.500 3.900A2.500 2.500 0 0 0 12 21z")
    val Bookmark = icon("bookmark", "M6 4h12v16l-6-4-6 4z")
    val Forward = icon("forward", "M14 7l5 5-5 5", "M19 12H9a5 5 0 0 0-5 5v2")
    val Wand = icon("wand", "M5 19L15 9", "M17 3v4", "M15 5h4", "M20 11v3", "M18.500 12.500h3", "M8 4v3", "M6.500 5.500h3")
    val Eraser = icon("eraser", "M8 19l-4.500-4.500L13 5l6.500 6.500L12 19z", "M8 10l6.500 6.500", "M8 19h12")
    val Redo = icon("redo", "M16 5l4 4-4 4", "M20 9H10a5.500 5.500 0 0 0 0 11h5")
    val Letters = icon("letters", "M2.500 18L8 5l5.500 13", "M4.300 14h7.400", "M18 11.500a3.200 3.200 0 1 0 0 6.500a3.200 3.200 0 1 0 0-6.500z", "M21.200 11.500V18")
    val Brush = icon("brush", "M20 4c-5 1.500-9 5.500-11 9l2.500 2.500C15 13.500 19 9.500 20.500 4.500z", "M9 13c-2.500 0-4 1.500-4 3.500 0 1.500-.8 2.500-2 3 4 1.200 8.500.2 8.500-4")
    val Pen = icon("pen", "M4 20l1-4.500L16 4.500l3.500 3.500L8.500 19z", "M13.500 7l3.500 3.500")
    val Arrow = icon("arrow", "M5 19L19 5", "M10 5h9v9")
    val Marker = icon("marker", "M9 11l6-7 5 5-7 6z", "M9 11l-3 3 4 4 3-3", "M6 14l-3 6h5l2-2")
    val Glow = icon("glow", "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M12 2.500v2", "M12 19.500v2", "M2.500 12h2", "M19.500 12h2", "M5.300 5.300l1.400 1.400", "M17.300 17.300l1.400 1.400", "M18.700 5.300l-1.400 1.400", "M6.700 17.300l-1.400 1.400")
    val Fill = icon("fill", "M11 3l8 8-7.500 7.500L4 11z", "M4.500 11.500h14", "M20.500 15.500s-1.500 2-1.500 3.200a1.500 1.500 0 0 0 3 0c0-1.200-1.500-3.200-1.500-3.200z")
    val Dropper = icon("dropper", "M14 6l4 4", "M15.500 7.500L7 16l-3.500 4.500L8 17l8.500-8.500", "M16 8l2.500-2.500a2 2 0 0 0-2.800-2.800L13 5.500")
    val Frame = icon("frame", "M4 4h16v16H4z", "M7 7h10v8H7z")
    val AlignLeft = icon("align_left", "M4 6h16", "M4 11h10", "M4 16h13")
    val AlignMiddle = icon("align_middle", "M4 6h16", "M7 11h10", "M5.500 16h13")
    val AlignRight = icon("align_right", "M4 6h16", "M10 11h10", "M7 16h13")
    val Undo = icon("undo", "M8 5L4 9l4 4", "M4 9h10a5.500 5.500 0 0 1 0 11H9")
    val Game = icon("game", "M4 4h16v16H4z", "M8.500 8.500v.01", "M15.500 8.500v.01", "M12 12v.01", "M8.500 15.500v.01", "M15.500 15.500v.01")
    val Music = icon("music", "M9 18V6l10-2v12", "M6.500 15.500a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5z", "M16.500 13.500a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5z")
    val Folder = icon("folder", "M3 6a1 1 0 0 1 1-1h5l2 2.500h9a1 1 0 0 1 1 1V18a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z")
    val Tiles = icon("tiles", "M4 4h6.500v6.500H4z", "M13.500 4H20v6.500h-6.500z", "M4 13.500h6.500V20H4z", "M13.500 13.500H20V20h-6.500z")
    val Rows = icon("rows", "M4 6h.01", "M8 6h12", "M4 12h.01", "M8 12h12", "M4 18h.01", "M8 18h12")
    val File = icon("file", "M6 3h8l4 4v14H6z", "M14 3v4h4")
    val Crop = icon("crop", "M7 2v15h15", "M2 7h15v15")
    val Record = icon("record", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M12 8.500a3.500 3.500 0 1 0 0 7a3.500 3.500 0 1 0 0-7z")
    val Bot = icon("bot", "M6 9h12a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z", "M12 9V5.500", "M12 3.500v.01", "M9 14v1", "M15 14v1", "M2 13.500v2", "M22 13.500v2")
    val Palette = icon("palette", "M12 3a9 9 0 1 0 0 18c1.300 0 2-.9 2-1.900 0-1.400-1-1.700-1-2.900 0-.9.7-1.700 1.700-1.700H17a4 4 0 0 0 4-4C21 6.200 17 3 12 3z", "M7.500 11.500v.01", "M10 7.500v.01", "M14.500 7.500v.01")
    val Poll = icon("poll", "M5 6h14", "M5 12h9", "M5 18h5")
    val Sticker = icon("sticker", "M20 13V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h7z", "M13 20v-5a2 2 0 0 1 2-2h5")
    val Crown = icon("crown", "M4 17L3 7l5 4 4-6 4 6 5-4-1 10z", "M4 20h16")
    val Plus = icon("plus", "M12 5v14M5 12h14")
    val Back = icon("back", "M19 12H5", "M11 18l-6-6 6-6")
    val Send = icon("send", "M21 3L10 14", "M21 3l-6.5 18-4.5-7-7-4.5z")
    val Search = icon("search", "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M20 20l-4-4")
    val Messages = icon("messages", "M20 15a2 2 0 0 1-2 2H8l-4 4V6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2z")
    val Servers = icon("servers", "M4 4h16v6H4z", "M4 14h16v6H4z", "M8 7h.01", "M8 17h.01")
    val Phone = icon("phone", "M5 4h3.5l2 5-2.4 1.5a11 11 0 0 0 5.4 5.4L15 13.5l5 2V19a2 2 0 0 1-2 2A15 15 0 0 1 3 6a2 2 0 0 1 2-2z")
    val Users = icon("users", "M16 20v-1.5a3.5 3.5 0 0 0-3.5-3.5h-5A3.5 3.5 0 0 0 4 18.5V20", "M10 4a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z", "M20 20v-1.5a3.5 3.5 0 0 0-2.5-3.35", "M15.5 4.15a3.5 3.5 0 0 1 0 6.7")
    val User = icon("user", "M19 20v-1.5a3.5 3.5 0 0 0-3.5-3.5h-7A3.5 3.5 0 0 0 5 18.5V20", "M12 4a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z")
    val UserPlus = icon("user_plus", "M15 20v-1.5a3.5 3.5 0 0 0-3.5-3.5h-5A3.5 3.5 0 0 0 3 18.5V20", "M9 4a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z", "M19 8v6", "M22 11h-6")
    val Sliders = icon("sliders", "M5 20v-7", "M5 9V4", "M12 20v-9", "M12 7V4", "M19 20v-5", "M19 11V4", "M3 13h4", "M10 7h4", "M17 15h4")
    val Power = icon("power", "M12 3v9", "M7 6.5a7.5 7.5 0 1 0 10 0")
    val Lock = icon("lock", "M6 11h12v9H6z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Shield = icon("shield", "M12 21s7-3.5 7-9V6l-7-3-7 3v6c0 5.5 7 9 7 9z", "M9.5 12l1.8 1.8 3.2-3.6")
    val Qr = icon("qr", "M4 4h6v6H4z", "M14 4h6v6h-6z", "M4 14h6v6H4z", "M14 14h2.5v2.5H14z", "M19.5 14v.01", "M14 19.5v.01", "M19 19h1v1h-1z")
    val Scan = icon("scan", "M4 8V6a2 2 0 0 1 2-2h2", "M16 4h2a2 2 0 0 1 2 2v2", "M20 16v2a2 2 0 0 1-2 2h-2", "M8 20H6a2 2 0 0 1-2-2v-2", "M7 12h10")
    val Copy = icon("copy", "M9 9h11v11H9z", "M5 15H4V4h11v1")
    val Share = icon("share", "M5 12v7a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-7", "M16 7l-4-4-4 4", "M12 3v12")
    val Mic = icon("mic", "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z", "M18.5 11a6.5 6.5 0 0 1-13 0", "M12 17.5V21")
    val MicOff = icon("mic_off", "M9 5.5V12a3 3 0 0 0 5 2.2", "M15 10V6a3 3 0 0 0-5.7-1.3", "M18.5 11a6.5 6.5 0 0 1-.9 3.3", "M5.5 11a6.5 6.5 0 0 0 9.6 5.7", "M12 17.5V21", "M4 3l16 18")
    val Video = icon("video", "M3 7h12v10H3z", "M15 11l6-3.5v9L15 13")
    val Film = icon("film", "M4 5h16v14H4z", "M8 5v14", "M16 5v14", "M4 9.700h4", "M4 14.300h4", "M16 9.700h4", "M16 14.300h4")
    val Scissors = icon("scissors", "M6 3.500a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5z", "M6 15.500a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5z", "M8 7.500L20 18", "M8 16.500L20 6")
    val VideoOff = icon("video_off", "M7.5 7H15v7.5", "M15 11l6-3.5v9l-3.5-2", "M13.5 17H3V7h1.5", "M4 3l16 18")
    val ScreenShare = icon("screen_share", "M3 5h18v12H3z", "M9 21h6", "M12 14V8.5", "M9.5 11L12 8.5 14.5 11")
    val HangUp = icon("hang_up", "M3 14.5c-.6-1.6 1-3.6 3.6-4.7a14 14 0 0 1 10.8 0c2.600 1.100 4.200 3.100 3.600 4.700l-.4 1.200a1 1 0 0 1-1.200.6l-3.200-.8a1 1 0 0 1-.7-.9l-.2-2a11 11 0 0 0-6.600 0l-.2 2a1 1 0 0 1-.7.9l-3.200.8a1 1 0 0 1-1.200-.6z")
    val Earpiece = icon("earpiece", "M8 3h8a1.500 1.500 0 0 1 1.500 1.500v15A1.500 1.500 0 0 1 16 21H8a1.500 1.500 0 0 1-1.500-1.500v-15A1.500 1.500 0 0 1 8 3z", "M10.500 6h3")
    val Headphones = icon("headphones", "M4 15v-3a8 8 0 0 1 16 0v3", "M4 14h3v6H5.500A1.500 1.500 0 0 1 4 18.500z", "M20 14h-3v6h1.500a1.500 1.500 0 0 0 1.500-1.500z")
    val Bluetooth = icon("bluetooth", "M7 7.500l10 9-5 4.500V3l5 4.500-10 9")
    val Flip = icon("flip", "M4 10a8 8 0 0 1 14-3.500L20 9", "M20 4v5h-5", "M20 14a8 8 0 0 1-14 3.500L4 15", "M4 20v-5h5")
    val CallIn = icon("call_in", "M18 6L7 17", "M7 8.500V17h8.500")
    val CallOut = icon("call_out", "M6 18L17 7", "M8.500 7H17v8.500")
    val Paperclip = icon("paperclip", "M20.5 11.5l-8.6 8.6a5.5 5.5 0 0 1-7.8-7.8l8.6-8.6a3.7 3.7 0 0 1 5.2 5.2l-8.6 8.6a1.8 1.8 0 0 1-2.6-2.6l7.9-7.9")
    val Image = icon("image", "M4 4h16v16H4z", "M9 8a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z", "M20 15l-5-5L4 20")
    val Check = icon("check", "M20 6L9 17l-5-5")
    val CheckDouble = icon("check_double", "M17 7L7 17l-4-4", "M22 7L12 17l-1.5-1.5")
    val Clock = icon("clock", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M12 7v5l3 2")
    val Timer = icon("timer", "M10 2h4", "M12 13l3-3", "M12 6a8 8 0 1 0 0 16a8 8 0 1 0 0-16z")
    val Close = icon("close", "M18 6L6 18", "M6 6l12 12")
    val Expand = icon("expand", "M14 4h6v6", "M20 4l-7 7", "M10 20H4v-6", "M4 20l7-7")
    val Reply = icon("reply", "M9 16l-5-5 5-5", "M20 19v-2a6 6 0 0 0-6-6H4")
    val Edit = icon("edit", "M16.5 3.5a2.1 2.1 0 0 1 3 3L8 18l-4 1 1-4z")
    val Trash = icon("trash", "M4 7h16", "M18 7l-1 13H7L6 7", "M10 11v5", "M14 11v5", "M9 7V4h6v3")
    val Smile = icon("smile", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M8.5 14s1.3 2 3.5 2 3.5-2 3.5-2", "M9 9.5h.01", "M15 9.5h.01")
    val Thread = icon("thread", "M5 4v9a4 4 0 0 0 4 4h11", "M16 13l4 4-4 4")
    val More = icon("more", "M12 5h.01", "M12 12h.01", "M12 19h.01", stroke = 2.4f)
    val Bell = icon("bell", "M18 9a6 6 0 0 0-12 0c0 6.5-3 8-3 8h18s-3-1.5-3-8", "M13.7 20a2 2 0 0 1-3.4 0")
    val BellOff = icon("bell_off", "M18 9a6 6 0 0 0-10.9-3.5", "M6 9c0 6.5-3 8-3 8h14", "M13.7 20a2 2 0 0 1-3.4 0", "M3 3l18 18")
    val Contrast = icon("contrast", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M12 3v18", "M12 8h5", "M12 12h6.5", "M12 16h5")
    val Relay = icon("relay", "M5 19a10 10 0 0 1 0-14", "M8 16a6 6 0 0 1 0-8", "M16 8a6 6 0 0 1 0 8", "M19 5a10 10 0 0 1 0 14", "M12 10.5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z")
    val Storage = icon("storage", "M12 3c4.4 0 8 1.3 8 3s-3.6 3-8 3-8-1.3-8-3 3.6-3 8-3z", "M20 12c0 1.7-3.6 3-8 3s-8-1.3-8-3", "M4 6v12c0 1.7 3.6 3 8 3s8-1.3 8-3V6")
    val Info = icon("info", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M12 16v-4.5", "M12 8h.01")
    val Leave = icon("leave", "M9 20H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1h4", "M16 16l4-4-4-4", "M20 12H9")
    val Key = icon("key", "M8 11a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M10.8 12.2L20 3", "M15.5 7.5l2.5 2.5", "M18 5l2.5 2.5")
    val Play = icon("play", "M7 4.5l12 7.5-12 7.5z")
    val Pause = icon("pause", "M7 5h3v14H7z", "M14 5h3v14h-3z")
    val ChevronRight = icon("chevron_right", "M9 18l6-6-6-6")
    val ChevronDown = icon("chevron_down", "M6 9l6 6 6-6")
    val Pin = icon("pin", "M12 16v5", "M6 16h12", "M8 16l1.5-6V4h5v6L16 16", "M7 4h10")
    val Mute = icon("mute", "M11 5L6 9H3v6h3l5 4z", "M22 9l-6 6", "M16 9l6 6")
    val Computer = icon("computer", "M5 5h14a1 1 0 0 1 1 1v9H4V6a1 1 0 0 1 1-1z", "M2 19h20", "M4 15l-2 4", "M20 15l2 4")
    val Refresh = icon("refresh", "M20 12a8 8 0 1 1-2.6-5.9L20 8.5", "M20 3.5v5h-5")
    val Eye = icon("eye", "M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z", "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val Camera = icon("camera", "M4 8h3l2-3h6l2 3h3v11H4z", "M12 10a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z")
    val Flash = icon("flash", "M13 3L5 14h6l-1 7 8-11h-6z")
    val FlashOff = icon("flash_off", "M9.500 7.800L13 3l-1 7h6l-2.200 3", "M13.500 16.200L10 21l1-7H5l2.700-3.700", "M4 3l16 18")
    val Hash = icon("hash", "M5 9h14", "M5 15h14", "M10 4L8 20", "M16 4l-2 16")
    val Volume = icon("volume", "M11 5L6 9H3v6h3l5 4z", "M15.5 8.5a5 5 0 0 1 0 7", "M18.5 5.5a9 9 0 0 1 0 13")
    val Download = icon("download", "M12 4v11", "M7 10l5 5 5-5", "M5 20h14")
    val Upload = icon("upload", "M12 20V9", "M7 14l5-5 5 5", "M5 4h14")
    val Fingerprint = icon(
        "fingerprint",
        "M7 18.5c1.2-1.8 2-4 2-6.5a3 3 0 0 1 6 0c0 1-.1 2-.3 3",
        "M12 12c0 3.5-1 6.5-3 9",
        "M17.5 19c.6-2 1-4.4 1-7a6.5 6.5 0 0 0-11-4.7",
        "M5.5 15c.6-1 1-2 1-3 0-.8.1-1.5.4-2.2",
        "M14.5 20.5c.4-.8.7-1.6 1-2.5",
    )
}
