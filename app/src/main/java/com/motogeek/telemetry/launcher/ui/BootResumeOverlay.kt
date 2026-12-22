package com.motogeek.telemetry.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * High-contrast 500-nit outdoor boot prompt for resuming turn-by-turn Google Maps after ACC wake.
 * Lives in its own file to keep `MotoDvrCockpitScreenKt` well under the 256 DEX register budget.
 */
@Composable
fun BootResumeOverlay(
    destinationLabel: String,
    secondsRemaining: Int,
    onCancel: () -> Unit,
    onLaunchNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = true) {
        onCancel()
    }

    val safeSeconds = secondsRemaining.coerceAtLeast(0)
    val resolvedDest = destinationLabel.trim().ifBlank { "Last Destination" }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xD9090B0E))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0E1116))
                .border(2.5.dp, Color(0xFFFFD100), RoundedCornerShape(18.dp))
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RESUMING GOOGLE MAPS",
                    color = Color(0xFFFFD100),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${safeSeconds}s",
                    color = Color.Black,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF12B5CB))
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            Text(
                text = resolvedDest,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    onClick = onCancel,
                    modifier = Modifier
                        .weight(1f)
                        .height(120.dp)
                        .testTag("btn_boot_resume_cancel"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(2.dp, Color.White.copy(alpha = 0.4f)),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD93025)),
                    contentPadding = PaddingValues(horizontal = 16.dp)
                ) {
                    Text(
                        text = "CANCEL",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1
                    )
                }

                Button(
                    onClick = onLaunchNow,
                    modifier = Modifier
                        .weight(1f)
                        .height(120.dp)
                        .testTag("btn_boot_resume_now"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(2.dp, Color.White.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF12B5CB)),
                    contentPadding = PaddingValues(horizontal = 16.dp)
                ) {
                    Text(
                        text = "NOW",
                        color = Color.Black,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
