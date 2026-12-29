package com.unify.storage

import androidx.room.*

@Entity
data class Peer(
    @PrimaryKey val id: String,
    val name: String,
    val os: String,
    val host: String,
    val port: Int,
    val cert: String,
    val seen: Long = 0,
    val clipboard: Boolean = true,
    val files: Boolean = true,
    val alerts: Boolean = false,
    val calls: Boolean = false,
    val ring: Boolean = false,
    val auto: Boolean = false,
)

@Entity
data class Record(@PrimaryKey val id: String, val name: String, val status: String, val at: Long)

@Dao
interface Data {
    @Query("select * from Peer") suspend fun peers(): List<Peer>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(p: Peer)

    @Query("delete from Peer where id=:id") suspend fun remove(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun record(r: Record)

    @Query("delete from Record where id not in (select id from Record order by at desc limit 50)")
    suspend fun prune()

    @Query("delete from Record") suspend fun clearHistory()

    @Query("select * from Record order by at desc limit 50")
    fun history(): kotlinx.coroutines.flow.Flow<List<Record>>
}

@androidx.room.Database(entities = [Peer::class, Record::class], version = 1, exportSchema = false)
abstract class Database : RoomDatabase() {
    abstract fun data(): Data
}
