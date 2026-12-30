@file:Suppress("DEPRECATION")
package com.example.sensactphone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.telecom.Call
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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
    private var shownRingingCall: Call? = null
    private var ringingHeading: TextView? = null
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

    private fun render() {
        val calls = CallController.calls()
        val ringingCall = calls.firstOrNull { it.state == Call.STATE_RINGING }
        root.removeAllViews()

        if (shownRingingCall !== ringingCall) {
            shownRingingCall = ringingCall
            fixedHeader.removeAllViews()
            fixedHeader.visibility = if (ringingCall == null) View.GONE else View.VISIBLE
            ringingHeading = ringingCall?.let { addRingingActions(fixedHeader, it) }
            (root.parent as ScrollView).scrollTo(0, 0)
        }
        if (ringingCall != null) {
            keypad?.dismiss()
            val caller = callerHeading(ringingCall)
            ringingHeading?.let { heading ->
                if (heading.text.toString() != caller.toString()) {
                    heading.text = caller
                    (heading.parent as ScrollView).scrollTo(0, 0)
                }
            }
        }

        // ---------------------------------------------------------
        // NO ACTIVE CALL
        // ---------------------------------------------------------

        if (calls.isEmpty()) {
            Ui.centeredText(root, "SensaCT Phone", 30f, true)

            val empty = Ui.card(root)

            Ui.centeredText(
                empty,
                "No live call",
                28f,
                true
            )

            Ui.notice(
                empty,
                "When a call arrives, the caller and large call controls will appear here."
            )

            Ui.patientButton(
                root,
                "Back to SensaCT home",
                Ui.navy
            ) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                finish()
            }

            return
        }


        // ---------------------------------------------------------
        // LIVE CALL
        // ---------------------------------------------------------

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
                    addRingingActions(Ui.card(root), call)
                }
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

                    Ui.primaryButton(card, "End call", Ui.red) { CallController.end(call) }

                    Ui.button(
                        card,
                        "Use phone speaker",
                        Ui.teal
                    ) {
                        CallController.requestSpeaker(call)
                    }


                    Ui.button(
                        card,
                        if (AppState.muted)
                            "Unmute microphone"
                        else
                            "Mute microphone"
                    ) {
                        CallController.mute()
                    }


                    Ui.button(
                        card,
                        "KEYPAD"
                    ) {
                        showDtmf(call)
                    }


                    if (
                        call.details.can(
                            Call.Details.CAPABILITY_HOLD
                        )
                    ) {

                        Ui.button(
                            card,
                            "Hold call"
                        ) {
                            CallController.hold(call)
                        }
                    }


                    Ui.instruction(
                        card,
                        "SensaCT switch",
                        "Short press ends the call. A long press is ignored while the call is active."
                    )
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
        // SECONDARY STATUS INFORMATION AT BOTTOM
        // ---------------------------------------------------------

        // Keep diagnostics and navigation out of the ringing screen.
        if (ringingCall != null) return

        val status = Ui.card(root)

        Ui.text(
            status,
            "Call status",
            20f,
            true
        )

        val remoteText =
            if (AppState.remoteEnabled)
                "SensaCT call control ON"
            else
                "SensaCT call control OFF"

        Ui.centeredText(
            status,
            remoteText,
            18f,
            true,
            if (AppState.remoteEnabled)
                Ui.teal
            else
                Ui.amber
        )

        Ui.centeredText(
            status,
            AppState.bleStatus,
            16f,
            false,
            Ui.muted
        )

        Ui.centeredText(
            status,
            AppState.routeStatus,
            18f,
            true,
            Ui.teal
        )


        Ui.button(
            root,
            "Back to SensaCT home"
        ) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )

            finish()
        }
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
            detail("Incoming call")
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

    private fun addRingingActions(parent: LinearLayout, call: Call): TextView {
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

        fun action(title: String, color: Int, onTap: () -> Unit) {
            Ui.primaryButton(actions, title, color, onTap).apply {
                contentDescription = "$title incoming call"
                val params = layoutParams as LinearLayout.LayoutParams
                params.height = Ui.dp(context, buttonHeight)
                params.topMargin = Ui.dp(context, if (horizontal) 8 else 12)
                minHeight = params.height
                setPadding(Ui.dp(context, 6), 0, Ui.dp(context, 6), 0)
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(
                    14, 34, 1, TypedValue.COMPLEX_UNIT_SP
                )
            }
        }
        action("Answer", Ui.teal) { CallController.answer(call) }
        action("Decline", Ui.red) { CallController.reject(call) }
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
