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

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The open database file on the device (framework SQLite through AndroidSQLiteDriver): resume
 * points survive every upgrade, a file written by the former SQLiteOpenHelper implementation
 * (release 2.x, schema v3) is upgraded to v4 keeping its track cache, and the smart library tables
 * in it are left for the closed version to move (tested there).
 */
@RunWith(AndroidJUnit4::class)
class TaoMediaDatabaseUpgradeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "tao_media_index.db"

    @Before
    @After
    fun deleteDatabase() {
        context.deleteDatabase(dbName)
    }

    /** The exact v1 schema of release 1.0 (commit 64eea34), with one resume point. */
    private fun createV1Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(dbName).apply { parentFile?.mkdirs() }, null)
        db.execSQL(
            "CREATE TABLE tracks (id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, source_type TEXT NOT NULL, " +
                "relative_path TEXT NOT NULL, uri TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, " +
                "album TEXT NOT NULL, genre TEXT, duration_ms INTEGER NOT NULL, sample_rate_hz INTEGER, " +
                "bit_depth INTEGER, mime_type TEXT NOT NULL, accent_color INTEGER, secondary_color INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE volume_resume (volume_id TEXT PRIMARY KEY, track_id TEXT NOT NULL, " +
                "position_ms INTEGER NOT NULL, updated_at_ms INTEGER NOT NULL)"
        )
        db.insert("volume_resume", null, ContentValues().apply {
            put("volume_id", "usb1"); put("track_id", "t7"); put("position_ms", 61_000L); put("updated_at_ms", 123L)
        })
        db.version = 1
        db.close()
    }

    @Test
    fun resumePointSurvivesAndGainsContext() = runBlocking {
        createV1Database()
        val db = openTaoMediaDatabase(context)
        val old = db.getResumePoint("usb1")!!
        assertEquals(VolumeResumePoint("usb1", "t7", 61_000L, 123L, PlayContext.Library), old)

        db.saveResumePoint(old.copy(context = PlayContext.Extension("SMART", "frequent")))
        assertEquals(PlayContext.Extension("SMART", "frequent"), db.getResumePoint("usb1")!!.context)
        db.close()
        assertEquals("4", pragma("user_version"))
    }

    @Test
    fun downgradeFromANewerSchemaRebuilds() = runBlocking {
        openTaoMediaDatabase(context).apply {
            saveResumePoint(VolumeResumePoint("usb1", "t7", 1_000L, 5L, PlayContext.Library))
            close()
        }
        SQLiteDatabase.openDatabase(context.getDatabasePath(dbName).path, null, SQLiteDatabase.OPEN_READWRITE).apply {
            version = 99
            close()
        }
        val db = openTaoMediaDatabase(context)
        assertNull(db.getResumePoint("usb1"))
        db.close()
        assertEquals("4", pragma("user_version"))
    }

    private fun pragma(name: String): String =
        SQLiteDatabase.openDatabase(context.getDatabasePath(dbName).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA $name", null).use { c -> c.moveToFirst(); c.getString(0) }
        }

    /** The release 2.x implementation's open path: SQLiteOpenHelper, WAL, v3 schema (onCreate). */
    private class LegacyHelper(context: android.content.Context, name: String) : SQLiteOpenHelper(context, name, null, 3) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS tracks (id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, source_type TEXT NOT NULL, " +
                    "relative_path TEXT NOT NULL, uri TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, " +
                    "genre TEXT, duration_ms INTEGER NOT NULL, sample_rate_hz INTEGER, bit_depth INTEGER, mime_type TEXT NOT NULL, " +
                    "accent_color INTEGER, secondary_color INTEGER)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_tracks_volume ON tracks(volume_id, relative_path)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS volume_resume (volume_id TEXT PRIMARY KEY, track_id TEXT NOT NULL, " +
                    "position_ms INTEGER NOT NULL, updated_at_ms INTEGER NOT NULL, context_type TEXT, context_id TEXT)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS track_stats (track_id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, " +
                    "first_seen_at INTEGER NOT NULL, play_count INTEGER NOT NULL DEFAULT 0, complete_count INTEGER NOT NULL DEFAULT 0, " +
                    "skip_count INTEGER NOT NULL DEFAULT 0, last_played_at INTEGER)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_stats_volume ON track_stats(volume_id)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS track_features (track_id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, " +
                    "duration_ms INTEGER NOT NULL, analyzer_version INTEGER NOT NULL, source TEXT NOT NULL, " +
                    "loudness_db REAL, dynamic_db REAL, onset_rate REAL, bpm REAL, bpm_confidence REAL, pulse_clarity REAL, " +
                    "brightness REAL, bass_ratio REAL, energy REAL, failed_count INTEGER NOT NULL DEFAULT 0, analyzed_at INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_features_volume ON track_features(volume_id)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS scene_feedback (track_id TEXT NOT NULL, volume_id TEXT NOT NULL, scene TEXT NOT NULL, " +
                    "plays INTEGER NOT NULL DEFAULT 0, skips INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (track_id, scene))"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_scene_feedback_volume ON scene_feedback(volume_id)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        // Release 2.x: a newer file is rebuilt instead of failing every launch
        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            for (table in listOf("tracks", "volume_resume", "track_stats", "track_features", "scene_feedback")) {
                db.execSQL("DROP TABLE IF EXISTS $table")
            }
            onCreate(db)
        }
    }

    private fun tables(): List<String> =
        SQLiteDatabase.openDatabase(context.getDatabasePath(dbName).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'android_%' ORDER BY name", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
        }

    @Test
    fun fileWrittenByTheFormerHelperIsUpgradedKeepingItsCache() = runBlocking {
        LegacyHelper(context, dbName).apply {
            writableDatabase.apply {
                insert("tracks", null, ContentValues().apply {
                    put("id", "t1"); put("volume_id", "usb1"); put("source_type", "USB_HOST"); put("relative_path", "/a.flac")
                    put("uri", "tao-usb://usb1/a.flac"); put("title", "A"); put("artist", "Ar"); put("album", "Al")
                    putNull("genre"); put("duration_ms", 1_000L); put("sample_rate_hz", 96_000); put("bit_depth", 24)
                    put("mime_type", "audio/flac"); put("accent_color", 0xFF00D2FFL); putNull("secondary_color")
                })
                insert("volume_resume", null, ContentValues().apply {
                    put("volume_id", "usb1"); put("track_id", "t1"); put("position_ms", 42_000L); put("updated_at_ms", 9L)
                    put("context_type", "SCENE"); put("context_id", "calm")
                })
                insert("track_stats", null, ContentValues().apply {
                    put("track_id", "t1"); put("volume_id", "usb1"); put("first_seen_at", 0L); put("play_count", 5)
                })
            }
            close()
        }
        val db = openTaoMediaDatabase(context)
        // v4 changes no table of this file: the instant-start cache stays
        assertEquals(
            listOf(
                AudioTrack(
                    id = "t1", volumeId = "usb1", sourceType = StorageSourceType.USB_HOST, relativePath = "/a.flac",
                    uri = "tao-usb://usb1/a.flac", title = "A", artist = "Ar", album = "Al", genre = null, durationMs = 1_000L,
                    sampleRateHz = 96_000, bitDepth = 24, mimeType = "audio/flac", accentColorHex = 0xFF00D2FFL, secondaryColorHex = null
                )
            ),
            db.getTracksForVolume("usb1")
        )
        assertEquals(VolumeResumePoint("usb1", "t1", 42_000L, 9L, PlayContext.Extension("SCENE", "calm")), db.getResumePoint("usb1"))
        db.close()
        assertEquals("wal", pragma("journal_mode"))
        assertEquals("4", pragma("user_version"))
        // Left for the closed version to move
        assertEquals(listOf("scene_feedback", "track_features", "track_stats", "tracks", "volume_resume"), tables())
    }

    @Test
    fun newFileIsWalVersion4AndAnOlderReleaseRebuildsIt() = runBlocking {
        openTaoMediaDatabase(context).apply {
            saveResumePoint(VolumeResumePoint("usb1", "t7", 1_000L, 5L, PlayContext.Library))
            close()
        }
        assertEquals("wal", pragma("journal_mode"))
        assertEquals("4", pragma("user_version"))
        assertEquals(listOf("tracks", "volume_resume"), tables())
        // An older APK reinstalled over it: its onDowngrade rebuilds the file (resume points and
        // the track cache are lost, as with every downgrade) instead of failing to start
        LegacyHelper(context, dbName).apply {
            readableDatabase.rawQuery("SELECT count(*) FROM volume_resume", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            close()
        }
        assertEquals("3", pragma("user_version"))
    }
}
