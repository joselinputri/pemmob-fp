package id.its.lumi.core

import android.content.Context
import android.graphics.Typeface

/**
 * Palet "Ocean dew" (netral gender): dasar putih, biru embun, aksen peach/butter/mint/lilac.
 * Setiap pasangan teks/latar sudah diuji >= 5:1 (lihat qa/QA-REPORT.md).
 */
object C {
    val BG = 0xFFFFFFFF.toInt()
    val BAND = 0xFFE5EFF6.toInt()        // biru embun (pita atas)
    val TINT = 0xFFF2F7FA.toInt()
    val LINE = 0xFFD8E4EE.toInt()
    val INK = 0xFF1C2A36.toInt()
    val MUTED = 0xFF546474.toInt()
    val PRIMARY = 0xFF2C5C86.toInt()     // putih di atasnya 7.0:1
    val PRIMARY_STRONG = 0xFF1F4A70.toInt()
    val LILAC_BG = 0xFFEEEBFB.toInt()
    val LILAC_FG = 0xFF4E4793.toInt()
    val LILAC = 0xFFC9C3F2.toInt()       // dekoratif
    val BUTTER = 0xFFFFE08A.toInt()      // tubuh karakter Lumi
    val BUTTER_DEEP = 0xFFF5C04E.toInt()
    val BUTTER_BG = 0xFFFFF3D1.toInt()
    val PEACH_BG = 0xFFFFE9DC.toInt()
    val BLUSH = 0xFFFFB8B0.toInt()       // pipi karakter, dekoratif
    val SAFE_FG = 0xFF2D6A4F.toInt()
    val SAFE_BG = 0xFFE6F3EA.toInt()
    val WARN_FG = 0xFF875300.toInt()
    val WARN_BG = 0xFFFFF2D6.toInt()
    val DANGER = 0xFFB3261E.toInt()      // putih di atasnya 6.5:1
    val DANGER_DEEP = 0xFF7A1410.toInt()
}

object Motion {
    const val FAST = 160L
    const val BASE = 260L
    const val SLOW = 420L
    const val STAGGER = 55L
}

object Fonts {
    lateinit var regular: Typeface
    lateinit var bold: Typeface
    lateinit var icons: Typeface

    fun load(ctx: Context) {
        regular = Typeface.createFromAsset(ctx.assets, "fonts/nunito_medium.ttf")
        bold = Typeface.createFromAsset(ctx.assets, "fonts/nunito_extrabold.ttf")
        icons = Typeface.createFromAsset(ctx.assets, "fonts/icons.ttf")
    }
}

/** Ikon Material Rounded (subset 57 ikon, 9 KB). Nama = nama ikon Material. */
object Ic {
    const val HOME = "\uE88A"
    const val MAP = "\uE55B"
    const val SPA = "\uEB4C"
    const val SUPPORT = "\uEF73"
    const val PERSON = "\uE7FD"
    const val SOS = "\uEBF7"
    const val CALL = "\uE0B0"
    const val SHARE_LOCATION = "\uF05F"
    const val CLOSE = "\uE5CD"
    const val MIC = "\uE029"
    const val MIC_OFF = "\uE02B"
    const val MIC_NONE = "\uE02A"
    const val LOCK = "\uE897"
    const val EDIT_NOTE = "\uE745"
    const val SELF_IMPROVEMENT = "\uEA78"
    const val AIR = "\uEFD8"
    const val ALT_ROUTE = "\uF184"
    const val TIMER = "\uE425"
    const val ADD_LOCATION_ALT = "\uEF3A"
    const val REPORT = "\uE160"
    const val FRONT_HAND = "\uE769"
    const val LIGHTBULB = "\uE0F0"
    const val CAR_CRASH = "\uEBF2"
    const val WATER = "\uF084"
    const val INFO = "\uE88E"
    const val VERIFIED = "\uEF76"
    const val HELP_OUTLINE = "\uE8FD"
    const val ARROW_BACK = "\uE5C4"
    const val CHEVRON_RIGHT = "\uE5CC"
    const val DIRECTIONS = "\uE52E"
    const val ADD = "\uE145"
    const val DELETE_FOREVER = "\uE92B"
    const val CHAT = "\uE0B7"
    const val LINK = "\uE157"
    const val SEARCH = "\uE8B6"
    const val LOCAL_POLICE = "\uEF56"
    const val FIRE_TRUCK = "\uF8F2"
    const val LOCAL_HOSPITAL = "\uE548"
    const val PLACE = "\uE55F"
    const val PHONE_IN_TALK = "\uE61D"
    const val CALL_END = "\uE0B1"
    const val VOLUME_UP = "\uE050"
    const val VOLUME_OFF = "\uE04F"
    const val GRAPHIC_EQ = "\uE1B8"
    const val CHECK_CIRCLE = "\uE86C"
    const val PHOTO_CAMERA = "\uE412"
    const val SENTIMENT_VERY_DISSATISFIED = "\uE814"
    const val SENTIMENT_DISSATISFIED = "\uE811"
    const val SENTIMENT_NEUTRAL = "\uE812"
    const val SENTIMENT_SATISFIED = "\uE813"
    const val SENTIMENT_VERY_SATISFIED = "\uE815"
    const val FAVORITE = "\uE87D"
    const val SCHEDULE = "\uE8B5"
    const val PLAY_ARROW = "\uE037"
    const val STOP = "\uE047"
    const val KEYBOARD_VOICE = "\uE31D"
    const val NOTIFICATIONS_OFF = "\uE7F6"
    const val DIALPAD = "\uE0BC"
}
