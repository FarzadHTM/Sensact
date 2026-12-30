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
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.os.Build

/** Patient-facing incoming and ongoing call UI. */
class CallActivity : Activity() {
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
        AppState.watch(watcher)
    }

    override fun onStop() {
        AppState.unwatch(watcher)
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
            val caller = CallController.callerLabel(ringingCall)
            ringingHeading?.let { heading ->
                if (heading.text.toString() != caller) {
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

            val card = Ui.card(root)

            if (call.state != Call.STATE_RINGING) {
                Ui.centeredText(card, CallController.callerLabel(call), 30f, true)
            }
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
                // RINGING
                // -------------------------------------------------

                Call.STATE_RINGING -> {

                    if (call !== ringingCall) addRingingActions(card, call)
                    Ui.instruction(
                        card,
                        "SensaCT short press",
                        "Answer the call and use the phone speaker."
                    )

                    Ui.instruction(
                        card,
                        "Hold for 3 seconds",
                        "Reject the incoming call."
                    )
                }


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

    private fun addRingingActions(parent: LinearLayout, call: Call): TextView {
        // Only the name scrolls when it needs more than a third of the display.
        val nameArea = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = Ui.dp(context, resources.configuration.screenHeightDp / 3)
                val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    limit
                } else {
                    minOf(limit, MeasureSpec.getSize(heightMeasureSpec))
                }
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
            }
        }
        val heading = TextView(this).apply {
            text = CallController.callerLabel(call)
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Ui.navy)
            isAccessibilityHeading = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        nameArea.addView(heading, android.widget.FrameLayout.LayoutParams(-1, -2))
        parent.addView(nameArea, LinearLayout.LayoutParams(-1, -2))

        val actions = Ui.primaryGroup(parent)
        Ui.primaryButton(actions, "Answer", Ui.teal) {
            CallController.answer(call)
        }.contentDescription = "Answer incoming call"
        Ui.primaryButton(actions, "Decline", Ui.red) {
            CallController.reject(call)
        }.contentDescription = "Decline incoming call"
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
