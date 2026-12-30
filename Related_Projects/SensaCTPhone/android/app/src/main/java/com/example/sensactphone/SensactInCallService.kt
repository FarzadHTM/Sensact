@file:Suppress("DEPRECATION")

package com.example.sensactphone

import android.annotation.TargetApi
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.OutcomeReceiver
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import java.util.UUID

/** Receives only explicit, immutable notification actions for this app. */
class IncomingCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CallController.service?.handleNotificationAction(intent)
    }
}

/**
 * Default-dialer service.
 * No headset audio profile, recording, or automatic answering.
 */
class SensactInCallService : InCallService() {

    var speakerConfirmed = false
        private set

    var audioAttempt = 0
        private set

    private var endpoints: List<CallEndpoint> = emptyList()

    private var notifiedCall: Call? = null
    private var actionUri: Uri? = null
    private var waitingForScreen = false
    private var postedId: Int? = null
    private val fallback = Runnable {
        waitingForScreen = false
        if (CallController.service === this) updateCallNotification()
    }

    // On an unlocked phone give the large controls a chance to appear first.
    // Only a new call or a rotation starts this timer, never a caller detail update.
    private fun waitForControls() {
        if (waitingForScreen) return
        waitingForScreen = true
        AppState.main.postDelayed(fallback, 450L)
    }

    private fun stopWaiting() {
        if (waitingForScreen) AppState.main.removeCallbacks(fallback)
        waitingForScreen = false
    }

    fun controlsVisibilityChanged(rotating: Boolean = false) {
        if (rotating && !CallActivity.controlsVisible) waitForControls()
        updateCallNotification()
    }


    // =========================================================
    // SERVICE STARTUP
    // =========================================================

    override fun onCreate() {
        super.onCreate()

        CallController.attach(this)

        val channel = NotificationChannel(
            CHANNEL,
            "SensaCT incoming calls",
            NotificationManager.IMPORTANCE_HIGH
        )

        channel.description =
            "Incoming calls when the call screen is hidden"

        // Telecom itself provides the ringtone.
        // Do not create a second ringtone from the notification.
        channel.setSound(null, null)

        channel.enableVibration(true)

        channel.lockscreenVisibility =
            Notification.VISIBILITY_PRIVATE

        val quiet = NotificationChannel(
            QUIET_CHANNEL, "SensaCT call status", NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannels(listOf(channel, quiet))
    }


    // =========================================================
    // NEW CALL
    // =========================================================

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)

        resetSpeakerConfirmation()

        // Leave the immediate full-screen notification path intact on a locked
        // or sleeping phone. Telecom continues handling the ringtone throughout.
        if (call.state == Call.STATE_RINGING && !CallActivity.controlsVisible &&
            getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            waitForControls()
        }
        CallController.add(call)
        showControls()
    }


    // =========================================================
    // CALL REMOVED
    // =========================================================

    override fun onCallRemoved(call: Call) {
        CallController.remove(call)

        if (!CallController.hasCalls()) {
            resetSpeakerConfirmation()

            endpoints = emptyList()

        }

        super.onCallRemoved(call)
    }


    // =========================================================
    // ANDROID REQUESTS IN-CALL UI
    // =========================================================

    override fun onBringToForeground(showDialpad: Boolean) {
        showControls()
    }


    // =========================================================
    // OPEN ACCESSIBLE CALL SCREEN
    // =========================================================

    private fun showControls() {
        try {
            startActivity(
                Intent(this, CallActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_NO_USER_ACTION
                    )
            )

            AppState.log(
                "Requested SensaCT call controls in foreground."
            )

        } catch (e: RuntimeException) {
            if (waitingForScreen) {
                stopWaiting()
                updateCallNotification()
            }
            AppState.log(
                "Android kept the incoming-call notification in front; " +
                        "tap it to show SensaCT call controls."
            )
        }
    }


    // =========================================================
    // AUDIO STATE — ANDROID 11 THROUGH 13
    // =========================================================

    override fun onCallAudioStateChanged(
        audioState: CallAudioState
    ) {
        super.onCallAudioStateChanged(audioState)

        if (Build.VERSION.SDK_INT < 34) {

            speakerConfirmed =
                audioState.route == CallAudioState.ROUTE_SPEAKER

            val name = when (audioState.route) {

                CallAudioState.ROUTE_SPEAKER ->
                    "Speaker — confirmed by Android"

                CallAudioState.ROUTE_BLUETOOTH ->
                    "Bluetooth audio — NOT phone speaker"

                CallAudioState.ROUTE_EARPIECE ->
                    "Earpiece"

                CallAudioState.ROUTE_WIRED_HEADSET ->
                    "Wired headset"

                else ->
                    "Audio route ${audioState.route}"
            }

            AppState.audio(
                name,
                audioState.isMuted
            )

            if (speakerConfirmed) {
                CallController.onSpeakerConfirmed()
            } else {
                CallController.retrySpeakerIfNeeded()
            }
        }
    }


    // =========================================================
    // AVAILABLE ENDPOINTS — ANDROID 14+
    // =========================================================

    @TargetApi(34)
    override fun onAvailableCallEndpointsChanged(
        availableEndpoints: MutableList<CallEndpoint>
    ) {
        super.onAvailableCallEndpointsChanged(
            availableEndpoints
        )

        endpoints =
            availableEndpoints.toList()

        // Speaker often appears only after the call becomes ACTIVE.
        CallController.retrySpeakerIfNeeded()
    }


    // =========================================================
    // CURRENT AUDIO ENDPOINT — ANDROID 14+
    // =========================================================

    @TargetApi(34)
    override fun onCallEndpointChanged(
        callEndpoint: CallEndpoint
    ) {
        super.onCallEndpointChanged(callEndpoint)

        speakerConfirmed =
            callEndpoint.endpointType ==
                    CallEndpoint.TYPE_SPEAKER

        AppState.audio(
            if (speakerConfirmed) {
                "Speaker — confirmed by Android"
            } else {
                "${callEndpoint.endpointName} — confirmed by Android"
            }
        )

        if (speakerConfirmed) {
            CallController.onSpeakerConfirmed()
        } else {
            CallController.retrySpeakerIfNeeded()
        }
    }


    // =========================================================
    // MUTE STATE — ANDROID 14+
    // =========================================================

    @TargetApi(34)
    override fun onMuteStateChanged(
        isMuted: Boolean
    ) {
        super.onMuteStateChanged(isMuted)

        AppState.audio(
            AppState.routeStatus,
            isMuted
        )
    }


    // =========================================================
    // SPEAKER CONFIRMATION
    // =========================================================

    /**
     * Reset state when starting a new call
     * or a new automatic speaker attempt.
     */
    fun resetSpeakerConfirmation() {
        speakerConfirmed = false
        audioAttempt++
    }


    fun beginSpeakerAttempt(): Int {
        speakerConfirmed = false
        audioAttempt++

        return audioAttempt
    }


    // =========================================================
    // REQUEST PHONE SPEAKER
    // =========================================================

    fun requestSpeakerRoute() {
        try {

            AppState.log(
                "Requesting phone loudspeaker."
            )

            if (Build.VERSION.SDK_INT >= 34) {

                val endpoint =
                    endpoints.firstOrNull {
                        it.endpointType ==
                                CallEndpoint.TYPE_SPEAKER
                    }

                if (endpoint == null) {

                    AppState.log(
                        "Speaker endpoint not available yet; " +
                                "waiting for Android endpoint update."
                    )

                    return
                }

                requestCallEndpointChange(
                    endpoint,
                    mainExecutor,

                    object :
                        OutcomeReceiver<
                                Void,
                                CallEndpointException
                                > {

                        override fun onResult(
                            result: Void?
                        ) {
                            AppState.log(
                                "Speaker endpoint request accepted; " +
                                        "waiting for Android route confirmation."
                            )
                        }

                        override fun onError(
                            error: CallEndpointException
                        ) {
                            AppState.log(
                                "Speaker request failed: ${error.code}"
                            )
                        }
                    }
                )

            } else {

                // Android 11 patient-phone path.
                setAudioRoute(
                    CallAudioState.ROUTE_SPEAKER
                )
            }

        } catch (e: RuntimeException) {

            AppState.log(
                "Speaker request error: " +
                        e.javaClass.simpleName
            )
        }
    }


    // =========================================================
    // CALL NOTIFICATION
    // =========================================================

    private fun callAction(action: String, uri: Uri): PendingIntent {
        val intent = Intent(this, IncomingCallReceiver::class.java)
            .setAction(action)
            .setData(uri)
        return PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun handleNotificationAction(intent: Intent) {
        val call = notifiedCall ?: return
        if (intent.data == null || intent.data != actionUri || call.state != Call.STATE_RINGING) return
        when (intent.action) {
            ANSWER -> CallController.answer(call)
            DECLINE -> CallController.reject(call, "notification")
        }
    }

    fun updateCallNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val calls = CallController.calls()
        val ringingCall = calls.firstOrNull { it.state == Call.STATE_RINGING }
        if (ringingCall == null || CallActivity.controlsVisible) stopWaiting()
        val alert = ringingCall != null && !CallActivity.controlsVisible && !waitingForScreen
        val id = if (alert) ID else QUIET_ID
        val newRing = alert && (ringingCall !== notifiedCall || postedId != ID)
        if (ringingCall !== notifiedCall) {
            // Never reuse a notification action for a different caller.
            notifiedCall = ringingCall
            actionUri = ringingCall?.let { Uri.fromParts("sensact", UUID.randomUUID().toString(), null) }
        }

        if (calls.isEmpty()) {
            postedId?.let { manager.cancel(it) }
            postedId = null
            return
        }

        // Different IDs allow Android to drop a heads-up banner immediately
        // without changing the user's incoming-call channel settings.
        if (postedId != id) postedId?.let { manager.cancel(it) }


        // -----------------------------------------------------
        // CALL ACTIVITY INTENT
        // -----------------------------------------------------

        val intent =
            Intent(
                this,
                CallActivity::class.java
            )
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_NO_USER_ACTION
                )


        val pi =
            PendingIntent.getActivity(
                this,
                40,
                intent,

                PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE
            )


        // -----------------------------------------------------
        // NOTIFICATION TITLE
        // -----------------------------------------------------

        val title =
            if (ringingCall != null) {

                val who =
                    CallController.callerLabel(
                        ringingCall
                    )

                if (
                    who ==
                    "Private / unknown caller"
                ) {
                    "Incoming call"
                } else {
                    who
                }

            } else {

                "SensaCT call controls"
            }


        // -----------------------------------------------------
        // NOTIFICATION MESSAGE
        // -----------------------------------------------------

        val text = if (ringingCall != null) "Incoming call" else AppState.callStatus


        // -----------------------------------------------------
        // BUILD NOTIFICATION
        // -----------------------------------------------------

        val notification =
            Notification.Builder(
                this,
                if (alert) CHANNEL else QUIET_CHANNEL
            )
                .setSmallIcon(
                    android.R.drawable.sym_action_call
                )
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(
                    Notification.CATEGORY_CALL
                )
                .setVisibility(
                    Notification.VISIBILITY_PRIVATE
                )
                .setOngoing(true)
                .setContentIntent(pi)
                .setPriority(
                    if (alert) Notification.PRIORITY_MAX else Notification.PRIORITY_LOW
                )
                .setOnlyAlertOnce(!newRing)


        // -----------------------------------------------------
        // Android may show a heads-up notification while the phone is unlocked.
        // -----------------------------------------------------

        if (ringingCall != null) {
            val uri = checkNotNull(actionUri)
            val answer = callAction(ANSWER, uri)
            val decline = callAction(DECLINE, uri)
            if (alert) notification.setFullScreenIntent(pi, true)
            if (alert && Build.VERSION.SDK_INT >= 31) {
                val caller = Person.Builder().setName(title).build()
                notification.setStyle(Notification.CallStyle.forIncomingCall(caller, decline, answer))
            } else {
                notification.addAction(android.R.drawable.sym_action_call, "Answer", answer)
                notification.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", decline)
            }
        }


        manager.notify(id, notification.build())
        postedId = id
    }


    // =========================================================
    // SERVICE SHUTDOWN
    // =========================================================

    override fun onDestroy() {

        audioAttempt++

        stopWaiting()
        if (CallController.service === this) {
            CallController.detach(this)
            val manager = getSystemService(NotificationManager::class.java)
            manager.cancel(ID)
            manager.cancel(QUIET_ID)
        }

        super.onDestroy()
    }


    // =========================================================
    // CONSTANTS
    // =========================================================

    companion object {
        private const val ANSWER = "com.example.sensactphone.ANSWER"
        private const val DECLINE = "com.example.sensactphone.DECLINE"

        // New channel ID so Android creates a fresh
        // high-importance incoming-call channel.
        const val CHANNEL =
            "sensact_calls_v2"

        const val ID = 42
        private const val QUIET_CHANNEL = "sensact_call_status"
        private const val QUIET_ID = 43
    }
}
