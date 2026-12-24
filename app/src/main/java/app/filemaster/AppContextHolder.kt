package app.filemaster

import android.app.Application
import android.content.Context

class AppContextHolder : Application() {
    override fun onCreate() { super.onCreate(); context = applicationContext }
    companion object { lateinit var context: Context; private set }
}
