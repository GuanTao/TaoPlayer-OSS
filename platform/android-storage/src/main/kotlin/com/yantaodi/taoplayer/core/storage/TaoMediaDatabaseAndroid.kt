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

package com.yantaodi.taoplayer.core.storage

import android.content.Context
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.yantaodi.taoplayer.shared.database.TaoMediaDatabase

/**
 * The app's database: the existing file `tao_media_index.db` in the app's database directory,
 * opened through the framework SQLite (AndroidSQLiteDriver), exactly where the former
 * SQLiteOpenHelper kept it.
 */
fun openTaoMediaDatabase(context: Context): TaoMediaDatabase {
    val file = context.applicationContext.getDatabasePath(TaoMediaDatabase.DB_NAME)
    file.parentFile?.mkdirs()
    return TaoMediaDatabase(AndroidSQLiteDriver(), file.path)
}
