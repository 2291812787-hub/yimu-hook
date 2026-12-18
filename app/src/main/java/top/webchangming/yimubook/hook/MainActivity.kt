package top.webchangming.yimubook.hook

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * 最小界面：只显示探针日志，方便确认模块是否真的进去了。
 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val tv = TextView(this).apply {
            textSize = 11f
            setPadding(40, 60, 40, 40)
            text = buildReport()
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }

    private fun buildReport(): String {
        val sb = StringBuilder()
        sb.append("一木自动记账 X — 探针\n\n")

        val f = File("/data/local/tmp/yimuhook.log")
        sb.append("日志: ").append(f.absolutePath)
            .append(if (f.exists()) " (${f.length()} bytes)" else " (未生成)")
            .append("\n\n")

        if (f.exists()) {
            val lines = f.readLines().takeLast(80)
            sb.append(lines.joinToString("\n"))
        } else {
            sb.append("还没有日志。\n\n")
            sb.append("说明模块还没进入微信进程。检查：\n")
            sb.append("1. LSPosed 里是否启用了本模块\n")
            sb.append("2. 作用域是否勾选了微信\n")
            sb.append("3. 是否重启过微信\n")
        }
        return sb.toString()
    }
}