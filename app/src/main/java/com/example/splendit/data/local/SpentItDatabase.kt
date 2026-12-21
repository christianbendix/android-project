package com.example.splendit.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The phone's copy of the group data (offline reading) and the outbox of writes waiting for the
 * server (background retry). Both survive the app being killed.
 */
@Database(
    entities = [CachedRecord::class, CachedUser::class, SyncMeta::class, OutboxEntry::class],
    version = 1
)
abstract class SpentItDatabase : RoomDatabase() {
    abstract fun cache(): CacheDao
    abstract fun outbox(): OutboxDao

    companion object {
        const val NAME = "spentit.db"

        fun open(context: Context, name: String = NAME): SpentItDatabase =
            Room.databaseBuilder(context, SpentItDatabase::class.java, name).build()
    }
}
