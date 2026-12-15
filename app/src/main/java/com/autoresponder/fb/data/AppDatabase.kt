package com.autoresponder.fb.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        Rule::class, KnownSender::class, RuleContactPause::class,
        ConversationState::class, MessageEvent::class, ContactLastRule::class
    ],
    version = 12,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun ruleDao(): RuleDao
    abstract fun knownSenderDao(): KnownSenderDao
    abstract fun ruleContactPauseDao(): RuleContactPauseDao
    abstract fun conversationStateDao(): ConversationStateDao
    abstract fun messageEventDao(): MessageEventDao
    abstract fun contactLastRuleDao(): ContactLastRuleDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "autoresponder_fb.db"
                )
                    // WARNING: this wipes every customer's rules/settings/stats on any future
                    // update that bumps `version` above without an explicit Migration for it —
                    // this app is now sold commercially, so that's real customer data loss, not
                    // a pre-release convenience. Kept as-is only because it matches the state
                    // this whole database was audited/fixed under across many schema-version
                    // bumps; before shipping the NEXT schema change, replace this with real
                    // Migration objects (or ship an explicit "your rules were reset" warning) —
                    // don't let a routine future rule-model change silently do this again.
                    .fallbackToDestructiveMigration()
                    .build().also { instance = it }
            }
        }
    }
}
