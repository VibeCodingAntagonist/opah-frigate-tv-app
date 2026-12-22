package app.opah.tv.ui.views

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.view.isVisible
import app.opah.tv.data.network.ProxyCredentials

@SuppressLint("SetTextI18n")
internal class NativeProxySignIn(
    private val context: Context,
    initiallyOn: Boolean,
    private val onChange: () -> Unit,
    private val prepareInput: (EditText) -> Unit = {},
) {
    private enum class Mode { OFF, BASIC, CUSTOM }

    private var mode = if (initiallyOn) Mode.BASIC else Mode.OFF
    val selected get() = mode != Mode.OFF
    val view = column()
    private val basic = column()
    private val custom = column()
    private val rows = column()
    private val headers = mutableListOf<Pair<EditText, EditText>>()
    private val username = field("Proxy username")
    private val password = field("Proxy app password", secret = true)
    private val choice = button("") {
        mode = when (mode) {
            Mode.OFF -> Mode.BASIC
            Mode.BASIC -> Mode.CUSTOM
            Mode.CUSTOM -> Mode.OFF
        }
        showMode()
        onChange()
    }.apply { tag = "proxy:mode" }
    private val add = button("Add a header") { addHeader() }.apply { tag = "proxy:add-header" }

    init {
        basic.addView(username)
        basic.addView(password)
        custom.addView(rows)
        custom.addView(add)
        addHeader()
        view.addView(choice)
        view.addView(basic)
        view.addView(custom)
        showMode()
    }

    fun credentials(): ProxyCredentials? = when (mode) {
        Mode.OFF -> null
        Mode.BASIC -> ProxyCredentials.basic(username.text.toString().trim(), password.text.toString())
        Mode.CUSTOM -> ProxyCredentials.custom(headers.map { (name, value) -> name.text.toString().trim() to value.text.toString() }
            .filter { (name, value) -> name.isNotEmpty() || value.isNotEmpty() })
    }

    fun setBusy(busy: Boolean) {
        choice.isEnabled = !busy
        add.isEnabled = !busy
        (listOf(username, password) + headers.flatMap { listOf(it.first, it.second) }).forEach { it.isEnabled = !busy }
    }

    fun clearSecrets() {
        password.text?.clear()
        headers.forEach { it.second.text?.clear() }
    }

    private fun showMode() {
        choice.text = when (mode) {
            Mode.OFF -> "Proxy sign-in · Off"
            Mode.BASIC -> "Proxy sign-in · App password"
            Mode.CUSTOM -> "Proxy sign-in · Custom headers"
        }
        basic.isVisible = mode == Mode.BASIC
        custom.isVisible = mode == Mode.CUSTOM
    }

    private fun addHeader() {
        val entry = field("Header name") to field("Header value", secret = true)
        headers.add(entry)
        rows.addView(entry.first)
        rows.addView(entry.second)
        add.isVisible = headers.size < 8
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun button(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        minHeight = 0
        minimumHeight = 0
        setTextColor(NativeTheme.palette.text)
        background = context.nativeFlatFocusableBackground()
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(42))
        setOnClickListener { action() }
    }

    private fun field(label: String, secret: Boolean = false) = EditText(context).apply {
        hint = label
        contentDescription = label
        tag = "proxy:$label"
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        isSingleLine = true
        if (secret) transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
        isSaveEnabled = false
        if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        filters = arrayOf(InputFilter.LengthFilter(if (secret) 4096 else 128))
        background = context.nativeFlatFieldBackground()
        setTextColor(NativeTheme.palette.text)
        setHintTextColor(NativeTheme.palette.secondaryText)
        setPadding(context.dp(10), 0, context.dp(10), 0)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(42))
        prepareInput(this)
    }
}
