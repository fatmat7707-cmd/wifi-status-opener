package com.tamkeen.wifistatus

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import android.util.Base64
import java.security.MessageDigest

/**
 * Private, on-device storage for network-system identity, access points,
 * portal fingerprints, observations and encrypted access cards.
 * No network or cloud API is used by this database.
 */
class NetworkDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    private val appContext = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE network_systems (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                display_name TEXT NOT NULL,
                portal_host TEXT,
                gateway_ip TEXT,
                gateway_mac TEXT,
                public_ip TEXT,
                fingerprint_hash TEXT,
                confidence INTEGER NOT NULL DEFAULT 0,
                notes TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE access_points (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                system_id INTEGER,
                ssid TEXT NOT NULL,
                bssid TEXT,
                frequency_mhz INTEGER,
                first_seen INTEGER NOT NULL,
                last_seen INTEGER NOT NULL,
                is_favorite INTEGER NOT NULL DEFAULT 0,
                is_blocked INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(system_id) REFERENCES network_systems(id) ON DELETE SET NULL,
                UNIQUE(ssid, bssid)
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE portal_profiles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                system_id INTEGER NOT NULL,
                landing_url TEXT,
                host TEXT,
                page_fingerprint TEXT,
                detection_method TEXT,
                last_seen INTEGER NOT NULL,
                FOREIGN KEY(system_id) REFERENCES network_systems(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE saved_cards (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                system_id INTEGER NOT NULL,
                label TEXT NOT NULL,
                encrypted_value TEXT NOT NULL,
                initialization_vector TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER,
                status TEXT NOT NULL DEFAULT 'saved',
                last_result TEXT,
                usage_count INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(system_id) REFERENCES network_systems(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE network_observations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                system_id INTEGER,
                ssid TEXT,
                bssid TEXT,
                gateway_ip TEXT,
                gateway_mac TEXT,
                portal_host TEXT,
                public_ip TEXT,
                fingerprint_hash TEXT,
                observed_at INTEGER NOT NULL,
                FOREIGN KEY(system_id) REFERENCES network_systems(id) ON DELETE SET NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE monitor_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_type TEXT NOT NULL,
                message TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("CREATE INDEX idx_access_points_system ON access_points(system_id)")
        db.execSQL("CREATE INDEX idx_access_points_bssid ON access_points(bssid)")
        db.execSQL("CREATE INDEX idx_saved_cards_system ON saved_cards(system_id)")
        db.execSQL("CREATE INDEX idx_observations_time ON network_observations(observed_at)")
        db.execSQL("CREATE INDEX idx_portal_profiles_system ON portal_profiles(system_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Schema changes must be additive and versioned. Never erase user data here.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE saved_cards ADD COLUMN usage_count INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE saved_cards SET status = CASE WHEN last_used_at IS NULL THEN 'new' ELSE 'previously_used' END")
        }
        if (oldVersion < 3) {
            // Some v2 installs were created without this column; check before adding it.
            var hasUsageCount = false
            db.rawQuery("PRAGMA table_info(saved_cards)", null).use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0 && cursor.getString(nameIndex) == "usage_count") {
                        hasUsageCount = true
                        break
                    }
                }
            }
            if (!hasUsageCount) {
                db.execSQL("ALTER TABLE saved_cards ADD COLUMN usage_count INTEGER NOT NULL DEFAULT 0")
            }
        }
    }

    /** Creates a separate identity for an Internet system, not for an individual SSID. */
    fun createNetworkSystem(
        displayName: String,
        portalHost: String? = null,
        gatewayIp: String? = null,
        gatewayMac: String? = null,
        publicIp: String? = null,
        fingerprint: String? = null,
        confidence: Int = 0
    ): Long {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("display_name", displayName.trim().ifBlank { "منظومة إنترنت جديدة" })
            put("portal_host", portalHost)
            put("gateway_ip", gatewayIp)
            put("gateway_mac", gatewayMac)
            put("public_ip", publicIp)
            put("fingerprint_hash", fingerprint?.let(::sha256))
            put("confidence", confidence.coerceIn(0, 100))
            put("created_at", now)
            put("updated_at", now)
        }
        return writableDatabase.insertOrThrow("network_systems", null, values)
    }

    /** Records an access point independently so multiple SSIDs/BSSIDs can belong to one system. */
    fun recordAccessPoint(
        systemId: Long?,
        ssid: String,
        bssid: String?,
        frequencyMhz: Int?
    ): Long {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            if (systemId != null) put("system_id", systemId)
            put("ssid", ssid)
            put("bssid", bssid?.lowercase())
            if (frequencyMhz != null) put("frequency_mhz", frequencyMhz)
            put("last_seen", now)
        }
        val db = writableDatabase
        val existing = db.rawQuery(
            "SELECT id FROM access_points WHERE ssid = ? AND ifnull(bssid, '') = ifnull(?, '') LIMIT 1",
            arrayOf(ssid, bssid?.lowercase())
        )
        existing.use {
            if (it.moveToFirst()) {
                val id = it.getLong(0)
                db.update("access_points", values, "id = ?", arrayOf(id.toString()))
                return id
            }
        }
        values.put("first_seen", now)
        return db.insertOrThrow("access_points", null, values)
    }

    /** Saves the card only after the caller has obtained the user's consent. */
    fun saveCard(systemId: Long, label: String, cardNumber: String): Long {
        require(cardNumber.isNotBlank()) { "Card number cannot be empty" }
        val encrypted = CardVaultCrypto.encrypt(cardNumber.trim())
        val values = ContentValues().apply {
            put("system_id", systemId)
            put("label", label.trim().ifBlank { "كرت إنترنت" })
            put("encrypted_value", encrypted.cipherText)
            put("initialization_vector", encrypted.iv)
            put("created_at", System.currentTimeMillis())
            put("status", "new")
        }
        return writableDatabase.insertOrThrow("saved_cards", null, values)
    }

    /** Decrypts a card locally for use; callers should never log or transmit the returned value. */
    /** Returns the owning Internet-system ID without exposing the encrypted card value. */
    fun getCardSystemId(cardId: Long): Long? {
        readableDatabase.rawQuery(
            "SELECT system_id FROM saved_cards WHERE id = ? LIMIT 1",
            arrayOf(cardId.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun readCard(cardId: Long): String? {
        val cursor = readableDatabase.rawQuery(
            "SELECT encrypted_value, initialization_vector FROM saved_cards WHERE id = ? LIMIT 1",
            arrayOf(cardId.toString())
        )
        cursor.use {
            if (!it.moveToFirst()) return null
            return CardVaultCrypto.decrypt(it.getString(0), it.getString(1))
        }
    }

    fun recordObservation(
        systemId: Long?,
        ssid: String?,
        bssid: String?,
        gatewayIp: String?,
        gatewayMac: String?,
        portalHost: String?,
        publicIp: String?,
        fingerprint: String?
    ): Long {
        val values = ContentValues().apply {
            if (systemId != null) put("system_id", systemId)
            put("ssid", ssid)
            put("bssid", bssid?.lowercase())
            put("gateway_ip", gatewayIp)
            put("gateway_mac", gatewayMac)
            put("portal_host", portalHost)
            put("public_ip", publicIp)
            put("fingerprint_hash", fingerprint?.let(::sha256))
            put("observed_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("network_observations", null, values)
    }

    fun getNetworkSystems(): List<NetworkIdentityMatcher.SystemFingerprint> {
        val rows = mutableListOf<NetworkIdentityMatcher.SystemFingerprint>()
        readableDatabase.rawQuery(
            "SELECT id, display_name, portal_host, gateway_ip, gateway_mac, public_ip, fingerprint_hash FROM network_systems ORDER BY updated_at DESC", null
        ).use { c ->
            while (c.moveToNext()) rows += NetworkIdentityMatcher.SystemFingerprint(
                c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6)
            )
        }
        return rows
    }

    fun getAccessPointSystemId(ssid: String, bssid: String?): Long? {
        readableDatabase.rawQuery(
            "SELECT system_id FROM access_points WHERE ssid = ? AND ifnull(bssid, '') = ifnull(?, '') LIMIT 1",
            arrayOf(ssid, bssid?.lowercase())
        ).use { c -> return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }

    fun attachAccessPointToSystem(ssid: String, bssid: String?, systemId: Long): Int {
        val values = ContentValues().apply { put("system_id", systemId) }
        return writableDatabase.update("access_points", values,
            "ssid = ? AND ifnull(bssid, '') = ifnull(?, '')", arrayOf(ssid, bssid?.lowercase()))
    }

    fun updateSystemEvidence(systemId: Long, portalHost: String? = null, gatewayIp: String? = null,
        gatewayMac: String? = null, publicIp: String? = null, fingerprint: String? = null): Int {
        val values = ContentValues().apply {
            if (!portalHost.isNullOrBlank()) put("portal_host", portalHost.lowercase())
            if (!gatewayIp.isNullOrBlank()) put("gateway_ip", gatewayIp)
            if (!gatewayMac.isNullOrBlank()) put("gateway_mac", gatewayMac.lowercase())
            if (!publicIp.isNullOrBlank()) put("public_ip", publicIp)
            if (!fingerprint.isNullOrBlank()) put("fingerprint_hash", sha256(fingerprint))
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update("network_systems", values, "id = ?", arrayOf(systemId.toString()))
    }

    data class AccessPointSummary(
        val id: Long, val systemId: Long?, val ssid: String, val bssid: String?,
        val frequencyMhz: Int, val favorite: Boolean, val blocked: Boolean, val lastSeen: Long
    )

    fun getAccessPoints(): List<AccessPointSummary> {
        val rows = mutableListOf<AccessPointSummary>()
        readableDatabase.rawQuery(
            "SELECT id, system_id, ssid, bssid, frequency_mhz, is_favorite, is_blocked, last_seen FROM access_points ORDER BY is_favorite DESC, last_seen DESC",
            null
        ).use { c ->
            while (c.moveToNext()) rows += AccessPointSummary(
                c.getLong(0), if (c.isNull(1)) null else c.getLong(1), c.getString(2),
                c.getString(3), c.getInt(4), c.getInt(5) == 1, c.getInt(6) == 1, c.getLong(7)
            )
        }
        return rows
    }

    fun savePortalProfile(systemId: Long, landingUrl: String?, host: String?, pageFingerprint: String?) {
        val values = ContentValues().apply {
            put("system_id", systemId)
            put("landing_url", landingUrl)
            put("host", host?.lowercase())
            put("page_fingerprint", pageFingerprint)
            put("detection_method", "http_redirect_and_local_page_hash")
            put("last_seen", System.currentTimeMillis())
        }
        writableDatabase.insert("portal_profiles", null, values)
    }

    /** Records a user-confirmed successful use; merely displaying or copying a card is not use. */
    fun confirmCardUsed(cardId: Long, current: Boolean): Int {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val systemId = db.rawQuery("SELECT system_id FROM saved_cards WHERE id = ?",
                arrayOf(cardId.toString())).use { c -> if (c.moveToFirst()) c.getLong(0) else return 0 }
            if (current) {
                db.execSQL("UPDATE saved_cards SET status = 'previously_used' WHERE system_id = ? AND status = 'current'",
                    arrayOf(systemId))
            }
            db.execSQL("UPDATE saved_cards SET status = ?, last_used_at = ?, last_result = ?, usage_count = usage_count + 1 WHERE id = ?",
                arrayOf(if (current) "current" else "previously_used", now,
                    if (current) "user_confirmed_current" else "user_confirmed_used", cardId))
            db.setTransactionSuccessful()
            return 1
        } finally { db.endTransaction() }
    }

    /** Expiry is never inferred from a failed login; this is called only after explicit user confirmation. */
    fun confirmCardExpired(cardId: Long): Int {
        val values = ContentValues().apply {
            put("status", "expired")
            put("last_result", "user_confirmed_expired")
        }
        return writableDatabase.update("saved_cards", values, "id = ?", arrayOf(cardId.toString()))
    }

    fun deleteCard(cardId: Long): Int =
        writableDatabase.delete("saved_cards", "id = ?", arrayOf(cardId.toString()))

    fun getEvents(): List<Pair<String, Long>> {
        val rows = mutableListOf<Pair<String, Long>>()
        readableDatabase.rawQuery(
            "SELECT event_type || ': ' || message, created_at FROM monitor_events ORDER BY created_at DESC LIMIT 2000",
            null
        ).use { c -> while (c.moveToNext()) rows += c.getString(0) to c.getLong(1) }
        return rows
    }

    data class SavedCardSummary(
        val id: Long,
        val systemName: String,
        val label: String,
        val createdAt: Long,
        val status: String,
        val lastUsedAt: Long?,
        val usageCount: Int
    )

    fun getSavedCards(): List<SavedCardSummary> {
        val cards = mutableListOf<SavedCardSummary>()
        readableDatabase.rawQuery(
            """SELECT c.id, s.display_name, c.label, c.created_at, c.status, c.last_used_at, c.usage_count
               FROM saved_cards c JOIN network_systems s ON s.id = c.system_id
               ORDER BY c.created_at DESC""", null
        ).use { cursor ->
            while (cursor.moveToNext()) cards += SavedCardSummary(
                cursor.getLong(0), cursor.getString(1), cursor.getString(2),
                cursor.getLong(3), cursor.getString(4),
                if (cursor.isNull(5)) null else cursor.getLong(5), cursor.getInt(6)
            )
        }
        return cards
    }


    /** Returns the most recently observed HTML landing page for a known Internet system. */
    fun getLatestPortalUrl(systemId: Long): String? {
        readableDatabase.rawQuery(
            "SELECT landing_url FROM portal_profiles WHERE system_id = ? AND landing_url IS NOT NULL AND trim(landing_url) != '' ORDER BY last_seen DESC LIMIT 1",
            arrayOf(systemId.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    fun getSavedCardsForSystem(systemId: Long): List<SavedCardSummary> {
        val cards = mutableListOf<SavedCardSummary>()
        readableDatabase.rawQuery(
            """SELECT c.id, s.display_name, c.label, c.created_at, c.status, c.last_used_at, c.usage_count
               FROM saved_cards c JOIN network_systems s ON s.id = c.system_id
               WHERE c.system_id = ? ORDER BY c.created_at DESC""",
            arrayOf(systemId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) cards += SavedCardSummary(
                cursor.getLong(0), cursor.getString(1), cursor.getString(2),
                cursor.getLong(3), cursor.getString(4),
                if (cursor.isNull(5)) null else cursor.getLong(5), cursor.getInt(6)
            )
        }
        return cards
    }

    fun setAccessPointFlags(id: Long, favorite: Boolean? = null, blocked: Boolean? = null): Int {
        val values = ContentValues()
        if (favorite != null) values.put("is_favorite", if (favorite) 1 else 0)
        if (blocked != null) values.put("is_blocked", if (blocked) 1 else 0)
        if (values.size() == 0) return 0
        return writableDatabase.update("access_points", values, "id = ?", arrayOf(id.toString()))
    }

    fun recordEvent(type: String, message: String): Long {
        val values = ContentValues().apply {
            put("event_type", type)
            put("message", message)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("monitor_events", null, values)
    }


    /** Creates a portable snapshot; card values exist only in memory before encryption by SecureBackup. */
    fun exportBackupJson(): String {
        val root = JSONObject().put("backupVersion", 1).put("createdAt", System.currentTimeMillis())
        val prefs = appContext.getSharedPreferences("wifi_memory", Context.MODE_PRIVATE)
        val portalSet = JSONArray()
        (prefs.getStringSet("portals", emptySet()) ?: emptySet()).forEach { portalSet.put(it) }
        root.put("settings", JSONObject()
            .put("scan_interval_minutes", prefs.getInt("scan_interval_minutes", 5))
            .put("battery_saver", prefs.getBoolean("battery_saver", true))
            .put("schedule_enabled", prefs.getBoolean("schedule_enabled", false))
            .put("schedule_start_minute", prefs.getInt("schedule_start_minute", 8 * 60))
            .put("schedule_end_minute", prefs.getInt("schedule_end_minute", 22 * 60))
            .put("portals", portalSet))
        val tables = listOf("network_systems", "access_points", "portal_profiles",
            "network_observations", "monitor_events", "saved_cards")
        tables.forEach { table ->
            val rows = JSONArray()
            readableDatabase.rawQuery("SELECT * FROM $table", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until cursor.columnCount) {
                        val name = cursor.getColumnName(i)
                        if (table == "saved_cards" && (name == "encrypted_value" || name == "initialization_vector")) continue
                        when (cursor.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> row.put(name, JSONObject.NULL)
                            android.database.Cursor.FIELD_TYPE_INTEGER -> row.put(name, cursor.getLong(i))
                            android.database.Cursor.FIELD_TYPE_FLOAT -> row.put(name, cursor.getDouble(i))
                            android.database.Cursor.FIELD_TYPE_BLOB -> row.put(name, Base64.encodeToString(cursor.getBlob(i), Base64.NO_WRAP))
                            else -> row.put(name, cursor.getString(i))
                        }
                    }
                    if (table == "saved_cards") {
                        val encrypted = cursor.getString(cursor.getColumnIndexOrThrow("encrypted_value"))
                        val iv = cursor.getString(cursor.getColumnIndexOrThrow("initialization_vector"))
                        row.put("cardNumber", CardVaultCrypto.decrypt(encrypted, iv))
                    }
                    rows.put(row)
                }
            }
            root.put(table, rows)
        }
        return root.toString()
    }

    /** Replaces the local snapshot atomically and re-encrypts every card with this device's Keystore key. */
    fun restoreBackupJson(json: String) {
        val root = JSONObject(json)
        require(root.optInt("backupVersion") == 1) { "إصدار النسخة الاحتياطية غير مدعوم." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("saved_cards", "portal_profiles", "access_points", "network_observations",
                "monitor_events", "network_systems").forEach { db.delete(it, null, null) }
            listOf("network_systems", "access_points", "portal_profiles",
                "network_observations", "monitor_events", "saved_cards").forEach { table ->
                val rows = root.optJSONArray(table) ?: JSONArray()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val values = ContentValues()
                    val keys = row.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (table == "saved_cards" && key == "cardNumber") continue
                        val value = row.get(key)
                        when {
                            value == JSONObject.NULL -> values.putNull(key)
                            value is Boolean -> values.put(key, if (value) 1 else 0)
                            value is Number -> {
                                val number = value.toDouble()
                                if (number == number.toLong().toDouble()) values.put(key, number.toLong())
                                else values.put(key, number)
                            }
                            else -> values.put(key, value.toString())
                        }
                    }
                    if (table == "saved_cards") {
                        val card = row.optString("cardNumber")
                        require(card.isNotBlank()) { "تحتوي النسخة على كرت فارغ أو غير صالح." }
                        val encrypted = CardVaultCrypto.encrypt(card)
                        values.put("encrypted_value", encrypted.cipherText)
                        values.put("initialization_vector", encrypted.iv)
                    }
                    db.insertOrThrow(table, null, values)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val settings = root.optJSONObject("settings")
        if (settings != null) {
            val portalSet = mutableSetOf<String>()
            val savedPortals = settings.optJSONArray("portals") ?: JSONArray()
            for (i in 0 until savedPortals.length()) portalSet += savedPortals.optString(i)
            appContext.getSharedPreferences("wifi_memory", Context.MODE_PRIVATE).edit()
                .putInt("scan_interval_minutes", settings.optInt("scan_interval_minutes", 5).coerceIn(1, 30))
                .putBoolean("battery_saver", settings.optBoolean("battery_saver", true))
                .putBoolean("schedule_enabled", settings.optBoolean("schedule_enabled", false))
                .putInt("schedule_start_minute", settings.optInt("schedule_start_minute", 8 * 60).coerceIn(0, 1439))
                .putInt("schedule_end_minute", settings.optInt("schedule_end_minute", 22 * 60).coerceIn(0, 1439))
                .putStringSet("portals", portalSet)
                .putBoolean("monitor_enabled", false)
                .apply()
        }
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val DATABASE_NAME = "wifi_network_manager.db"
        private const val DATABASE_VERSION = 3

        @Volatile private var instance: NetworkDatabase? = null

        fun getInstance(context: Context): NetworkDatabase =
            instance ?: synchronized(this) {
                instance ?: NetworkDatabase(context.applicationContext).also { instance = it }
            }
    }
}
