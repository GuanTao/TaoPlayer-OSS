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

package com.yantaodi.taoplayer.shared.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.execSQL
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.TrackPathOrder
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.foundation.TaoClock

/**
 * WAL-mode SQLite persistence for instant USB cold-start indexing and per-volume resume memory.
 *
 * Shared code on the `androidx.sqlite` driver API (docs/ARCHITECTURE.md): the same file
 * name and upgrade rules as the former `SQLiteOpenHelper` version, so existing head units keep their
 * data. Android passes `AndroidSQLiteDriver` and the app's database path; tests and iOS use
 * `BundledSQLiteDriver`.
 *
 * Up to v3 this file also held the smart library's tables (track_stats, track_features,
 * scene_feedback). Since v4 they live in the closed version's own database file
 * (docs/ARCHITECTURE.md, extension point 9), which copies them out of a v3 file and then drops them here.
 * This class never touches them: an upgrade from v3 leaves them for that copy.
 */
class TaoMediaDatabase(driver: SQLiteDriver, path: String) : SqliteDatabaseFile(driver, path, DB_VERSION) {
    companion object {
        const val DB_NAME = "tao_media_index.db"
        // v2: track_stats (play history), track_features (smart library analysis), play context
        // on volume_resume.
        // v3: scene_feedback (plays / skips of a track within a scene)
        // v4: the smart library tables moved to the closed version's database (docs/ARCHITECTURE.md, extension point 9)
        const val DB_VERSION = 4

        private const val TABLE_TRACKS = "tracks"
        private const val TABLE_RESUME = "volume_resume"
    }

    // ------------------------------------------------------------------ schema

    override fun onCreate(db: SQLiteConnection) {
        createTracksTable(db)
        createResumeTable(db)
    }

    override fun onUpgrade(db: SQLiteConnection, oldVersion: Int) {
        // The track table is a pure cache (rebuilt by the next scan), so it is simply recreated,
        // except from v3: v4 changes no table of this file, and keeping the cache keeps the instant
        // USB start on the first launch after the update. Resume points are user state, upgraded
        // step by step and NEVER dropped. Tables of the closed version (v2 / v3) are left as they
        // are: it copies them to its own file first.
        if (oldVersion < 3) db.execSQL("DROP TABLE IF EXISTS $TABLE_TRACKS")
        createTracksTable(db)
        createResumeTable(db)
        if (oldVersion < 2) {
            if (!db.hasColumn(TABLE_RESUME, "context_type")) {
                db.execSQL("ALTER TABLE $TABLE_RESUME ADD COLUMN context_type TEXT")
            }
            if (!db.hasColumn(TABLE_RESUME, "context_id")) {
                db.execSQL("ALTER TABLE $TABLE_RESUME ADD COLUMN context_id TEXT")
            }
        }
    }

    override fun onDowngrade(db: SQLiteConnection) {
        // A cache plus resume points of unknown (newer) schema: rebuild both
        db.execSQL("DROP TABLE IF EXISTS $TABLE_TRACKS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_RESUME")
        onCreate(db)
    }

    private fun createTracksTable(db: SQLiteConnection) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_TRACKS (
                id TEXT PRIMARY KEY,
                volume_id TEXT NOT NULL,
                source_type TEXT NOT NULL,
                relative_path TEXT NOT NULL,
                uri TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                genre TEXT,
                duration_ms INTEGER NOT NULL,
                sample_rate_hz INTEGER,
                bit_depth INTEGER,
                mime_type TEXT NOT NULL,
                accent_color INTEGER,
                secondary_color INTEGER
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tracks_volume ON $TABLE_TRACKS(volume_id, relative_path)")
    }

    private fun createResumeTable(db: SQLiteConnection) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_RESUME (
                volume_id TEXT PRIMARY KEY,
                track_id TEXT NOT NULL,
                position_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                context_type TEXT,
                context_id TEXT
            )
            """.trimIndent()
        )
    }

    // ------------------------------------------------------------------ queries

    suspend fun getTracksForVolume(volumeId: String): List<AudioTrack> {
        val result = read { db ->
            val list = ArrayList<AudioTrack>()
            db.prepare("SELECT * FROM $TABLE_TRACKS WHERE volume_id = ?").use { c ->
                c.bindText(1, volumeId)
                val idxId = c.columnIndex("id")
                val idxVol = c.columnIndex("volume_id")
                val idxSrc = c.columnIndex("source_type")
                val idxPath = c.columnIndex("relative_path")
                val idxUri = c.columnIndex("uri")
                val idxTitle = c.columnIndex("title")
                val idxArtist = c.columnIndex("artist")
                val idxAlbum = c.columnIndex("album")
                val idxGenre = c.columnIndex("genre")
                val idxDur = c.columnIndex("duration_ms")
                val idxSr = c.columnIndex("sample_rate_hz")
                val idxBd = c.columnIndex("bit_depth")
                val idxMime = c.columnIndex("mime_type")
                val idxAcc = c.columnIndex("accent_color")
                val idxSec = c.columnIndex("secondary_color")
                while (c.step()) {
                    val sourceType = runCatching {
                        StorageSourceType.valueOf(c.getText(idxSrc))
                    }.getOrDefault(StorageSourceType.USB_HOST)

                    list.add(
                        AudioTrack(
                            id = c.getText(idxId),
                            volumeId = c.getText(idxVol),
                            sourceType = sourceType,
                            relativePath = c.getText(idxPath),
                            uri = c.getText(idxUri),
                            title = c.getText(idxTitle),
                            artist = c.getText(idxArtist),
                            album = c.getText(idxAlbum),
                            genre = c.textOrNull(idxGenre),
                            durationMs = c.getLong(idxDur),
                            sampleRateHz = c.intOrNull(idxSr),
                            bitDepth = c.intOrNull(idxBd),
                            mimeType = c.getText(idxMime),
                            accentColorHex = c.longOrNull(idxAcc),
                            secondaryColorHex = c.longOrNull(idxSec)
                        )
                    )
                }
            }
            list
        }
        // Same order as the scan (SQLite's ORDER BY is case-sensitive binary, the scan is not)
        result.sortWith(TrackPathOrder)
        return result
    }

    suspend fun replaceTracksForVolume(volumeId: String, tracks: List<AudioTrack>) = write { db ->
        db.transaction {
            db.prepare("DELETE FROM $TABLE_TRACKS WHERE volume_id = ?").use { it.bindText(1, volumeId); it.step() }
            db.prepare(
                "INSERT OR REPLACE INTO $TABLE_TRACKS (id, volume_id, source_type, relative_path, uri, title, artist, " +
                    "album, genre, duration_ms, sample_rate_hz, bit_depth, mime_type, accent_color, secondary_color) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
            ).use { st ->
                for (t in tracks) {
                    st.reset()
                    st.clearBindings()
                    st.bindText(1, t.id)
                    st.bindText(2, t.volumeId)
                    st.bindText(3, t.sourceType.name)
                    st.bindText(4, t.relativePath)
                    st.bindText(5, t.uri)
                    st.bindText(6, t.title)
                    st.bindText(7, t.artist)
                    st.bindText(8, t.album)
                    st.bindTextOrNull(9, t.genre)
                    st.bindLong(10, t.durationMs)
                    st.bindLongOrNull(11, t.sampleRateHz?.toLong())
                    st.bindLongOrNull(12, t.bitDepth?.toLong())
                    st.bindText(13, t.mimeType)
                    st.bindLongOrNull(14, t.accentColorHex)
                    st.bindLongOrNull(15, t.secondaryColorHex)
                    st.step()
                }
            }
        }
    }

    suspend fun saveResumePoint(point: VolumeResumePoint) = write { db ->
        db.prepare(
            "INSERT OR REPLACE INTO $TABLE_RESUME (volume_id, track_id, position_ms, updated_at_ms, context_type, context_id) " +
                "VALUES (?, ?, ?, ?, ?, ?)"
        ).use { st ->
            st.bindText(1, point.volumeId)
            st.bindText(2, point.trackId)
            st.bindLong(3, point.positionMs)
            st.bindLong(4, if (point.updatedAtMs > 0L) point.updatedAtMs else TaoClock.nowMs())
            st.bindText(5, point.context.storageType)
            st.bindTextOrNull(6, point.context.storageId)
            st.step()
        }
        Unit
    }

    suspend fun getResumePoint(volumeId: String): VolumeResumePoint? = read { db ->
        db.prepare("SELECT * FROM $TABLE_RESUME WHERE volume_id = ? LIMIT 1").use { c ->
            c.bindText(1, volumeId)
            if (!c.step()) return@use null
            val typeIdx = c.columnIndex("context_type")
            val idIdx = c.columnIndex("context_id")
            VolumeResumePoint(
                volumeId = c.getText(c.columnIndex("volume_id")),
                trackId = c.getText(c.columnIndex("track_id")),
                positionMs = c.getLong(c.columnIndex("position_ms")),
                updatedAtMs = c.getLong(c.columnIndex("updated_at_ms")),
                context = PlayContext.fromStorage(
                    type = c.textOrNull(typeIdx),
                    id = c.textOrNull(idIdx)
                )
            )
        }
    }

    suspend fun clearAllTracks() = write { db ->
        db.execSQL("DELETE FROM $TABLE_TRACKS")
    }
}
