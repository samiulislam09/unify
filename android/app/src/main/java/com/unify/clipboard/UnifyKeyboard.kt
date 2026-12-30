package com.unify.clipboard

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*

class UnifyKeyboard : InputMethodService() {
    companion object {
        var current: UnifyKeyboard? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    fun type(text: String): Boolean {
        if (!isInputViewShown || text.isEmpty() || text.length > 2048) return false
        val input = currentInputEditorInfo?.inputType ?: return false
        if ((input and 0xff0) in listOf(0x80, 0x90, 0xe0, 0x10)) return false
        return currentInputConnection?.commitText(text, 1) == true
    }

    private var shift = false
    private var symbols = false

    override fun onCreateInputView(): View {
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xffdfe6e7.toInt())
            }
        val rows =
            if (symbols) listOf("1234567890", "@#%&*+-=", "!?/():;")
            else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        fun row(keys: List<String>) {
            val line = LinearLayout(this)
            keys.forEach { k ->
                val key = if (shift) k.uppercase() else k
                val b =
                    Button(this).apply {
                        text = key
                        isAllCaps = false
                        setTextColor(0xff143835.toInt())
                        textSize = if (key.length > 1) 12f else 18f
                        setPadding(0, 0, 0, 0)
                        minWidth = 0
                        minimumWidth = 0
                        setOnClickListener {
                            when (k) {
                                "⇧" -> {
                                    shift = !shift
                                    setInputView(onCreateInputView())
                                }
                                "123",
                                "ABC" -> {
                                    symbols = !symbols
                                    setInputView(onCreateInputView())
                                }
                                "⌫" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                                "↵" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                                "Switch" ->
                                    getSystemService(InputMethodManager::class.java)
                                        .showInputMethodPicker()
                                else ->
                                    currentInputConnection?.commitText(
                                        if (k == "Space") " " else key,
                                        1,
                                    )
                            }
                        }
                    }
                line.addView(
                    b,
                    LinearLayout.LayoutParams(
                        0,
                        (52 * resources.displayMetrics.density).toInt(),
                        if (k == "Space") 3f else 1f,
                    ),
                )
            }
            root.addView(line)
        }
        rows.forEachIndexed { i, s ->
            row(
                (if (i == 2) listOf("⇧") else emptyList()) +
                    s.map { it.toString() } +
                    (if (i == 2) listOf("⌫") else emptyList())
            )
        }
        row(listOf("Switch", if (symbols) "ABC" else "123", ",", "Space", ".", "↵"))
        return root
    }
}
