package com.unify.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp

@Composable
fun Continuity() {
    Canvas(
        Modifier.fillMaxWidth()
            .height(158.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(Color(0xffdff3ee))
    ) {
        val s = size.height / 170f
        translate(center.x - 126 * s, 0f) {
            scale(s, s, Offset.Zero) {
                val green = Color(0xff0b776c)
                val mint = Color(0xff74d5b7)
                val pale = Color(0xffbcf4c9)
                fun box(x: Float, y: Float, w: Float, h: Float, r: Float, c: Color) =
                    drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r))
                for (i in 1..5) drawCircle(
                    green.copy(alpha = .12f),
                    35f * i,
                    Offset(128f, 89f),
                    style = Stroke(1f),
                )
                drawOval(green.copy(alpha = .10f), Offset(20f, 135f), Size(210f, 12f))
                rotate(-5f, Offset(108f, 90f)) {
                    box(35f, 37f, 155f, 100f, 8f, Color(0xff649690))
                    box(35f, 35f, 155f, 100f, 8f, Color.White)
                    box(40f, 40f, 145f, 89f, 5f, green)
                    clipRect(40f, 45f, 185f, 127f) {
                        drawCircle(mint, 85f, Offset(85f, 166f))
                        drawCircle(pale, 105f, Offset(156f, 195f))
                    }
                    box(24f, 132f, 177f, 8f, 4f, Color(0xff8cb0ad))
                    box(24f, 132f, 177f, 5f, 2f, Color.White)
                    box(98f, 132f, 30f, 3f, 1f, Color(0xff8cb0ad))
                }
                rotate(10f, Offset(190f, 95f)) {
                    box(165f, 51f, 55f, 98f, 10f, Color(0xff497670))
                    box(164f, 49f, 54f, 98f, 10f, Color.White)
                    box(167f, 52f, 48f, 92f, 8f, green)
                    clipRect(167f, 59f, 215f, 140f) {
                        drawCircle(mint, 63f, Offset(173f, 144f))
                        drawCircle(pale, 60f, Offset(208f, 163f))
                    }
                    box(183f, 55f, 16f, 3f, 1.5f, Color(0xff184040))
                }
                drawCircle(Color.White, 19f, Offset(153f, 42f))
                for (i in listOf(9f, 15f)) drawArc(
                    green,
                    225f,
                    90f,
                    false,
                    Offset(153f - i, 49f - i),
                    Size(i * 2, i * 2),
                    style = Stroke(2.8f, cap = StrokeCap.Round),
                )
                drawCircle(green, 2f, Offset(153f, 47f))
            }
        }
    }
}

@Composable
fun NavIcon(index: Int, tint: Color) {
    Canvas(Modifier.size(23.dp)) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x: Float, y: Float, u: Float, v: Float) =
                drawLine(tint, Offset(x, y), Offset(u, v), 1.8f, StrokeCap.Round)
            when (index) {
                0 -> {
                    drawRoundRect(
                        tint,
                        Offset(2f, 4f),
                        Size(15f, 12f),
                        CornerRadius(2f),
                        style = stroke,
                    )
                    line(3f, 19f, 11f, 19f)
                    drawRoundRect(
                        tint,
                        Offset(14f, 9f),
                        Size(8f, 12f),
                        CornerRadius(2f),
                        style = stroke,
                    )
                }
                1 -> {
                    line(7f, 4f, 7f, 20f)
                    line(3f, 8f, 7f, 4f)
                    line(7f, 4f, 11f, 8f)
                    line(17f, 4f, 17f, 20f)
                    line(13f, 16f, 17f, 20f)
                    line(17f, 20f, 21f, 16f)
                }
                2 -> {
                    for (angle in listOf(0f, 180f)) rotate(angle, Offset(12f, 12f)) {
                        drawArc(
                            tint,
                            190f,
                            128f,
                            false,
                            Offset(3f, 3f),
                            Size(18f, 18f),
                            style = stroke,
                        )
                        line(19f, 2f, 19f, 7f)
                        line(14f, 7f, 19f, 7f)
                    }
                }
                else -> {
                    for (i in 0..2) {
                        val y = 5f + i * 7
                        val x = if (i == 1) 15f else 8f
                        line(3f, y, x - 2.5f, y)
                        line(x + 2.5f, y, 21f, y)
                        drawCircle(tint, 2.5f, Offset(x, y), style = stroke)
                    }
                }
            }
        }
    }
}
