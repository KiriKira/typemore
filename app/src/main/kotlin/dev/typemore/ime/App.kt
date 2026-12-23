package dev.typemore.ime

import android.app.Application

class App : Application() { override fun onCreate() { super.onCreate(); Prefs.init(this) } }
