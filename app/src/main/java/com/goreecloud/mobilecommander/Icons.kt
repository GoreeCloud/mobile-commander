package com.goreecloud.mobilecommander

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** One family of line icons, drawn for this app on a 24-unit grid with a 2-unit stroke. */
internal object Icons {
    private fun icon(name: String, path: String, width: Float = 2f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

    /** A rounded box and a circle, written as path data. */
    private fun box(x: Float, y: Float, w: Float, h: Float, r: Float) =
        "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}h${2 * r - w}a$r $r 0 0 1 ${-r} ${-r}v${2 * r - h}a$r $r 0 0 1 $r ${-r}z"
    private fun ring(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    val battery = icon("battery", box(2.5f, 7f, 16f, 10f, 3f) + "M21.5 10.5v3M6 10.5v3M9.5 10.5v3")
    val storage = icon("storage", box(3f, 4f, 18f, 7f, 2.5f) + box(3f, 13f, 18f, 7f, 2.5f) + "M7 7.5h.01M7 16.5h.01")
    val device = icon("device", box(6.5f, 2.5f, 11f, 19f, 3f) + "M10.5 18h3")
    val limits = icon("limits", "M20 14.5A8.5 8.5 0 1 1 9.5 4a7 7 0 0 0 10.5 10.5z")
    val timer = icon("timer", ring(12f, 13f, 8f) + "M12 9v4l2.5 2M9.5 2.5h5")
    val approve = icon("approve", "M6 17c1-2 1-3.5 1-5a5 5 0 0 1 10 0c0 1 0 2-0.2 3M12 12c0 4-1 6.5-2.5 9M15.5 18c-0.3 1-0.6 2-1 3M4 13c0.3-6 3.5-9 8-9 4 0 7 2.5 8 7")
    val more = icon("more", "M5 9l7 7 7-7")
    val next = icon("next", "M9 5l7 7-7 7")
    val back = icon("back", "M20 12H4M11 5l-7 7 7 7")
    val leaves = icon("leaves", "M8 16L18 6M10 6h8v8")
    val file = icon("file", "M14 2.5H7.5a2.5 2.5 0 0 0-2.5 2.5v14a2.5 2.5 0 0 0 2.5 2.5h9a2.5 2.5 0 0 0 2.5-2.5V7.5zM14 2.5v5h5")
    val hub = icon("hub", box(3f, 12f, 18f, 8f, 2.5f) + "M7 16h.01M11 16h3M8 8a5.7 5.7 0 0 1 8 0M5.5 5a9.3 9.3 0 0 1 13 0")
    val screenshot = icon("screenshot", "M3 8V5.5A2.5 2.5 0 0 1 5.5 3H8M16 3h2.5A2.5 2.5 0 0 1 21 5.5V8M21 16v2.5a2.5 2.5 0 0 1-2.5 2.5H16M8 21H5.5A2.5 2.5 0 0 1 3 18.5V16" + ring(12f, 12f, 3f))
    val bell = icon("bell", "M6 10a6 6 0 0 1 12 0c0 5 2 6 2 7H4c0-1 2-2 2-7zM10 20.5h4")
    val problem = icon("problem", "M4 5.5A2.5 2.5 0 0 1 6.5 3h11A2.5 2.5 0 0 1 20 5.5v8a2.5 2.5 0 0 1-2.5 2.5H11l-5 4.5V16A2 2 0 0 1 4 14zM12 6.5v3.5M12 13h.01")
    val shield = icon("shield", "M12 2.5l8 3v6c0 5-3.5 8.5-8 10-4.5-1.5-8-5-8-10v-6zM12 8v4M12 15.5h.01")
    val guide = icon("guide", ring(12f, 12f, 9f) + "M9.5 9.5a2.5 2.5 0 1 1 3.6 2.2c-0.8 0.4-1.1 0.9-1.1 1.8M12 17h.01")
    val web = icon("web", ring(12f, 12f, 9f) + "M3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18")
    val access = icon("access", box(10.5f, 2.5f, 11f, 19f, 3f) + "M2.5 8l4 4-4 4M13.7 12.4l1.6 1.6 3-3.6")
    val inspect = icon("inspect", "M3 12h4l2.5-6 4 12 2.5-6h5")
    val settings = icon("settings", "M3 7h9M18 7h3M3 17h3M12 17h9" + ring(15f, 7f, 3f) + ring(9f, 17f, 3f))
    val passed = icon("passed", ring(12f, 12f, 9f) + "M8 12.4l2.8 2.8L16 9.6")
    val failed = icon("failed", ring(12f, 12f, 9f) + "M9 9l6 6M15 9l-6 6")
    val running = icon("running", ring(12f, 12f, 9f) + "M12 7v5l3 2")
    val skipped = icon("skipped", ring(12f, 12f, 9f) + "M8 12h8")
    val careful = icon("careful", "M12 4L2.8 20h18.4zM12 10v4.5M12 17.4v0.1")
    val folder = icon("folder", "M3 7.5a2 2 0 0 1 2-2h4l2 2.5h8a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val undo = icon("undo", "M9 7L4 12l5 5M4 12h10a6 6 0 0 1 6 6")
    val say = icon("say", "M4 5h16v11H11l-4 4v-4H4z")
    val tick = icon("tick", "M5 12.5l4.5 4.5L19 7.5", 3.5f)
}
