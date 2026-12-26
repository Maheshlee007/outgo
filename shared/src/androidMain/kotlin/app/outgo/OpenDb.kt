package app.outgo

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.outgo.data.MIGRATIONS
import app.outgo.data.OutgoDb

fun openOutgoDb(context: Context): OutgoDb =
    Room.databaseBuilder(context, OutgoDb::class.java, "outgo.db").addMigrations(*MIGRATIONS).setDriver(AndroidSQLiteDriver()).build()
