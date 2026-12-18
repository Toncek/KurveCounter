package com.motogeek.telemetry.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan

@Composable
fun SegmentedDigitalText(
    text: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    color: Color = TelemetryIceCyan,
    fontSize: TextUnit = 24.sp,
    showGlow: Boolean = true,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start
) {
    val minFontSizeSp = 10f
    var currentFontSize by remember(text, fontSize, unit) { mutableStateOf(fontSize) }
    val scaleRatio = (currentFontSize.value / fontSize.value.coerceAtLeast(1f)).coerceIn(0.4f, 1f)

    Row(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = text,
            color = color,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Black,
                fontSize = currentFontSize,
                letterSpacing = (1.5f * scaleRatio).sp,
                fontFeatureSettings = "tnum",
                shadow = if (showGlow) Shadow(
                    color = color.copy(alpha = 0.45f),
                    offset = Offset(0f, 0f),
                    blurRadius = 8f
                ) else null
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layoutResult ->
                if ((layoutResult.didOverflowWidth || layoutResult.hasVisualOverflow) &&
                    currentFontSize.value > minFontSizeSp
                ) {
                    currentFontSize = (currentFontSize.value * 0.88f)
                        .coerceAtLeast(minFontSizeSp)
                        .sp
                }
            },
            modifier = if (!unit.isNullOrBlank()) {
                Modifier.weight(1f, fill = false)
            } else {
                Modifier
            }
        )
        if (!unit.isNullOrBlank()) {
            Text(
                text = " $unit",
                color = color.copy(alpha = 0.75f),
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = (currentFontSize.value * 0.45f).coerceAtLeast(10f).sp,
                    letterSpacing = (1f * scaleRatio).sp
                ),
                modifier = Modifier.padding(bottom = (currentFontSize.value * 0.12f).dp),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun FittedMetricText(
    text: String,
    color: Color,
    maxFontSize: TextUnit,
    minFontSize: TextUnit = 10.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    fontFamily: FontFamily? = FontFamily.Monospace,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified
) {
    var currentFontSize by remember(text, maxFontSize, minFontSize) {
        mutableStateOf(maxFontSize)
    }

    Text(
        text = text,
        color = color,
        style = TextStyle(
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = currentFontSize,
            letterSpacing = letterSpacing,
            fontFeatureSettings = "tnum"
        ),
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layoutResult ->
            if ((layoutResult.didOverflowWidth || layoutResult.hasVisualOverflow) &&
                currentFontSize.value > minFontSize.value
            ) {
                currentFontSize = (currentFontSize.value * 0.88f)
                    .coerceAtLeast(minFontSize.value)
                    .sp
            }
        },
        modifier = modifier
    )
}
