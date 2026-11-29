package ua.svitlo.app

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun WidgetColorPicker(initial: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val hsv = FloatArray(3).also { AndroidColor.colorToHSV(initial, it) }
    var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(hsv[1]) }
    var value by rememberSaveable { mutableFloatStateOf(hsv[2]) }
    var hex by rememberSaveable { mutableStateOf(colorHex(initial)) }
    val current = Color.hsv(hue, saturation, value)
    val selectedColor = parseWidgetColor(hex)
    val hueLabel = stringResource(R.string.widget_hue)

    fun updateHex() { hex = colorHex(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))) }

    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.widget_custom_color)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.fillMaxWidth().height(142.dp).clip(RoundedCornerShape(12.dp))
                    .pointerInput(Unit) {
                        fun select(position: Offset) {
                            saturation = (position.x / size.width).coerceIn(0f, 1f)
                            value = 1f - (position.y / size.height).coerceIn(0f, 1f)
                            updateHex()
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            select(down.position)
                            down.consume()
                            drag(down.id) { change ->
                                select(change.position)
                                change.consume()
                            }
                        }
                    }) {
                    drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val inset = minOf(8.dp.toPx(), size.width / 2, size.height / 2)
                    val marker = Offset((size.width * saturation).coerceIn(inset, size.width - inset),
                        (size.height * (1f - value)).coerceIn(inset, size.height - inset))
                    drawCircle(Color.Black, 6.dp.toPx(), marker, style = Stroke(3.dp.toPx()))
                    drawCircle(Color.White, 6.dp.toPx(), marker, style = Stroke(1.5.dp.toPx()))
                }
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Brush.horizontalGradient(
                    (0..6).map { Color.hsv(it * 60f, 1f, 1f) },
                )))
                Slider(hue, {
                    hue = it
                    updateHex()
                }, valueRange = 0f..360f,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hueLabel })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(34.dp).background(current, CircleShape))
                    OutlinedTextField(hex, onValueChange = { input ->
                        hex = input.take(7)
                        parseWidgetColor(hex)?.let {
                            val values = FloatArray(3).also { target -> AndroidColor.colorToHSV(it, target) }
                            hue = values[0]
                            saturation = values[1]
                            value = values[2]
                        }
                    }, modifier = Modifier.weight(1f), label = { Text("HEX") }, singleLine = true,
                        isError = hex.trimStart('#').length >= 6 && selectedColor == null)
                }
            }
        },
        confirmButton = { TextButton(onClick = { selectedColor?.let(onConfirm) }, enabled = selectedColor != null) {
            Text(stringResource(R.string.widget_color_choose))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

private fun colorHex(color: Int) = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

internal fun parseWidgetColor(hex: String): Int? {
    val rgb = hex.trim().removePrefix("#")
    if (rgb.length != 6 || !rgb.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
    return rgb.toInt(16) or 0xFF000000.toInt()
}
