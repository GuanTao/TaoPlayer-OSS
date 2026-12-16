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

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.util.LruCache
import androidx.palette.graphics.Palette
import com.yantaodi.taoplayer.core.model.VisualPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts vibrant, dark-cabin-optimized [VisualPalette] hues from downsampled album cover art
 * using AndroidX [Palette], with bounded caching for zero-jank track transitions.
 */
class AlbumPaletteExtractor {

    private val cache = LruCache<String, VisualPalette>(48)

    suspend fun extractPalette(trackId: String, bitmap: Bitmap): VisualPalette? = withContext(Dispatchers.Default) {
        cache.get(trackId)?.let { return@withContext it }

        val palette = runCatching {
            Palette.from(bitmap).maximumColorCount(16).generate()
        }.getOrNull() ?: return@withContext null

        val primaryRgb = palette.vibrantSwatch?.rgb
            ?: palette.lightVibrantSwatch?.rgb
            ?: palette.dominantSwatch?.rgb
            ?: return@withContext null

        val secondaryRgb = palette.darkVibrantSwatch?.rgb
            ?: palette.mutedSwatch?.rgb
            ?: shiftHue(primaryRgb, 48f)

        val accentRgb = palette.lightVibrantSwatch?.rgb
            ?.takeIf { it != primaryRgb }
            ?: shiftHue(primaryRgb, 155f)

        val resolved = VisualPalette.fromHex(
            bgHex = 0xFF03050D,
            primaryHex = boostForCabinGlow(primaryRgb, minSat = 0.62f, minVal = 0.78f),
            secondaryHex = boostForCabinGlow(secondaryRgb, minSat = 0.56f, minVal = 0.62f),
            accentHex = boostForCabinGlow(accentRgb, minSat = 0.70f, minVal = 0.90f)
        )
        cache.put(trackId, resolved)
        resolved
    }

    private fun boostForCabinGlow(rgb: Int, minSat: Float, minVal: Float): Long {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(rgb, hsv)
        hsv[1] = hsv[1].coerceAtLeast(minSat)
        hsv[2] = hsv[2].coerceAtLeast(minVal)
        return AndroidColor.HSVToColor(0xFF, hsv).toLong() and 0xFFFFFFFFL
    }

    private fun shiftHue(rgb: Int, deltaDeg: Float): Int {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(rgb, hsv)
        hsv[0] = (hsv[0] + deltaDeg) % 360f
        return AndroidColor.HSVToColor(0xFF, hsv)
    }
}
