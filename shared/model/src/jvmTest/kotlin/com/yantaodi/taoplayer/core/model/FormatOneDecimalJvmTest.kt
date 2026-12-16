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

package com.yantaodi.taoplayer.core.model

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** The common replacement must print exactly what the former `String.format` printed. */
class FormatOneDecimalJvmTest {

    @Test
    fun matchesStringFormatForEverySampleRate() {
        for (hz in -2_000..800_000) {
            val expected = String.format(Locale.US, "%.1f", hz / 1000.0)
            assertEquals(expected, formatOneDecimal(hz), "hz=$hz")
        }
    }

    @Test
    fun lowercaseMatchesLocaleRoot() {
        listOf("Ä", "İstanbul", "ΣΑΣ", "Straße", "/Beyond", "ǅ").forEach {
            assertEquals(it.lowercase(Locale.ROOT), it.lowercase(), it)
        }
    }
}
