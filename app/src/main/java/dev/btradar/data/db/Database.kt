package dev.btradar.data.db

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Latest known state of a device. List-valued fields use the encodings in [Codec]. */
@Entity(tableName = "devices", indices = [Index("lastSeen")])
data class DeviceEntity(
    @PrimaryKey val address: String,
    val addressType: String,
    val advertisedName: String?,
    val systemName: String?,
    val lastRssi: Int,
    val smoothedRssi: Double,
    val txPowerLevel: Int?,
    val manufacturerData: String,
    val serviceUuids: String,
    val serviceData: String,
    val solicitationUuids: String,
    val advertiseFlags: Int?,
    val rawAdvertisementHex: String?,
    val connectable: Boolean?,
    val legacy: Boolean?,
    val primaryPhy: Int?,
    val secondaryPhy: Int?,
    val advertisingSid: Int?,
    val periodicAdvertisingInterval: Int?,
    val deviceType: Int?,
    val firstSeen: Long,
    val lastSeen: Long,
    val observationCount: Long,
)

/** Down-sampled RSSI history (at most one row per device per second). */
@Entity(tableName = "observations", indices = [Index("address"), Index("timestamp")])
data class ObservationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val address: String,
    val timestamp: Long,
    val rssi: Int,
)

/** Median RSSI captured from a reference device at a known distance. */
@Entity(tableName = "calibration_points", indices = [Index("address")])
data class CalibrationPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val address: String,
    val deviceName: String?,
    val distanceMeters: Double,
    val medianRssi: Double,
    val stdDev: Double,
    val sampleCount: Int,
    val timestamp: Long,
)

@Dao
interface CalibrationDao {
    @Insert
    suspend fun insert(point: CalibrationPointEntity): Long

    @Query("SELECT * FROM calibration_points ORDER BY address, distanceMeters, timestamp")
    fun observeAll(): Flow<List<CalibrationPointEntity>>

    @Query("DELETE FROM calibration_points WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM calibration_points WHERE address = :address")
    suspend fun deleteForDevice(address: String)
}

@Dao
interface DeviceDao {
    @Upsert
    suspend fun upsertDevices(devices: List<DeviceEntity>)

    @Insert
    suspend fun insertObservations(observations: List<ObservationEntity>)

    @Query("SELECT * FROM devices WHERE address = :address")
    suspend fun getDevice(address: String): DeviceEntity?

    @Query("SELECT * FROM devices WHERE address = :address")
    fun observeDevice(address: String): Flow<DeviceEntity?>

    @Query("SELECT * FROM devices ORDER BY lastSeen DESC")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query(
        "SELECT * FROM (SELECT * FROM observations WHERE address = :address " +
            "ORDER BY timestamp DESC LIMIT :limit) ORDER BY timestamp ASC",
    )
    suspend fun recentObservations(address: String, limit: Int): List<ObservationEntity>

    @Query("DELETE FROM observations WHERE timestamp < :cutoff")
    suspend fun pruneObservations(cutoff: Long): Int

    @Query("DELETE FROM devices WHERE lastSeen < :cutoff")
    suspend fun pruneDevices(cutoff: Long): Int

    @Query("DELETE FROM observations")
    suspend fun clearObservations()

    @Query("DELETE FROM devices")
    suspend fun clearDevices()

    @Query("SELECT COUNT(*) FROM devices")
    fun observeDeviceCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM observations")
    fun observeObservationCount(): Flow<Int>
}

@Database(
    entities = [DeviceEntity::class, ObservationEntity::class, CalibrationPointEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao
    abstract fun calibrationDao(): CalibrationDao
}
