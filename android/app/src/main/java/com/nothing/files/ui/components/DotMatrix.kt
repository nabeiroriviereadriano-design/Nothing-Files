package com.nothing.files.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.Normalizer

/** Police matricielle 5×7 originale (motif « Dot Matrix »), dessinée point par point. */
private val GLYPHS: Map<Char, Array<String>> = mapOf(
    'A' to arrayOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    'B' to arrayOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
    'C' to arrayOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
    'D' to arrayOf("####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."),
    'E' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
    'F' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
    'G' to arrayOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####"),
    'H' to arrayOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    'I' to arrayOf(".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."),
    'J' to arrayOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
    'K' to arrayOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
    'L' to arrayOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
    'M' to arrayOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
    'N' to arrayOf("#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#"),
    'O' to arrayOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    'P' to arrayOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
    'Q' to arrayOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
    'R' to arrayOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
    'S' to arrayOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
    'T' to arrayOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
    'U' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    'V' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
    'W' to arrayOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#."),
    'X' to arrayOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
    'Y' to arrayOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
    'Z' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
    '0' to arrayOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
    '1' to arrayOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
    '2' to arrayOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
    '3' to arrayOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
    '4' to arrayOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
    '5' to arrayOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
    '6' to arrayOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
    '7' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
    '8' to arrayOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
    '9' to arrayOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
    '%' to arrayOf("##...", "##..#", "...#.", "..#..", ".#...", "#..##", "...##"),
    '.' to arrayOf(".....", ".....", ".....", ".....", ".....", ".##..", ".##.."),
    ',' to arrayOf(".....", ".....", ".....", ".....", ".##..", "..#..", ".#..."),
    '-' to arrayOf(".....", ".....", ".....", "#####", ".....", ".....", "....."),
    '/' to arrayOf(".....", "....#", "...#.", "..#..", ".#...", "#....", "....."),
    ':' to arrayOf(".....", ".##..", ".##..", ".....", ".##..", ".##..", "....."),
    ' ' to arrayOf(".....", ".....", ".....", ".....", ".....", ".....", "....."),
)

private fun normalize(t: String) =
    Normalizer.normalize(t.uppercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

/**
 * Texte en points. [dot] = pas de la grille ; les points « éteints » sont
 * dessinés très discrètement ([offColor]) pour l'effet matrice.
 */
@Composable
fun DotMatrixText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    dot: Dp = 4.dp,
    offColor: Color = Color.Transparent,
    highlightLast: Color? = null,
) {
    val t = remember(text) { normalize(text) }
    val cols = t.length * 6 - 1
    val px = with(LocalDensity.current) { dot.toPx() }
    Canvas(
        modifier
            .size(dot * cols.coerceAtLeast(1), dot * 7)
            .semantics { contentDescription = text }
    ) {
        val r = px * 0.36f
        t.forEachIndexed { ci, ch ->
            val g = GLYPHS[ch] ?: GLYPHS[' ']!!
            val col = if (highlightLast != null && ci == t.lastIndex) highlightLast else color
            for (y in 0 until 7) for (x in 0 until 5) {
                val on = g[y][x] == '#'
                if (!on && offColor == Color.Transparent) continue
                drawCircle(
                    color = if (on) col else offColor,
                    radius = r,
                    center = Offset((ci * 6 + x) * px + px / 2, y * px + px / 2),
                )
            }
        }
    }
}

/** Barre de progression en points (stockage, tâches). */
@Composable
fun DotBar(fraction: Float, on: Color, off: Color, modifier: Modifier = Modifier, dots: Int = 32, dot: Dp = 6.dp) {
    val f = fraction.coerceIn(0f, 1f)
    Canvas(modifier.size(dot * dots, dot)) {
        val step = size.width / dots
        val r = minOf(step, size.height) * 0.34f
        val lit = (f * dots).let { if (f > 0f && it < 1f) 1 else it.toInt() }
        for (i in 0 until dots) {
            drawCircle(if (i < lit) on else off, r, Offset(i * step + step / 2, size.height / 2))
        }
    }
}

/** Trame de points discrète en arrière-plan (motif Dot Matrix). */
fun Modifier.dotGrid(color: Color, spacing: Dp = 12.dp, radius: Dp = 1.dp): Modifier = this.drawBehind {
    val step = spacing.toPx()
    val r = radius.toPx()
    var y = step / 2
    while (y < size.height) {
        var x = step / 2
        while (x < size.width) {
            drawCircle(color, r, Offset(x, y))
            x += step
        }
        y += step
    }
}
