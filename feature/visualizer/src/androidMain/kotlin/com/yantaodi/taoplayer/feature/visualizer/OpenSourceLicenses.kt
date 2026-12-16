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

import com.yantaodi.taoplayer.feature.visualizer.resources.*
import org.jetbrains.compose.resources.StringResource

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RawRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Notices first, then the license texts they refer to (Apache 2.0, LGPL 2.1). */
private val LICENSE_FILES = intArrayOf(
    R.raw.third_party_notices,
    R.raw.license_apache_2_0,
    R.raw.license_lgpl_2_1
)

/**
 * Full-screen list of third-party notices and license texts, opened from the atmosphere studio
 * while parked. Text is split into paragraphs so the ~700 lines lay out lazily.
 */
@Composable
internal actual fun OpenSourceLicensesOverlay(onClose: () -> Unit) {
    val context = LocalContext.current
    val paragraphs = remember { loadParagraphs(context, LICENSE_FILES) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF2050810))
            // Keep taps from reaching the visualizer's gesture layer underneath
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            color = Color(0xFF0A1020),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1060.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.licenses_title),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onClose, modifier = Modifier.focusRing(CircleShape).size(52.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(Res.string.cd_close), tint = Color.White)
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(paragraphs) { paragraph ->
                        Text(
                            text = paragraph,
                            color = Color.White.copy(alpha = 0.82f),
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

private fun loadParagraphs(context: Context, @RawRes files: IntArray): List<String> =
    files.flatMap { id ->
        context.resources.openRawResource(id).bufferedReader().use { it.readText() }
            .split(Regex("\\n\\s*\\n"))
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
    }

/** versionName of the installed app (this module does not see the app's BuildConfig). */
internal fun appVersionName(context: Context): String =
    try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName.orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        ""
    }
