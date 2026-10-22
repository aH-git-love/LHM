package com.lhm.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar

/**
 * 通用界面预览页：接收 layout 资源 id，用于查看各个 UI 页面。
 */
class UiPreviewActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ui_preview)

        val toolbar = findViewById<MaterialToolbar>(R.id.previewToolbar)
        toolbar.title = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.app_name)
        toolbar.setNavigationIcon(R.drawable.ic_close)
        toolbar.setNavigationOnClickListener { finish() }

        val layout = intent.getIntExtra(EXTRA_LAYOUT, 0)
        if (layout != 0 && savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.previewContainer, DemoFragment.newInstance(layout))
                .commit()
        }
    }

    companion object {
        const val EXTRA_LAYOUT = "extra_layout"
        const val EXTRA_TITLE = "extra_title"
    }
}
