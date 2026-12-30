@file:Suppress("DEPRECATION")
package com.example.sensactphone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.telecom.Call
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.os.Build

/** Patient-facing incoming and ongoing call UI. */
class CallActivity : Activity() {
    companion object {
        // Track visibility without retaining an Activity. A banner can take focus
        // without actually hiding these controls.
        private var startedScreens = 0
        val controlsVisible: Boolean get() = startedScreens > 0
    }

    private lateinit var root: LinearLayout
    private lateinit var fixedHeader: LinearLayout
    private var foreground = false
    private var shownCall: Call? = null
    private var shownState: Int? = null
    private var heading: TextView? = null
    private var muteButton: Button? = null
    private var keypad: AlertDialog? = null
    private val watcher: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CallController.hasCalls()) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        fixedHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 14), Ui.dp(context, 6), Ui.dp(context, 14), Ui.dp(context, 6))
            visibility = View.GONE
        }
        root = Ui.root(this, fixedHeader)
        render()
    }

    override fun onStart() {
        super.onStart()
        startedScreens++
        AppState.watch(watcher)
        CallController.service?.controlsVisibilityChanged()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (!CallController.hasCalls()) returnHome()
    }

    override fun onPause() {
        foreground = false
        super.onPause()
    }

    override fun onStop() {
        AppState.unwatch(watcher)
        startedScreens--
        CallController.service?.controlsVisibilityChanged(isChangingConfigurations)
        super.onStop()
    }

    override fun onDestroy() {
        keypad?.dismiss()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        render()
    }

    private fun returnHome() {
        if (isFinishing || !foreground) return
        keypad?.dismiss()
        // Never bring the dial pad or contacts over the lock screen.
        if (!getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            startActivity(Intent(this, MainActivity::class.java)
                .setAction(MainActivity.SHOW_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        finish()
    }

    private fun render() {
        if (isFinishing) return
        val calls = CallController.calls()
        if (calls.isEmpty()) {
            returnHome()
            return
        }

        val ringingCall = calls.firstOrNull { it.state == Call.STATE_RINGING }
        val primary = ringingCall ?: calls.singleOrNull()?.takeIf { it.state == Call.STATE_ACTIVE }
        root.removeAllViews()

        // Rebuild only on a change of call or phase. Audio updates must not
        // move the End button or interrupt focus on the primary controls.
        if (shownCall !== primary || shownState != primary?.state) {
            shownCall = primary
            shownState = primary?.state
            fixedHeader.removeAllViews()
            fixedHeader.visibility = if (primary == null) View.GONE else View.VISIBLE
            muteButton = null
            heading = primary?.let { addCallActions(fixedHeader, it) }
            (root.parent as ScrollView).scrollTo(0, 0)
        }
        if (ringingCall != null || calls.none { it.state == Call.STATE_ACTIVE }) keypad?.dismiss()
        if (primary != null) {
            val caller = callerHeading(primary)
            heading?.let {
                if (it.text.toString() != caller.toString()) {
                    it.text = caller
                    (it.parent as ScrollView).scrollTo(0, 0)
                }
            }
            muteButton?.let { updateMute(it) }
        }

        calls.sortedBy { if (it === ringingCall) 0 else 1 }.forEach { call ->

            if (call.state == Call.STATE_RINGING) {
                if (call === ringingCall) {
                    val hint = when {
                        calls.size > 1 -> "Switch paused during multiple calls"
                        !AppState.remoteEnabled -> "SensaCT switch off"
                        else -> "Press switch to answer on speaker\nHold 3 seconds to decline"
                    }
                    Ui.centeredText(root, hint, 17f, false, Ui.muted)
                    addContactPhoto(root, call)
                } else {
                    addCallActions(Ui.card(root), call)
                }
                return@forEach
            }

            if (call === primary) {
                addActiveOptions(root, call)
                if (AppState.remoteEnabled) {
                    Ui.centeredText(root, "Press switch to end call", 17f, false, Ui.muted)
                }
                addContactPhoto(root, call)
                return@forEach
            }

            val card = Ui.card(root)
            Ui.centeredText(card, CallController.callerLabel(call), 30f, true)
            if (CallController.callerName(call) != null) {
                CallController.callerNumber(call)?.let { Ui.centeredText(card, it, 22f) }
            }


            Ui.centeredText(
                card,
                CallController.stateName(call.state),
                21f,
                true,
                Ui.muted
            )


            // =====================================================
            // PUT IMPORTANT BUTTONS IMMEDIATELY HERE
            // =====================================================

            when (call.state) {

                // -------------------------------------------------
                // ACTIVE CALL
                // -------------------------------------------------

                Call.STATE_ACTIVE -> {
                    // With multiple calls, keep actions next to their caller.
                    Ui.primaryButton(card, "End call", Ui.red) { CallController.end(call) }
                    updateMute(Ui.button(card, "Mute") { CallController.mute() })
                    Ui.button(card, "Keypad") { showDtmf(call) }
                    addActiveOptions(card, call)
                }

                // -------------------------------------------------
                // HOLDING
                // -------------------------------------------------

                Call.STATE_HOLDING -> {

                    Ui.patientButton(
                        card,
                        "RESUME CALL",
                        Ui.teal
                    ) {
                        CallController.hold(call)
                    }

                    Ui.patientButton(
                        card,
                        "END CALL",
                        Ui.red
                    ) {
                        CallController.end(call)
                    }
                }


                // -------------------------------------------------
                // PHONE ACCOUNT
                // -------------------------------------------------

                Call.STATE_SELECT_PHONE_ACCOUNT -> {

                    Ui.patientButton(
                        card,
                        "CANCEL CALL",
                        Ui.red
                    ) {
                        CallController.end(call)
                    }

                    Ui.notice(
                        card,
                        "The phone is waiting for a calling account. Configure a default SIM or calling account in Android settings."
                    )
                }


                // -------------------------------------------------
                // ENDING
                // -------------------------------------------------

                Call.STATE_DISCONNECTING -> {

                    Ui.centeredText(
                        card,
                        "Ending call…",
                        28f,
                        true
                    )
                }


                // -------------------------------------------------
                // OTHER
                // -------------------------------------------------

                else -> {

                    Ui.patientButton(
                        card,
                        "END / CANCEL CALL",
                        Ui.red
                    ) {
                        CallController.end(call)
                    }
                }
            }


            // -----------------------------------------------------
            // CALLER PHOTO AFTER CONTROLS
            // -----------------------------------------------------

            addContactPhoto(
                card,
                call
            )
        }


        // ---------------------------------------------------------
        if (ringingCall != null) return
        if (calls.size > 1) {
            Ui.centeredText(root, "Switch paused during multiple calls", 17f, false, Ui.muted)
        }
        Ui.compactButton(root, "SensaCT home") { returnHome() }
    }

    private fun addActiveOptions(parent: LinearLayout, call: Call) {
        if (CallController.service?.speakerConfirmed != true) {
            Ui.button(parent, "Use phone speaker", Ui.teal) { CallController.requestSpeaker(call) }
        } else if (call !== shownCall || resources.configuration.screenHeightDp < 480) {
            Ui.centeredText(parent, "Speaker on", 17f, true, Ui.teal)
        }
        if (call.details.can(Call.Details.CAPABILITY_HOLD)) {
            Ui.button(parent, "Hold call") { CallController.hold(call) }
        }
    }

    private fun updateMute(button: Button) {
        val label = if (AppState.muted) "Unmute" else "Mute"
        if (button.contentDescription == "$label microphone") return
        button.text = label
        button.contentDescription = "$label microphone"
        button.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        Ui.setButtonColor(button, if (AppState.muted) Ui.amber else Ui.navy)
    }

    private fun callerHeading(call: Call): CharSequence {
        val result = SpannableStringBuilder()
        fun detail(value: String) {
            val start = result.length
            result.append(value)
            result.setSpan(RelativeSizeSpan(0.68f), start, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            result.setSpan(ForegroundColorSpan(Ui.muted), start, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (resources.configuration.screenHeightDp >= 480) {
            detail(when {
                call.state == Call.STATE_RINGING -> "Incoming call"
                CallController.service?.speakerConfirmed == true -> "Call active · Speaker on"
                else -> "Call active"
            })
            result.append('\n')
        }
        val label = CallController.callerLabel(call)
        result.append(label)
        CallController.callerNumber(call)?.takeIf { it != label }?.let {
            result.append('\n')
            detail(it)
        }
        return result
    }

    private fun addCallActions(parent: LinearLayout, call: Call): TextView {
        // Reserve the same space before and after Android resolves the contact.
        // Only the heading scrolls for long names or enlarged system text.
        val height = resources.configuration.screenHeightDp
        val nameArea = ScrollView(this).apply { isFillViewport = true }
        val heading = TextView(this).apply {
            text = callerHeading(call)
            textSize = if (height >= 480) 26f else 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Ui.navy)
            isAccessibilityHeading = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        nameArea.addView(heading, android.widget.FrameLayout.LayoutParams(-1, -2))
        val nameHeight = minOf(156, height * 29 / 100)
        parent.addView(nameArea, LinearLayout.LayoutParams(-1, Ui.dp(this, nameHeight)))

        val actions = Ui.primaryGroup(parent)
        val horizontal = actions.orientation == LinearLayout.HORIZONTAL
        val buttonHeight = if (horizontal) (height * 40 / 100).coerceIn(56, 164)
                           else (height * 23 / 100).coerceIn(108, 180)

        val gap = if (horizontal) 8 else 12
        if (call.state == Call.STATE_RINGING) {
            Ui.largeAction(actions, "Answer", Ui.teal, buttonHeight, gap) {
                CallController.answer(call)
            }.contentDescription = "Answer incoming call"
            Ui.largeAction(actions, "Decline", Ui.red, buttonHeight, gap) {
                CallController.reject(call)
            }.contentDescription = "Decline incoming call"
        } else {
            // Keep End call where Decline was. A second tap on Answer must
            // never land on End call, including when the phone is rotated.
            val stack = horizontal && buttonHeight >= 108
            val tools = LinearLayout(this).apply {
                orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            }
            val slot = LinearLayout.LayoutParams(if (horizontal) 0 else -1, Ui.dp(this, buttonHeight))
            if (horizontal) slot.weight = 1f
            slot.topMargin = Ui.dp(this, gap)
            actions.addView(tools, slot)
            val toolHeight = if (stack) (buttonHeight - 10) / 2 else buttonHeight
            muteButton = Ui.largeAction(tools, "Mute", Ui.navy, toolHeight, 0, 25) {
                CallController.mute()
            }
            Ui.largeAction(tools, "Keypad", Ui.navy, toolHeight, if (stack) 10 else 0, 25) {
                showDtmf(call)
            }
            Ui.largeAction(actions, "End call", Ui.red, buttonHeight, gap) {
                CallController.end(call)
            }
        }
        return heading
    }

    private fun addContactPhoto(card: LinearLayout, call: Call) {

        // Contact photo API requires Android 14 or newer.
        // Skip the photo on the Android 11 patient phone.
        if (Build.VERSION.SDK_INT < 34) return

        if (checkSelfPermission(Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED) return

        val photoUri = call.details.contactPhotoUri ?: return

        try {
            contentResolver.openInputStream(photoUri)?.use { stream ->

                val drawable = Drawable.createFromStream(
                    stream,
                    photoUri.toString()
                ) ?: return

                val size = Ui.dp(this, 150)

                val image = ImageView(this).apply {
                    setImageDrawable(drawable)
                    scaleType = ImageView.ScaleType.CENTER_CROP

                    contentDescription =
                        CallController.callerName(call)
                            ?.let { "Photo of $it" }
                            ?: "Caller photo"
                }

                card.addView(
                    image,
                    LinearLayout.LayoutParams(size, size).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = Ui.dp(this@CallActivity, 12)
                    }
                )
            }

        } catch (_: Exception) {
            // Caller name and number remain visible.
        }
    }


    private fun showDtmf(call: Call) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@CallActivity, 12), Ui.dp(this@CallActivity, 8), Ui.dp(this@CallActivity, 12), Ui.dp(this@CallActivity, 8))
        }

        listOf("123", "456", "789", "*0#").forEach { digits ->
            val row = Ui.row(layout)
            digits.forEach { digit ->
                Ui.smallButton(row, digit.toString()) {
                    CallController.dtmf(call, digit)
                }
            }
        }

        keypad?.dismiss()
        keypad = AlertDialog.Builder(this)
            .setTitle("Call keypad")
            .setView(layout)
            .setNegativeButton("Close", null)
            .show()
    }
}
