package com.github.gbandszxc.lunariafiles

import android.app.Application
import android.os.Build
import android.webkit.WebView

class LunariaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val processName = getProcessName()
            if (processName.endsWith(":browser")) {
                runCatching { WebView.setDataDirectorySuffix("browser") }
            }
        }
    }
}
