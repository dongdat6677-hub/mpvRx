/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object BrowserGlassDefaults {
    val PanelShape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
    val SurfaceColor = Color(0xFF20232B)
    val HandleColor = Color.White.copy(alpha = 0.75f)
}

@Composable
internal fun BrowserEdgeHandle(
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onMove: (Float) -> Unit,
    isLeft: Boolean = false,
    handleColor: Color = BrowserGlassDefaults.HandleColor,
    width: Dp = 5.dp,
    height: Dp = 64.dp,
) {
    Box(
        modifier = modifier
            .width(width + 24.dp)
            .height(height + 24.dp)
            .pointerInput(isLeft, onOpen, onClose, onMove) {
                var horizontalDistance = 0f

                detectDragGestures(
                    onDragStart = {
                        horizontalDistance = 0f
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()

                        val dx = dragAmount.x
                        val dy = dragAmount.y

                        if (kotlin.math.abs(dx) >
                            kotlin.math.abs(dy)
                        ) {
                            horizontalDistance += dx
                        } else {
                            onMove(dy)
                        }
                    },
                    onDragEnd = {
                        val inward = if (isLeft) {
                            horizontalDistance > 35f
                        } else {
                            horizontalDistance < -35f
                        }

                        if (inward) {
                            onOpen()
                        } else if (
                            kotlin.math.abs(horizontalDistance) > 35f
                        ) {
                            onClose()
                        }

                        horizontalDistance = 0f
                    },
                    onDragCancel = {
                        horizontalDistance = 0f
                    },
                )
            }
            .pointerInput(onOpen) {
                detectTapGestures {
                    onOpen()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(width + 5.dp)
                .height(height + 8.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.12f))
                .border(
                    1.dp,
                    Color.White.copy(alpha = 0.24f),
                    androidx.compose.foundation.shape.RoundedCornerShape(50),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(handleColor),
            )
        }
    }
}
