package com.waannotator.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.waannotator.data.model.ChatAnnotation

@Database(
    entities = [ChatAnnotation::class],
    version = 1,
    exportSchema = false
)
abstract class AnnotationDatabase : RoomDatabase() {

    abstract fun annotationDao(): AnnotationDao

    companion object {
        @Volatile
        private var INSTANCE: AnnotationDatabase? = null

        fun getInstance(context: Context): AnnotationDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AnnotationDatabase::class.java,
                    "waa_annotations.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
