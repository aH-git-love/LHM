package com.lhm.app

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.LayoutRes
import androidx.fragment.app.Fragment

/**
 * 纯界面 Fragment：只 inflate 指定的布局，不包含任何业务逻辑。
 * 音频菜单和设置页里预留了几个跳转，方便预览其它界面。
 */
class DemoFragment : Fragment() {

    private var layoutRes: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        layoutRes = requireArguments().getInt(ARG_LAYOUT)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(layoutRes, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        when (layoutRes) {
            R.layout.fragment_audio_menu -> {
                view.findViewById<View>(R.id.menuParse)?.setOnClickListener {
                    openPreview(R.layout.fragment_audio_parse, "音频解析")
                }
                view.findViewById<View>(R.id.menuConvert)?.setOnClickListener {
                    openPreview(R.layout.fragment_audio_convert, "音频转换")
                }
                view.findViewById<View>(R.id.menuNetease)?.setOnClickListener {
                    openPreview(R.layout.fragment_netease, "网易云歌曲解析")
                }
            }

            R.layout.fragment_settings -> {
                view.findViewById<View>(R.id.cardThemeSettings)?.setOnClickListener {
                    startActivity(Intent(requireContext(), ThemeActivity::class.java))
                }
            }
        }
    }

    private fun openPreview(@LayoutRes layout: Int, title: String) {
        startActivity(
            Intent(requireContext(), UiPreviewActivity::class.java)
                .putExtra(UiPreviewActivity.EXTRA_LAYOUT, layout)
                .putExtra(UiPreviewActivity.EXTRA_TITLE, title)
        )
    }

    companion object {
        private const val ARG_LAYOUT = "layout"

        fun newInstance(@LayoutRes layout: Int): DemoFragment = DemoFragment().apply {
            arguments = Bundle().apply { putInt(ARG_LAYOUT, layout) }
        }
    }
}
