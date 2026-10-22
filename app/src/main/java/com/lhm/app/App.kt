package com.lhm.app

import android.app.Application
import com.google.android.material.color.DynamicColors

/**
 * 应用入口：Android 12+ 启用 Material You 动态取色。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
