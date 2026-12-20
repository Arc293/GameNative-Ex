package app.gamenative.ex.hubcap

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "registered_apps")
internal data class RegisteredApp(@PrimaryKey val appId: Int, val name: String, val registeredAt: Long, val buildId: String?)

@Entity(
    tableName = "registered_depots",
    primaryKeys = ["appId", "depotId"],
    foreignKeys = [ForeignKey(entity = RegisteredApp::class, parentColumns = ["appId"], childColumns = ["appId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("appId")],
)
internal data class RegisteredDepot(val appId: Int, val depotId: Int, val manifestId: String, val depotKeyHex: String, val manifestPath: String, val dlcAppId: Int?)

internal data class RegisteredBundle(
    @Embedded val app: RegisteredApp,
    @Relation(parentColumn = "appId", entityColumn = "appId") val depots: List<RegisteredDepot>,
)

@Dao
internal abstract class HubcapRegistrationDao {
    @Transaction @Query("SELECT * FROM registered_apps ORDER BY name COLLATE NOCASE")
    abstract fun observe(): Flow<List<RegisteredBundle>>

    @Transaction @Query("SELECT * FROM registered_apps WHERE appId = :appId")
    abstract suspend fun get(appId: Int): RegisteredBundle?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertApp(app: RegisteredApp)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertDepots(depots: List<RegisteredDepot>)

    @Query("DELETE FROM registered_apps WHERE appId = :appId")
    abstract suspend fun remove(appId: Int)

    @Query("SELECT COUNT(*) FROM registered_depots WHERE appId = :appId")
    abstract suspend fun depotCount(appId: Int): Int

    @Transaction
    open suspend fun replace(app: RegisteredApp, depots: List<RegisteredDepot>) {
        remove(app.appId)
        insertApp(app)
        insertDepots(depots)
    }
}

/** Deliberately separate from GameNative's Steam license database. */
@Database(entities = [RegisteredApp::class, RegisteredDepot::class], version = 1, exportSchema = false)
internal abstract class HubcapDatabase : RoomDatabase() {
    abstract fun registrations(): HubcapRegistrationDao
}
