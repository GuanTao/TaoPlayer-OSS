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

package com.yantaodi.taoplayer.core.playback

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The DataStores behind the common settings classes (docs/ARCHITECTURE.md), one per file and
 * process as DataStore requires. The first read moves the values of the former SharedPreferences
 * file into the DataStore file and deletes the old file (a downgrade to an older APK then starts
 * from the defaults).
 */
object TaoPreferenceStores {

    private val stores = HashMap<String, DataStore<Preferences>>()

    fun get(context: Context, storeName: String, legacyPrefsName: String): DataStore<Preferences> =
        synchronized(stores) {
            stores.getOrPut(storeName) { create(context.applicationContext, storeName, legacyPrefsName) }
        }

    /** A new DataStore; tests pass their own [scope] and file names. */
    fun create(
        context: Context,
        storeName: String,
        legacyPrefsName: String,
        scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        // An unreadable file falls back to the defaults, as a broken SharedPreferences file did
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        migrations = listOf(SharedPreferencesMigration(context, legacyPrefsName)),
        scope = scope,
        produceFile = { context.preferencesDataStoreFile(storeName) }
    )
}
