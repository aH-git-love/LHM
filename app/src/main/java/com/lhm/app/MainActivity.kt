package com.lhm.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.lhm.app.ui.LhmApp

/**
 * 单 Activity + Compose 架构：所有页面由 [LhmApp] 内部导航管理。
 * 界面与交互直接沿用 MuLing-Tool。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LhmApp() }
    }
}
