package com.personalai.primary.di

import android.content.Context
import androidx.room.Room
import com.personalai.primary.ai.runtime.DynamicAsrEngine
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.runtime.DynamicEmbeddingEngine
import com.personalai.primary.ai.runtime.DynamicLlmEngine
import com.personalai.primary.data.db.CommandAuditDao
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.PairedRecorderDao
import com.personalai.primary.data.db.PrimaryDatabase
import com.personalai.primary.data.db.SessionBookmarkDao
import com.personalai.primary.data.db.SovereignSyncDao
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.remote.SovereignMirrorDao
import com.personalai.primary.remote.SovereignMirrorDatabase
import com.personalai.primary.security.DatabaseKeyManager
import com.personalai.primary.security.SqlCipherMigrationManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PrimaryModule {

    @Provides
    @Singleton
    fun providePrimaryDatabase(
        @ApplicationContext context: Context,
        keyManager: DatabaseKeyManager
    ): PrimaryDatabase {
        val passphraseHex = keyManager.getOrCreateDbPassphraseHex()
        SqlCipherMigrationManager.ensureDatabaseEncrypted(
            context = context,
            dbName = "primary_db",
            passphraseHex = passphraseHex
        )
        val factory = SupportOpenHelperFactory(passphraseHex.toByteArray(Charsets.UTF_8), null, false)
        return Room.databaseBuilder(
            context,
            PrimaryDatabase::class.java,
            "primary_db"
        )
            .openHelperFactory(factory)
            .addMigrations(
                PrimaryDatabase.MIGRATION_1_2,
                PrimaryDatabase.MIGRATION_2_3,
                PrimaryDatabase.MIGRATION_3_4,
                PrimaryDatabase.MIGRATION_4_5,
                PrimaryDatabase.MIGRATION_5_6,
                PrimaryDatabase.MIGRATION_6_7,
                PrimaryDatabase.MIGRATION_7_8,
                PrimaryDatabase.MIGRATION_8_9,
                PrimaryDatabase.MIGRATION_9_10,
                PrimaryDatabase.MIGRATION_10_11,
                PrimaryDatabase.MIGRATION_11_12
            )
            .build()
    }

    @Provides
    fun providePairedRecorderDao(db: PrimaryDatabase): PairedRecorderDao = db.pairedRecorderDao()

    @Provides
    fun provideCommandAuditDao(db: PrimaryDatabase): CommandAuditDao = db.commandAuditDao()

    @Provides
    fun provideSyncedContentDao(db: PrimaryDatabase): SyncedContentDao = db.syncedContentDao()

    @Provides
    fun provideTranscriptDao(db: PrimaryDatabase): TranscriptDao = db.transcriptDao()

    @Provides
    fun provideMemoryDao(db: PrimaryDatabase): MemoryDao = db.memoryDao()

    @Provides
    fun provideSovereignSyncDao(db: PrimaryDatabase): SovereignSyncDao = db.sovereignSyncDao()

    @Provides
    fun provideTranscriptChunkDao(db: PrimaryDatabase): TranscriptChunkDao = db.transcriptChunkDao()

    @Provides
    fun provideExecutiveIntelligenceDao(db: PrimaryDatabase): ExecutiveIntelligenceDao = db.executiveIntelligenceDao()

    @Provides
    fun provideSpeakerMeetingDao(db: PrimaryDatabase): SpeakerMeetingDao = db.speakerMeetingDao()

    @Provides
    fun provideExecutiveGraphDao(db: PrimaryDatabase): ExecutiveGraphDao = db.executiveGraphDao()

    @Provides
    fun provideSessionBookmarkDao(db: PrimaryDatabase): SessionBookmarkDao = db.sessionBookmarkDao()

    @Provides
    @Singleton
    fun provideSovereignMirrorDatabase(
        @ApplicationContext context: Context,
        keyManager: DatabaseKeyManager
    ): SovereignMirrorDatabase {
        val passphraseHex = keyManager.getOrCreateDbPassphraseHex()
        SqlCipherMigrationManager.ensureDatabaseEncrypted(
            context = context,
            dbName = "sovereign_mirror_db",
            passphraseHex = passphraseHex
        )
        val factory = SupportOpenHelperFactory(passphraseHex.toByteArray(Charsets.UTF_8), null, false)
        return Room.databaseBuilder(
            context,
            SovereignMirrorDatabase::class.java,
            "sovereign_mirror_db"
        )
            .openHelperFactory(factory)
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideSovereignMirrorDao(db: SovereignMirrorDatabase): SovereignMirrorDao = db.mirrorDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LocalAiBindingsModule {

    @Binds
    @Singleton
    abstract fun bindAsrEngine(impl: DynamicAsrEngine): AsrEngine

    @Binds
    @Singleton
    abstract fun bindLlmEngine(impl: DynamicLlmEngine): LlmEngine

    @Binds
    @Singleton
    abstract fun bindEmbeddingEngine(impl: DynamicEmbeddingEngine): EmbeddingEngine
}
