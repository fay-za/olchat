package com.olchat.app.di

import android.content.Context
import androidx.room.Room
import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.security.KeystoreSecretStore
import com.olchat.app.data.security.SecretStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    /** v2: characters.serverId (id of the character's published copy on the OLChat server). */
    val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE characters ADD COLUMN serverId TEXT")
        }
    }

    /** v3: shared group chats (chats.sharedGroupId, messages.senderName / synced / sharedSeq). */
    val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chats ADD COLUMN sharedGroupId TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN senderName TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN synced INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE messages ADD COLUMN sharedSeq INTEGER NOT NULL DEFAULT 0")
        }
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SecurityModule {
    @Binds
    @Singleton
    abstract fun bindSecretStore(impl: KeystoreSecretStore): SecretStore
}
