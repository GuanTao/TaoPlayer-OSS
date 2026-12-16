/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.yantaodi.taoplayer.feature.visualizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp

private val FocusRingColor = Color.White
private val FocusHaloColor = Color(0xB3000000)

/**
 * Visible focus ring for rotary controllers and D-pads.
 *
 * Material's own focus indication is a faint state overlay that is invisible over the visualizer, so
 * a rotary user could not tell which control the knob would press. This draws a white ring with a
 * dark halo just outside the element (readable on bright aurora and on the white play button alike).
 *
 * Only shown in keyboard input mode (rotary / D-pad): focus can linger after the user goes back to
 * touch, and a ring then would be noise.
 *
 * Place it BEFORE clip(): the ring is drawn outside the element's bounds. Inside a scrolling list
 * (which clips its children) pass [inside] = true to draw it along the inner edge instead.
 */
fun Modifier.focusRing(shape: Shape, inside: Boolean = false): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val inputModeManager = LocalInputModeManager.current
    val visible = focused && inputModeManager.inputMode == InputMode.Keyboard
    this
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .drawWithContent {
            drawContent()
            if (visible) {
                val ring = 3.dp.toPx()
                val halo = 2.dp.toPx()
                // Ring centre sits gap + half its width outside the bounds, or just inside them
                val outset = if (inside) -(ring / 2f + halo) else 3.dp.toPx() + ring / 2f
                val outline = shape.createOutline(
                    Size(size.width + 2f * outset, size.height + 2f * outset),
                    layoutDirection,
                    this
                )
                translate(-outset, -outset) {
                    drawOutline(outline, FocusHaloColor, style = Stroke(ring + 2f * halo))
                    drawOutline(outline, FocusRingColor, style = Stroke(ring))
                }
            }
        }
}
