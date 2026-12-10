package com.personalai.primary.di

import android.content.Context
import androidx.room.Room
import com.personalai.primary.ai.asr.AsrRuntimeEngine
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.embeddings.EmbeddingRuntimeEngine
import com.personalai.primary.ai.llm.LiteRtLmEngine
import com.personalai.primary.data.db.CommandAuditDao
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.PairedRecorderDao
import com.personalai.primary.data.db.PrimaryDatabase
import com.personalai.primary.data.db.SovereignSyncDao
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.remote.SovereignMirrorDao
import com.personalai.primary.remote.SovereignMirrorDatabase
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PrimaryModule {

    @Provides
    @Singleton
    fun providePrimaryDatabase(@ApplicationContext context: Context): PrimaryDatabase {
        return Room.databaseBuilder(
            context,
            PrimaryDatabase::class.java,
            "primary_db"
        )
            .addMigrations(
                PrimaryDatabase.MIGRATION_1_2,
                PrimaryDatabase.MIGRATION_2_3,
                PrimaryDatabase.MIGRATION_3_4,
                PrimaryDatabase.MIGRATION_4_5,
                PrimaryDatabase.MIGRATION_5_6,
                PrimaryDatabase.MIGRATION_6_7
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
    @Singleton
    fun provideSovereignMirrorDatabase(@ApplicationContext context: Context): SovereignMirrorDatabase {
        return Room.databaseBuilder(
            context,
            SovereignMirrorDatabase::class.java,
            "sovereign_mirror_db"
        )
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
    abstract fun bindAsrEngine(impl: AsrRuntimeEngine): AsrEngine

    @Binds
    @Singleton
    abstract fun bindLlmEngine(impl: LiteRtLmEngine): LlmEngine

    @Binds
    @Singleton
    abstract fun bindEmbeddingEngine(impl: EmbeddingRuntimeEngine): EmbeddingEngine
}
