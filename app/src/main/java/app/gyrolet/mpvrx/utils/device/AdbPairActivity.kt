package app.gyrolet.mpvrx.utils.device

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class AdbPairActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdbPerformance.init(this)

        val port = EditText(this).apply {
            hint = "Cổng ghép đôi"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val code = EditText(this).apply {
            hint = "Mã 6 số"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val status = TextView(this)
        val button = Button(this).apply {
            text = "Ghép đôi"
            setOnClickListener {
                val p = port.text.toString().toIntOrNull()
                if (p == null) {
                    status.text = "Nhập cổng ghép đôi"
                } else {
                    status.text = "Đang ghép đôi..."
                    AdbPerformance.pair(p, code.text.toString().trim()) { status.text = it }
                }
            }
        }
        val log = TextView(this).apply { setTextIsSelectable(true) }
        val refresh = Button(this).apply {
            text = "Xem log mới nhất"
            setOnClickListener { log.text = AdbLog.read(this@AdbPairActivity) }
        }
        log.text = AdbLog.read(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            listOf(port, code, button, status, refresh, log).forEach { addView(it) }
        }
        setContentView(ScrollView(this).apply { addView(content) })
    }
}
