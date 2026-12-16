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
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Schema v1 / v3 / v4 handling on a real SQLite file (bundled driver). The same scenarios run on
 * the device with the framework driver in platform:android-storage's TaoMediaDatabaseUpgradeTest.
 * Moving the smart library tables out of a v3 file is tested with the closed database
 * (in the closed edition); here: this class leaves them alone.
 */
class TaoMediaDatabaseJvmTest {

    private val dir: File = Files.createTempDirectory("taodb").toFile()
    private val path = File(dir, TaoMediaDatabase.DB_NAME).path
    private val driver = BundledSQLiteDriver()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun newDb() = TaoMediaDatabase(driver, path)

    private fun raw(block: (SQLiteConnection) -> Unit) {
        val c = driver.open(path)
        try { block(c) } finally { c.close() }
    }

    private fun query(sql: String): List<String> {
        val out = ArrayList<String>()
        raw { c -> c.prepare(sql).use { st -> while (st.step()) out.add(st.getText(0)) } }
        return out
    }

    private fun tables() = query("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")

    /** The exact v1 schema of release 1.0 (commit 64eea34), with one resume point. */
    private fun createV1Database() = raw { db ->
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
        db.execSQL("INSERT INTO volume_resume VALUES ('usb1', 't7', 61000, 123)")
        db.execSQL("PRAGMA user_version = 1")
    }

    /** A v3 file as release 2.x left it (all five tables), with a track, a resume point and play history. */
    private fun createV3Database() = raw { db ->
        db.prepare("PRAGMA journal_mode=WAL").use { it.step() }
        db.execSQL(
            "CREATE TABLE tracks (id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, source_type TEXT NOT NULL, " +
                "relative_path TEXT NOT NULL, uri TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, " +
                "album TEXT NOT NULL, genre TEXT, duration_ms INTEGER NOT NULL, sample_rate_hz INTEGER, " +
                "bit_depth INTEGER, mime_type TEXT NOT NULL, accent_color INTEGER, secondary_color INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE volume_resume (volume_id TEXT PRIMARY KEY, track_id TEXT NOT NULL, " +
                "position_ms INTEGER NOT NULL, updated_at_ms INTEGER NOT NULL, context_type TEXT, context_id TEXT)"
        )
        db.execSQL(
            "CREATE TABLE track_stats (track_id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, first_seen_at INTEGER NOT NULL, " +
                "play_count INTEGER NOT NULL DEFAULT 0, complete_count INTEGER NOT NULL DEFAULT 0, " +
                "skip_count INTEGER NOT NULL DEFAULT 0, last_played_at INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE track_features (track_id TEXT PRIMARY KEY, volume_id TEXT NOT NULL, duration_ms INTEGER NOT NULL, " +
                "analyzer_version INTEGER NOT NULL, source TEXT NOT NULL, loudness_db REAL, dynamic_db REAL, onset_rate REAL, " +
                "bpm REAL, bpm_confidence REAL, pulse_clarity REAL, brightness REAL, bass_ratio REAL, energy REAL, " +
                "failed_count INTEGER NOT NULL DEFAULT 0, analyzed_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE scene_feedback (track_id TEXT NOT NULL, volume_id TEXT NOT NULL, scene TEXT NOT NULL, " +
                "plays INTEGER NOT NULL DEFAULT 0, skips INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (track_id, scene))"
        )
        db.execSQL(
            "INSERT INTO tracks VALUES ('t1', 'usb1', 'USB_HOST', '/a.flac', 'tao-usb://usb1/a.flac', 'A', 'Ar', 'Al', " +
                "NULL, 1000, 96000, 24, 'audio/flac', 4278243071, NULL)"
        )
        db.execSQL("INSERT INTO volume_resume VALUES ('usb1', 't1', 42000, 9, 'SCENE', 'calm')")
        db.execSQL("INSERT INTO track_stats VALUES ('t1', 'usb1', 0, 5, 4, 1, 77)")
        db.execSQL("PRAGMA user_version = 3")
    }

    private fun track(id: String, path: String, genre: String? = null) = AudioTrack(
        id = id, volumeId = "usb1", sourceType = StorageSourceType.USB_HOST, relativePath = path,
        uri = "tao-usb://usb1$path", title = id, artist = "A", album = "B", genre = genre, durationMs = 1_000L,
        sampleRateHz = 44_100, bitDepth = null, mimeType = "audio/flac", accentColorHex = 0xFF00D2FFL, secondaryColorHex = null
    )

    @Test
    fun newDatabaseIsWalAndVersion4WithOnlyTheOpenTables() = runBlocking {
        val db = newDb()
        assertNull(db.getResumePoint("usb1"))
        db.close()
        assertEquals(listOf("wal"), query("PRAGMA journal_mode"))
        assertEquals(listOf("4"), query("PRAGMA user_version"))
        assertEquals(listOf("tracks", "volume_resume"), tables())
    }

    @Test
    fun resumePointSurvivesAndGainsContext() = runBlocking {
        createV1Database()
        val db = newDb()
        val old = db.getResumePoint("usb1")!!
        assertEquals(VolumeResumePoint("usb1", "t7", 61_000L, 123L, PlayContext.Library), old)

        db.saveResumePoint(old.copy(context = PlayContext.Extension("SMART", "frequent")))
        assertEquals(PlayContext.Extension("SMART", "frequent"), db.getResumePoint("usb1")!!.context)
        db.close()
        assertEquals(listOf("4"), query("PRAGMA user_version"))
    }

    @Test
    fun v3UpgradeKeepsTracksAndResumePointsAndLeavesTheSmartLibraryTables() = runBlocking {
        createV3Database()
        val db = newDb()
        assertEquals(listOf("t1"), db.getTracksForVolume("usb1").map { it.id })
        assertEquals(
            VolumeResumePoint("usb1", "t1", 42_000L, 9L, PlayContext.Extension("SCENE", "calm")),
            db.getResumePoint("usb1")
        )
        db.close()
        assertEquals(listOf("4"), query("PRAGMA user_version"))
        // For the closed database to copy: untouched, rows included
        assertEquals(
            listOf("scene_feedback", "track_features", "track_stats", "tracks", "volume_resume"),
            tables()
        )
        assertEquals(listOf("5"), query("SELECT play_count FROM track_stats WHERE track_id = 't1'"))
    }

    @Test
    fun downgradeFromANewerSchemaRebuilds() = runBlocking {
        newDb().apply { saveResumePoint(VolumeResumePoint("usb1", "t1", 1L, 1L, PlayContext.Library)); close() }
        raw { it.execSQL("PRAGMA user_version = 99") }
        val db = newDb()
        assertNull(db.getResumePoint("usb1"))
        db.close()
        assertEquals(listOf("4"), query("PRAGMA user_version"))
    }

    @Test
    fun v4FileIsOpenedAsIs() = runBlocking {
        newDb().apply {
            replaceTracksForVolume("usb1", listOf(track("t1", "/b.flac", "Jazz"), track("t2", "/A.flac")))
            saveResumePoint(VolumeResumePoint("usb1", "t2", 5_000L, 77L, PlayContext.Extension("SCENE", "calm")))
            close()
        }
        val db = newDb()
        // Not an upgrade: the track cache is kept
        assertEquals(listOf("t2", "t1"), db.getTracksForVolume("usb1").map { it.id })
        assertEquals(track("t1", "/b.flac", "Jazz"), db.getTracksForVolume("usb1")[1])
        assertEquals(PlayContext.Extension("SCENE", "calm"), db.getResumePoint("usb1")!!.context)
        db.close()
    }

    @Test
    fun upgradeFromV1DropsOnlyTheTrackCache() = runBlocking {
        createV1Database()
        raw {
            it.execSQL(
                "INSERT INTO tracks VALUES ('t1', 'usb1', 'USB_HOST', '/a.flac', 'u', 't', 'a', 'b', NULL, 1, NULL, NULL, 'audio/flac', NULL, NULL)"
            )
        }
        val db = newDb()
        assertTrue(db.getTracksForVolume("usb1").isEmpty())
        assertEquals("t7", db.getResumePoint("usb1")!!.trackId)
        db.close()
    }

    @Test
    fun replaceTracksIsPerVolume() = runBlocking {
        val db = newDb()
        db.replaceTracksForVolume("usb1", listOf(track("t1", "/a.flac")))
        db.replaceTracksForVolume("usb2", listOf(track("t9", "/z.flac").copy(volumeId = "usb2")))
        db.replaceTracksForVolume("usb1", listOf(track("t3", "/c.flac")))
        assertEquals(listOf("t3"), db.getTracksForVolume("usb1").map { it.id })
        assertEquals(listOf("t9"), db.getTracksForVolume("usb2").map { it.id })
        db.clearAllTracks()
        assertTrue(db.getTracksForVolume("usb2").isEmpty())
        db.close()
    }
}
