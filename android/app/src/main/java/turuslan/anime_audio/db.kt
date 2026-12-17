package turuslan.anime_audio

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert

const val serverKey = "server"

@Entity
data class DbMediaRoot(
    @PrimaryKey val rootUid: Uid,
    val lastItemUid: Uid,
    val lastItemTime: Time?,
    val lastListenTime: Time,
)

@Entity
data class DbKv(
    @PrimaryKey val key: String,
    val value: String,
)

@Dao
interface DbDao {
    @Query("""SELECT value FROM DbKv WHERE `key` = :key""")
    suspend fun kvGet(key: String): String?

    @Upsert
    suspend fun kvSet(kv: DbKv)

    @Query("""SELECT * FROM DbMediaRoot""")
    suspend fun mediaRoots(): List<DbMediaRoot>

    @Query("""SELECT * FROM DbMediaRoot WHERE rootUid = :rootUid""")
    suspend fun mediaRoot(rootUid: Uid): DbMediaRoot?

    @Upsert
    suspend fun updateTime(roots: List<DbMediaRoot>)
}

@Database(
    entities = [
        DbMediaRoot::class,
        DbKv::class,
    ],
    version = 1,
)
abstract class DbRoom : RoomDatabase() {
    abstract fun dao(): DbDao
}

class Db(context: Context) {
    private val room = Room.databaseBuilder(context, DbRoom::class.java, "db").build()
    val dao = room.dao()

    suspend fun syncTimeMerge(
        roots1: List<DbMediaRoot>, roots2: List<DbMediaRoot>
    ): List<DbMediaRoot> {
        val map1 = roots1.associateBy { it.rootUid }.toMutableMap()
        val changes = roots2.filter { root2 ->
            map1[root2.rootUid]?.let { root1 -> root1.lastListenTime < root2.lastListenTime }
                ?: true
        }
        dao.updateTime(changes)
        for (root2 in changes) {
            map1[root2.rootUid] = root2
        }
        return map1.values.toList()
    }
}

var _db: Db? = null
val db get() = _db!!
