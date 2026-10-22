package com.lhm.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * 主界面：Material 3 顶栏 + 全宽底部导航 + 五个页面。
 * 这里只负责界面骨架；音频/视频/短视频/设置页由 DemoFragment 直接加载布局资源，
 * 镜像提取页有自己的业务逻辑（[ExtractFragment]）。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var topAppBar: MaterialToolbar
    private lateinit var bottomNav: BottomNavigationView

    private val tabTitles = arrayOf("音频处理", "视频处理", "短视频", "镜像提取", "设置")
    private val tabLayouts = intArrayOf(
        R.layout.fragment_audio_menu,
        R.layout.fragment_video,
        R.layout.fragment_short_video,
        R.layout.fragment_extract,
        R.layout.fragment_settings
    )
    /** 镜像提取页有业务逻辑，不能用 DemoFragment 直接 inflate。 */
    private val extractIndex = 3

    private var currentTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        topAppBar = findViewById(R.id.topAppBar)
        bottomNav = findViewById(R.id.bottomNav)

        currentTab = savedInstanceState?.getInt(STATE_TAB, 0) ?: 0
        topAppBar.title = tabTitles[currentTab]

        if (savedInstanceState == null) {
            showTab(0, animate = false)
        }
        bottomNav.selectedItemId = menuIdOf(currentTab)
        bottomNav.setOnItemSelectedListener { item ->
            val index = indexOf(item.itemId)
            if (index >= 0) showTab(index, animate = true)
            index >= 0
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, currentTab)
    }

    private fun showTab(index: Int, animate: Boolean) {
        val fm = supportFragmentManager
        val tag = tagOf(index)
        if (index == currentTab && fm.findFragmentByTag(tag)?.isVisible == true) return

        val tx = fm.beginTransaction()
        if (animate) {
            if (index > currentTab) {
                tx.setCustomAnimations(R.anim.slide_in, R.anim.slide_out)
            } else {
                tx.setCustomAnimations(R.anim.slide_in_left, R.anim.slide_out_right)
            }
        }

        fm.fragments.forEach { fragment ->
            if (fragment.tag?.startsWith(TAG_PREFIX) == true && fragment.tag != tag) {
                tx.hide(fragment)
            }
        }

        val existing: Fragment? = fm.findFragmentByTag(tag)
        if (existing == null) {
            tx.add(R.id.fragmentContainer, fragmentFor(index), tag)
        } else {
            tx.show(existing)
        }
        tx.commit()

        currentTab = index
        topAppBar.title = tabTitles[index]
    }

    private fun fragmentFor(index: Int): Fragment =
        if (index == extractIndex) ExtractFragment.newInstance()
        else DemoFragment.newInstance(tabLayouts[index])

    private fun indexOf(itemId: Int): Int = when (itemId) {
        R.id.nav_audio -> 0
        R.id.nav_video -> 1
        R.id.nav_short -> 2
        R.id.nav_extract -> 3
        R.id.nav_settings -> 4
        else -> -1
    }

    private fun menuIdOf(index: Int): Int = when (index) {
        0 -> R.id.nav_audio
        1 -> R.id.nav_video
        2 -> R.id.nav_short
        3 -> R.id.nav_extract
        else -> R.id.nav_settings
    }

    private fun tagOf(index: Int): String = TAG_PREFIX + index

    companion object {
        private const val STATE_TAB = "state_tab"
        private const val TAG_PREFIX = "tab_"
    }
}
