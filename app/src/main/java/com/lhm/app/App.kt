package com.lhm.app

import android.app.Application

/**
 * 应用入口。动态取色 / 深浅色都在 Compose 主题里处理，
 * 这里不再套 Material Components 的 DynamicColors。
 */
class App : Application()
