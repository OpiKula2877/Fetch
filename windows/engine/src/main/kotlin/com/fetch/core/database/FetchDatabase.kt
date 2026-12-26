package com.fetch.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import javax.inject.Singleton

/** The phone's database, table for table: a backup made on one opens on the other. */
@Database(
    entities = [
        ContactEntity::class, SessionEntity::class, ConversationEntity::class, MessageEntity::class,
        ReactionEntity::class, OutboxEntity::class, SequenceEntity::class, SenderChainEntity::class,
        GroupMemberEntity::class, ProcessedEventEntity::class, PendingFrameEntity::class,
        ServerEntity::class, ServerKeyEntity::class, ServerLogEntity::class, ServerWaitingEntity::class, ServerAssetEntity::class,
        InviteCodeEntity::class, PollVoteEntity::class, CallEntity::class,
        StickerEntity::class, ClipEntity::class, FileEntity::class, ScheduledEntity::class,
        LinkedComputerEntity::class, LinkChangeEntity::class, LinkDoneEntity::class, LinkWaitingEntity::class, LinkStateEntity::class,
        StoryEntity::class, StoryViewEntity::class, StoryNoteEntity::class, StreakEntity::class, KeptPhotoEntity::class,
    ],
    version = 11,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11)],
    exportSchema = true,
)
abstract class FetchDatabase : RoomDatabase() {
    abstract fun contacts(): ContactDao
    abstract fun sessions(): SessionDao
    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun reactions(): ReactionDao
    abstract fun outbox(): OutboxDao
    abstract fun sequences(): SequenceDao
    abstract fun groups(): GroupDao
    abstract fun events(): EventDao
    abstract fun servers(): ServerDao
    abstract fun calls(): CallDao
    abstract fun library(): LibraryDao
    abstract fun files(): FileDao
    abstract fun scheduled(): ScheduledDao
    abstract fun link(): LinkDao
    abstract fun stories(): StoryDao

    companion object {
        const val NAME = "fetch.db"
    }
}

/** Brings everything written so far into the one file a backup copies. */
fun FetchDatabase.settle() = runBlocking { useWriterConnection { c -> c.usePrepared("PRAGMA wal_checkpoint(FULL)") { it.step() } } }

fun FetchDatabase.empty() = runBlocking {
    useWriterConnection { c ->
        val tables = c.usePrepared("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%'") { s -> buildList { while (s.step()) add(s.getText(0)) } }
        c.immediateTransaction { tables.forEach { t -> usePrepared("DELETE FROM `$t`") { it.step() } } }
    }
}

/** Supplies the passphrase; kept by [com.fetch.core.data.KeyVault]. */
fun interface DatabaseKeyProvider {
    fun databaseKey(): ByteArray
}

@Module
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context, keys: DatabaseKeyProvider): FetchDatabase =
        Room.databaseBuilder<FetchDatabase>(context.getDatabasePath(FetchDatabase.NAME).absolutePath)
            .setDriver(CipherDriver(keys.databaseKey()))
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .addCallback(LinkTables.installer)
            .build()

    @Provides fun contacts(db: FetchDatabase) = db.contacts()
    @Provides fun sessions(db: FetchDatabase) = db.sessions()
    @Provides fun conversations(db: FetchDatabase) = db.conversations()
    @Provides fun messages(db: FetchDatabase) = db.messages()
    @Provides fun reactions(db: FetchDatabase) = db.reactions()
    @Provides fun outbox(db: FetchDatabase) = db.outbox()
    @Provides fun sequences(db: FetchDatabase) = db.sequences()
    @Provides fun groups(db: FetchDatabase) = db.groups()
    @Provides fun events(db: FetchDatabase) = db.events()
    @Provides fun servers(db: FetchDatabase) = db.servers()
    @Provides fun calls(db: FetchDatabase) = db.calls()
    @Provides fun library(db: FetchDatabase) = db.library()
    @Provides fun files(db: FetchDatabase) = db.files()
    @Provides fun scheduled(db: FetchDatabase) = db.scheduled()
    @Provides fun link(db: FetchDatabase) = db.link()
    @Provides fun stories(db: FetchDatabase) = db.stories()
}
