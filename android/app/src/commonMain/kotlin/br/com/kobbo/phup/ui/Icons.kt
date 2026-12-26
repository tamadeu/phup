package br.com.kobbo.phup.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Ícones de traço do Phup, em uma grade de 24 por 24. */
object PhupIcons {
    private const val CHAT = "M4 5h16v11H11l-5 4v-4H4z"
    private const val PHONE = "M5 4h4l2 5-2.5 1.7a12 12 0 0 0 4.8 4.8L15 13l5 2v4a1.5 1.5 0 0 1-1.5 1.5" +
        "C10.5 20.5 3.5 13.5 3.5 5.5A1.5 1.5 0 0 1 5 4z"
    private const val PERSON = "M8 8a4 4 0 1 0 8 0a4 4 0 1 0-8 0M4 20.5c1-4.500 4-6 8-6s7 1.500 8 6z"
    private const val STAR = "M12 3.500l2.600 5.400 5.900 .8-4.300 4.100 1 5.900-5.200-2.800-5.200 2.800 1-5.900-4.300-4.100 5.900-.8z"

    val Chat = icon(CHAT)
    val ChatFilled = icon(CHAT, filled = true)
    val Moments = icon("M8.5 12a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0M12 3a9 9 0 0 1 9 9M18 18.700A9 9 0 0 1 5 17.600M3 12a9 9 0 0 1 4-7.500")
    val Phone = icon(PHONE)
    val PhoneFilled = icon(PHONE, filled = true)
    val Person = icon(PERSON)
    val PersonFilled = icon(PERSON, filled = true)
    val Camera = icon("M3 8h4l2-3h6l2 3h4v11H3zM8.500 13a3.500 3.500 0 1 0 7 0a3.500 3.500 0 1 0-7 0")
    val Search = icon("M4.500 11a6.500 6.500 0 1 0 13 0a6.500 6.500 0 1 0-13 0M16 16l4.500 4.500")
    val Back = icon("M15 5l-7 7 7 7")
    val Down = icon("M5 9l7 7 7-7")
    val Chevron = icon("M9 5l7 7-7 7")
    val Plus = icon("M12 5v14M5 12h14")
    val Mic = icon("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5.500 11a6.500 6.500 0 0 0 13 0M12 17.500V21")
    val MicOff = icon("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5.500 11a6.500 6.500 0 0 0 13 0M12 17.500V21M4 4l16 16")
    val Send = icon("M4 12l16-8-6 16-3-7z")
    val Video = icon("M3 7h12v10H3zM15 11l6-4v10l-6-4z")
    val VideoOff = icon("M3 7h12v10H3zM15 11l6-4v10l-6-4zM4 4l16 16")
    val Flip = icon("M4 11a8 8 0 0 1 14-4.500l2 2M20 5v4.500h-4.500M20 13a8 8 0 0 1-14 4.500l-2-2M4 19v-4.500h4.500")
    val Speaker = icon("M4 9h4l5-4v14l-5-4H4zM16.500 9a4 4 0 0 1 0 6M19 6.500a8 8 0 0 1 0 11")
    val Play = icon("M8 5l11 7-11 7z", filled = true)
    val Pause = icon("M7 5h3v14H7zM14 5h3v14h-3z", filled = true)
    val Ticks = icon("M3 13l4 4 7-9M11 16l1 1 8-9")
    val Close = icon("M6 6l12 12M18 6L6 18")
    val Pencil = icon("M4 20l1-4L16 5l3 3L8 19zM14 7l3 3")
    val People = icon("M6 8a3 3 0 1 0 6 0a3 3 0 1 0-6 0M3 19c0-7 12-7 12 0zM16 5.500a3 3 0 0 1 0 5M18 19h3c0-3-1.500-5-4-5.500")
    val Download = icon("M12 4v11M7 11l5 5 5-5M5 20h14")
    val Reply = icon("M10 6l-6 6 6 6M4 12h9a7 7 0 0 1 7 7")
    val Copy = icon("M9 9h11v11H9zM5 15H4V4h11v1")
    val Trash = icon("M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13M10.500 11v5M13.500 11v5")
    val File = icon("M6 3h8l5 5v13H6zM14 3v5h5")
    val Link = icon("M10 14a4 4 0 0 0 5.700 0l3-3a4 4 0 0 0-5.700-5.700l-1.500 1.500M14 10a4 4 0 0 0-5.700 0l-3 3a4 4 0 0 0 5.700 5.700l1.500-1.500")
    val Smile = icon("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18zM8 14c1.500 3 6.500 3 8 0M9 9.500v.1M15 9.500v.1")
    val Keyboard = icon("M3 6h18v12H3zM7 10v.1M11 10v.1M15 10v.1M8 14.500h8")
    val Erase = icon("M9 5h12v14H9l-6-7zM12.500 9.500l5 5M17.500 9.500l-5 5")
    val Pin = icon("M12 21c-4-4.500-7-7.500-7-11a7 7 0 0 1 14 0c0 3.500-3 6.500-7 11zM9.500 10a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0")
    val Thumbtack = icon("M9 4h6l-.8 6 3.300 3.500h-11L9.800 10zM12 13.500V21")
    val Lists = icon("M9 6h11M9 12h11M9 18h11M4.500 6v.1M4.500 12v.1M4.500 18v.1")
    val Target = icon("M6 12a6 6 0 1 0 12 0a6 6 0 1 0-12 0M12 2.500v3.500M12 18v3.500M2.500 12h3.500M18 12h3.500M12 12v.1")
    val Gallery = icon("M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M14.500 9v.1")
    val Tick = icon("M5 13l4.500 4.500L19 7")
    val Clock = icon("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18zM12 7v5l3 2")
    val Alert = icon("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18zM12 7.500v5.500M12 16.500v.1")
    val Exit = icon("M10 4H5v16h5M14 8l4 4-4 4M18 12H9")
    val More = icon("M5 10.200a1.800 1.800 0 1 0 0 3.600a1.800 1.800 0 1 0 0-3.600zM12 10.200a1.800 1.800 0 1 0 0 3.600a1.800 1.800 0 1 0 0-3.600zM19 10.200a1.800 1.800 0 1 0 0 3.600a1.800 1.800 0 1 0 0-3.600z", filled = true)
    val Shield = icon("M12 3l8 3v6c0 5-3.500 8-8 9-4.500-1-8-4-8-9V6zM8.500 12l2.500 2.500 4.500-5")
    val Bell = icon("M6 17V11a6 6 0 0 1 12 0v6l1.500 1.500h-15zM10 21h4")
    val BellOff = icon("M6 17V11a6 6 0 0 1 12 0v6l1.500 1.500h-15zM10 21h4M4 4l16 16")
    val Star = icon(STAR)
    val StarFilled = icon(STAR, filled = true)
    val Palette = icon("M12 3a9 9 0 1 0 0 18c2 0 2-1.500 1.500-2.500-.6-1.500 .5-2.500 2-2.500H18a3 3 0 0 0 3-3c0-5.500-4-10-9-10zM7.500 11.500v.1M10.500 7.500v.1M15 8v.1")
    val Storage = icon("M4 7c0-4 16-4 16 0v10c0 4-16 4-16 0zM4 7c0 4 16 4 16 0M4 12c0 4 16 4 16 0")
    val Code = icon("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2.500v2.500M20 14v.1M14 20v.1M17.500 20H20v-2.500")
    val Help = icon("M9.500 9.500a2.500 2.500 0 1 1 3.500 2.300c-.7 .3-1 .9-1 1.700M12 16.500v.1M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z")

    private fun icon(path: String, filled: Boolean = false): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}
