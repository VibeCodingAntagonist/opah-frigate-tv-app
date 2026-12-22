package app.opah.tv.homeassistant.android

import androidx.core.view.isVisible
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.net.toUri
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import app.opah.tv.OpahApplication
import app.opah.tv.R
import app.opah.tv.homeassistant.HA_REPLY_LIMIT
import app.opah.tv.homeassistant.validHomeAssistantReply
import app.opah.tv.ui.pinPadDisplay
import app.opah.tv.ui.views.NativeTheme
import app.opah.tv.ui.views.nativeGlassPanelBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A separate short-lived task returns to the app the viewer was using. */
internal class HomeAssistantActionActivity : ComponentActivity() {
    private val container get() = (application as OpahApplication).container
    private val platform get() = container.homeAssistantNotifications
    private val handler = Handler(Looper.getMainLooper())
    private val entered = StringBuilder()
    private var ticket: String? = null
    private var busy = false
    private var submission: Job? = null
    private var showingAddress = false
    private var clip = false
    private var readText: String? = null
    private var reply: EditText? = null
    private lateinit var cancel: Button
    private lateinit var column: LinearLayout
    private lateinit var status: TextView
    private lateinit var pin: TextView
    private lateinit var keypad: GridLayout
    private lateinit var send: Button
    private val recheck = object : Runnable {
        override fun run() {
            if (isFinishing) return
            if (!busy && ticket?.let(platform::actionStatus) == HomeAssistantActionResult.UNAVAILABLE) {
                complete(HomeAssistantActionResult.UNAVAILABLE)
            } else {
                if (!busy && !showingAddress && ::keypad.isInitialized && ticket?.let(platform::actionStatus) == HomeAssistantActionResult.NEEDS_PIN && keypad.visibility != ViewGroup.VISIBLE) {
                    keypad.visibility = ViewGroup.VISIBLE; pin.visibility = ViewGroup.VISIBLE
                    status.setText(R.string.ha_action_pin)
                    updateSend()
                    keypad.getChildAt(0).requestFocus()
                }
                handler.postDelayed(this, 250)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ticket = HomeAssistantActionIntents.ticket(intent)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { submission?.cancel(); finish() }
        })
        lifecycleScope.launch {
            container.privacyRepository.initialize()
            val appearance = app.opah.tv.notifications.android.readTvAlertOverlayAppearance(container.settingsRepository.settings)
            val details = ticket?.let(platform::actionDetails)
            val current = ticket?.let(platform::actionStatus) ?: HomeAssistantActionResult.UNAVAILABLE
            if (details == null || current == HomeAssistantActionResult.UNAVAILABLE) {
                complete(HomeAssistantActionResult.UNAVAILABLE)
                return@launch
            }
            val theme = NativeTheme.snapshot(this@HomeAssistantActionActivity, appearance)
            clip = details.clip
            readText = details.readText
            fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
            fun label(resource: Int, size: Float) = TextView(this@HomeAssistantActionActivity).apply {
                setText(resource); textSize = size; setTextColor(theme.palette.text); gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            column = LinearLayout(this@HomeAssistantActionActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(12))
                background = this@HomeAssistantActionActivity.nativeGlassPanelBackground(theme)
            }
            column.addView(label(R.string.ha_action_title, 21f))
            column.addView(label(R.string.ha_action_title, 17f).apply {
                text = getString(R.string.ha_action_selected, details.title)
                maxLines = 2
            })
            details.host?.let { host ->
                column.addView(label(R.string.ha_action_host, 16f).apply {
                    text = getString(R.string.ha_action_host, host)
                    tag = "ha:destination"
                })
            }
            status = label(when {
                current == HomeAssistantActionResult.NEEDS_PIN -> R.string.ha_action_pin
                clip -> R.string.ha_clip_confirm
                readText != null -> R.string.ha_read_confirm
                details.isReply -> R.string.ha_action_reply_confirm
                else -> R.string.ha_action_confirm
            }, 15f)
            if (details.host != null && current == HomeAssistantActionResult.READY) status.visibility = TextView.GONE
            column.addView(status)
            readText?.let { message ->
                column.addView(label(R.string.ha_read, 17f).apply {
                    text = message
                    tag = "ha:message"
                })
            }
            if (details.isReply) {
                reply = EditText(this@HomeAssistantActionActivity).apply {
                    tag = "ha:reply"
                    setHint(R.string.ha_action_reply_hint)
                    setTextColor(theme.palette.text)
                    setHintTextColor(theme.palette.secondaryText)
                    isSingleLine = true
                    isSaveEnabled = false
                    if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_ACTION_DONE
                    if (android.os.Build.VERSION.SDK_INT >= 26) imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    filters = arrayOf(InputFilter.LengthFilter(HA_REPLY_LIMIT))
                    doAfterTextChanged { if (::send.isInitialized) updateSend() }
                    setOnEditorActionListener { view, action, _ ->
                        if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
                        if (keypad.isVisible) keypad.getChildAt(0).requestFocus()
                        else if (send.isEnabled) send.requestFocus()
                        true
                    }
                    column.addView(this)
                }
            }
            pin = label(R.string.ha_action_pin_empty, 20f)
            column.addView(pin)
            keypad = GridLayout(this@HomeAssistantActionActivity).apply { columnCount = 3 }
            column.addView(keypad)
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", getString(R.string.ha_action_clear), "0", getString(R.string.ha_action_delete))
            keys.forEachIndexed { index, key ->
                keypad.addView(Button(this@HomeAssistantActionActivity).apply {
                    text = key; tag = "ha:pin:$index"; minHeight = 0; minimumHeight = 0
                    setOnClickListener {
                        if (busy) return@setOnClickListener
                        when (index) { 9 -> entered.setLength(0); 11 -> if (entered.isNotEmpty()) entered.deleteCharAt(entered.lastIndex)
                            else -> if (entered.length < 8) entered.append(key) }
                        pin.text = pinPadDisplay(entered.toString())
                        updateSend()
                    }
                }, GridLayout.LayoutParams(GridLayout.spec(index / 3), GridLayout.spec(index % 3, 1f)).apply { width = 0; height = dp(40) })
            }
            send = Button(this@HomeAssistantActionActivity).apply {
                setText(when {
                    clip -> R.string.ha_clip_play
                    readText != null -> R.string.ha_read
                    details.isReply -> R.string.ha_action_reply
                    details.dashboard -> R.string.ha_action_dashboard
                    details.host != null -> R.string.ha_action_link
                    else -> R.string.ha_action_send
                })
                tag = "ha:send"
                setOnClickListener { submit() }
            }
            column.addView(send)
            cancel = Button(this@HomeAssistantActionActivity).apply {
                setText(R.string.ha_action_cancel)
                tag = "ha:cancel"
                setOnClickListener { submission?.cancel(); finish() }
            }
            column.addView(cancel)
            if (current != HomeAssistantActionResult.NEEDS_PIN) { pin.visibility = TextView.GONE; keypad.visibility = TextView.GONE }
            updateSend()
            setContentView(FrameLayout(this@HomeAssistantActionActivity).apply {
                setBackgroundColor(theme.palette.background)
                val scroll = ScrollView(context).apply { isFocusable = false; addView(column) }
                addView(scroll, FrameLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            })
            when {
                details.isReply -> {
                    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    reply?.requestFocus()
                }
                current == HomeAssistantActionResult.NEEDS_PIN -> keypad.getChildAt(0).requestFocus()
                else -> send.requestFocus()
            }
            handler.post(recheck)
        }
    }

    private fun updateSend() {
        send.isEnabled = !busy && !showingAddress &&
            (keypad.visibility != TextView.VISIBLE || entered.length >= 4) &&
            (reply == null || validHomeAssistantReply(reply?.text?.toString()))
    }

    private fun submit() {
        if (busy || showingAddress || !send.isEnabled || isFinishing) return
        val token = ticket ?: return
        busy = true
        send.isEnabled = false
        submission = lifecycleScope.launch {
            try {
                val supplied = if (platform.actionStatus(token) == HomeAssistantActionResult.NEEDS_PIN) {
                    if (entered.length < 4) {
                        keypad.visibility = ViewGroup.VISIBLE; pin.visibility = ViewGroup.VISIBLE
                        status.setText(R.string.ha_action_pin); keypad.getChildAt(0).requestFocus()
                        return@launch
                    }
                    val digits = entered.toString().toCharArray()
                    entered.setLength(0)
                    pin.setText(R.string.ha_action_pin_empty)
                    digits
                } else null
                if (status.isVisible) status.setText(when {
                    clip -> R.string.ha_clip_loading
                    readText != null -> R.string.ha_reading
                    else -> R.string.ha_action_sending
                })
                val result = platform.executeAction(token, supplied, reply?.text?.toString(), playClip = if (!clip) null else { bytes, allowed ->
                    playHomeAssistantClip(bytes) {
                        !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && allowed()
                    }
                }) { url ->
                    if (isFinishing || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@executeAction false
                    val destination = url.toString()
                    val intent = Intent(Intent.ACTION_VIEW, destination.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
                    try {
                        startActivity(intent)
                        true
                    } catch (_: ActivityNotFoundException) {
                        showAddress(destination)
                        false
                    } catch (_: SecurityException) {
                        showAddress(destination)
                        false
                    }
                }
                when (result) {
                    HomeAssistantActionResult.OPENED, HomeAssistantActionResult.PLAYED, HomeAssistantActionResult.READ -> finish()
                    HomeAssistantActionResult.SILENT -> showFallback(result.message)
                    HomeAssistantActionResult.NO_HANDLER -> if (!showingAddress) finish()
                    HomeAssistantActionResult.PIN_REJECTED -> status.setText(R.string.ha_action_pin_failed)
                    HomeAssistantActionResult.NEEDS_PIN -> {
                        pin.visibility = TextView.VISIBLE
                        keypad.visibility = ViewGroup.VISIBLE
                        status.setText(R.string.ha_action_pin)
                        keypad.getChildAt(0).requestFocus()
                    }
                    else -> complete(result)
                }
            } catch (cancelled: CancellationException) {
                if ((clip || readText != null) && !isFinishing) finish()
                throw cancelled
            }
            catch (_: Exception) {
                when {
                    readText != null -> showFallback(HomeAssistantActionResult.SILENT.message)
                    clip -> complete(HomeAssistantActionResult.CLIP_UNAVAILABLE)
                    else -> complete(HomeAssistantActionResult.UNCERTAIN)
                }
            }
            finally { busy = false; updateSend() }
        }
    }

    private fun showAddress(destination: String) {
        status.tag = "ha:address"
        showFallback(getString(R.string.ha_action_no_browser) + "\n\n" + destination)
    }

    private fun showFallback(message: String) {
        showingAddress = true
        keypad.visibility = TextView.GONE
        pin.visibility = TextView.GONE
        send.visibility = TextView.GONE
        status.visibility = TextView.VISIBLE
        status.text = message
        (column.parent as ScrollView).apply {
            isFocusable = true
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            setOnClickListener { finish() }
            requestFocus()
            post { scrollTo(0, 0) }
        }
        cancel.setText(android.R.string.ok)
    }

    private fun complete(result: HomeAssistantActionResult) {
        val message = if (result == HomeAssistantActionResult.SENT && reply != null)
            getString(R.string.ha_action_reply_sent) else result.message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }
    override fun onStart() {
        super.onStart()
        container.onHomeAssistantActionUiStarted()
        if (::column.isInitialized) handler.post(recheck)
    }
    override fun onStop() {
        submission?.cancel()
        entered.setLength(0)
        reply?.text?.clear()
        if (!isFinishing) finish()
        handler.removeCallbacks(recheck)
        container.onHomeAssistantActionUiStopped()
        super.onStop()
    }
}
