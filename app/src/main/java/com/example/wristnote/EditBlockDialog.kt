package com.example.wristnote

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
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

        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

        val editText = findViewById<EditText>(R.id.editText)
        val btnCancel = findViewById<TextView>(R.id.btnCancel)
        val btnSave = findViewById<TextView>(R.id.btnSave)

        editText.setText(initialText)
        editText.setSelection(editText.text.length)

        editText.postDelayed({
            editText.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.restartInput(editText)
            imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        }, 200)

        btnCancel.setOnClickListener { dismiss() }
        
        btnSave.setOnClickListener {
            val newText = editText.text.toString()
            onSave(newText.trim('\n'))
            dismiss()
        }
    }
}
