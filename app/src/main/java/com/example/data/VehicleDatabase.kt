package com.example.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "vehicles")
data class VehicleEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val modelName: String,
    val makeName: String,
    val vehicleClass: String,
    val dlcFileName: String,
    val dlcFolderPath: String,
    val dlcUriString: String,
    val nestedRpfPath: String?,
    val yftEntryPath: String?,
    val yftHiEntryPath: String?,
    val ytdEntryPath: String?,
    val status: String,
    val errorMessage: String?,
    val thumbnailPath: String?,
    val isFavorite: Boolean = false,
    val lastViewedAt: Long = 0L,
    val vertexCount: Int = 0,
    val triangleCount: Int = 0,
    val activeLod: Int = -1,
    val cachedDirPath: String? = null,
    val scannedAt: Long = System.currentTimeMillis()
)

@Dao
interface VehicleDao {
    @Query("SELECT * FROM vehicles ORDER BY displayName COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE isFavorite = 1 ORDER BY displayName COLLATE NOCASE ASC")
    fun observeFavorites(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE lastViewedAt > 0 ORDER BY lastViewedAt DESC LIMIT 12")
    fun observeRecentlyViewed(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VehicleEntity?

    @Query("SELECT * FROM vehicles")
    suspend fun getAllSnapshot(): List<VehicleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(vehicles: List<VehicleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(vehicle: VehicleEntity)

    @Query("UPDATE vehicles SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE vehicles SET lastViewedAt = :timestamp WHERE id = :id")
    suspend fun markViewed(id: String, timestamp: Long)

    @Query(
        "UPDATE vehicles SET status = :status, errorMessage = :errorMessage, " +
            "vertexCount = :verts, triangleCount = :tris, activeLod = :lod, cachedDirPath = :cacheDir WHERE id = :id"
    )
    suspend fun updateDecodeResult(
        id: String,
        status: String,
        errorMessage: String?,
        verts: Int,
        tris: Int,
        lod: Int,
        cacheDir: String?
    )

    @Query("UPDATE vehicles SET thumbnailPath = :path WHERE id = :id")
    suspend fun updateThumbnail(id: String, path: String)

    @Query("DELETE FROM vehicles")
    suspend fun clearAll()
}

@Database(entities = [VehicleEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
}
