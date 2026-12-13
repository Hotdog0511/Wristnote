package com.example.wristnote

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView

class EditBlockDialog(
    context: Context,
    private val initialText: String,
    private val onSave: (String) -> Unit
) : Dialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(R.layout.dialog_edit_block)

        // 全屏显示
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        
        // 核心：确保 Dialog 弹出时键盘自动弹起，且顶部留空不遮挡输入区
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

        val editText = findViewById<EditText>(R.id.editText)
        val btnCancel = findViewById<TextView>(R.id.btnCancel)
        val btnSave = findViewById<TextView>(R.id.btnSave)

        editText.setText(initialText)
        editText.setSelection(editText.text.length)

        // 自动获取焦点并弹键盘
        editText.postDelayed({
            editText.requestFocus()
        }, 200)

        btnCancel.setOnClickListener { dismiss() }
        
        btnSave.setOnClickListener {
            val newText = editText.text.toString()
            onSave(newText.trim('\n'))
            dismiss()
        }
    }
}
