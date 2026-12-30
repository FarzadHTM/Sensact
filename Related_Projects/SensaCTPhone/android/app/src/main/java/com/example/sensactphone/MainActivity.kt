@file:Suppress("DEPRECATION")
package com.example.sensactphone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.text.InputType
import android.view.View
import android.widget.*
import android.app.Dialog
import android.view.Gravity
import android.view.ViewGroup

/** Patient-first UI. Call/BLE behavior remains in the existing controller/service classes. */
@SuppressLint("MissingPermission")
class MainActivity : Activity() {
    private lateinit var pages: LinearLayout
    private lateinit var pageScroll: ScrollView
    private var tab = "Home"

    private var bleText: TextView? = null
    private var eventText: TextView? = null
    private var callText: TextView? = null
    private var routeText: TextView? = null
    private var roleText: TextView? = null
    private var alertStatus: TextView? = null
    private var defaultPhoneButton: Button? = null
    private var remoteStateText: TextView? = null
    private var armButton: Button? = null
    private var currentCallButton: Button? = null
    private var logText: TextView? = null
    private var deviceList: LinearLayout? = null
    private var dialDialog: Dialog? = null
    private var dialEntry: EditText? = null
    private var contactsDialog: ContactsDialog? = null

    private var scanning = false
    private var scanner: BluetoothLeScanner? = null
    private val results = linkedMapOf<String, ScanResult>()
    private val watcher: () -> Unit = { refresh() }
    private val stopScanTask = Runnable {
        stopScan()
        AppState.log("Scan finished. Tap a result or scan again.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getString("tab") ?: "Home"

        pages = Ui.root(this)
        pageScroll = pages.parent as ScrollView

        buildPage()
        if (savedInstanceState == null) {
            handleDialIntent(intent)
        } else if (savedInstanceState.getBoolean("contactsOpen") && hasContactsPermission()) {
            showContacts()
        } else {
            savedInstanceState.getString("dialNumber")?.let { showDialPad(it) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("tab", tab)
        outState.putBoolean("contactsOpen", contactsDialog?.isShowing == true)
        if (dialDialog?.isShowing == true) {
            outState.putString("dialNumber", dialEntry?.text?.toString())
        }
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        AppState.watch(watcher)
        resumeSavedConnection()
    }

    override fun onStop() {
        AppState.unwatch(watcher)
        stopScan()
        super.onStop()
    }

    override fun onDestroy() {
        dialDialog?.dismiss()
        contactsDialog?.dismiss()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == SHOW_HOME) {
            dialDialog?.dismiss()
            contactsDialog?.dismiss()
            stopScan()
            showPage("Home")
        } else {
            handleDialIntent(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::pages.isInitialized) refresh()
        refreshAlertStatus()
    }

    override fun onBackPressed() {
        when (tab) {
            "Log" -> showPage("Setup")
            "Setup" -> showPage("Home")
            else -> super.onBackPressed()
        }
    }

    private fun resumeSavedConnection() {
        if (AppState.selectedC5Address == null || !BleButtonService.canConnect(this)) return
        startC5Service(Intent(this, BleButtonService::class.java))
    }

    private fun startC5Service(intent: Intent) {
        try {
            startForegroundService(intent)
        } catch (e: RuntimeException) {
            message("Could not start the C5 connection: ${e.javaClass.simpleName}")
        }
    }

    private fun handleDialIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_DIAL || intent?.action == Intent.ACTION_VIEW) {
            showPage("Home")
            showDialPad(intent.data?.schemeSpecificPart ?: "")
        }
    }

    private fun showPage(page: String) {
        tab = page
        buildPage()
        pageScroll.scrollTo(0, 0)
    }

    private fun buildPage() {
        bleText = null
        eventText = null
        callText = null
        routeText = null
        roleText = null
        alertStatus = null
        defaultPhoneButton = null
        remoteStateText = null
        armButton = null
        currentCallButton = null
        logText = null
        deviceList = null

        pages.removeAllViews()

        when (tab) {
            "Home" -> buildHome()
            "Setup" -> buildSetup()
            "Log" -> buildLog()
            else -> {
                tab = "Home"
                buildHome()
            }
        }

        refresh()
    }

    private fun buildHome() {
        Ui.text(pages, "SensaCT Phone", 26f, true).isAccessibilityHeading = true
        val actions = Ui.primaryGroup(pages)
        val height = resources.configuration.screenHeightDp
        val horizontal = actions.orientation == LinearLayout.HORIZONTAL
        val target = if (horizontal) (height * 42 / 100).coerceIn(56, 178)
                     else (height * 28 / 100).coerceIn(108, 220)
        val gap = if (horizontal) 8 else 14
        Ui.largeAction(actions, "Dial a number", Ui.teal, target, gap, lines = 2) {
            showDialPad("")
        }
        Ui.largeAction(actions, "Contacts", Ui.navy, target, gap) {
            if (hasContactsPermission()) {
                showContacts()
            } else {
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), OPEN_CONTACTS_PERMISSION)
            }
        }
        currentCallButton = Ui.compactButton(pages, "Return to call") {
            startActivity(Intent(this, CallActivity::class.java))
        }
        Ui.compactButton(pages, "Settings") { showPage("Setup") }.apply {
            background = Ui.shape(context, android.graphics.Color.WHITE, Ui.border)
            setTextColor(Ui.navy)
            (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(context, 16)
        }
        remoteStateText = Ui.centeredText(pages, "", 16f, true)
    }

    /** Caregiver/setup page. Keeps technical controls away from the patient's main screen. */
    private fun buildSetup() {
        Ui.text(pages, "Settings", 26f, true).isAccessibilityHeading = true
        Ui.compactButton(pages, "Back to Home") { showPage("Home") }
        Ui.compactButton(pages, "Event log") { showPage("Log") }

        val connection = Ui.card(pages)
        Ui.text(connection, "SensaCT connection", 22f, true)
        remoteStateText = Ui.text(connection, "", 17f, true)
        bleText = Ui.text(connection, "", 20f, true)
        eventText = Ui.text(connection, "", 16f)
        callText = Ui.text(connection, "", 17f)
        routeText = Ui.text(connection, "", 16f)
        armButton = Ui.compactButton(connection, "Turn ON call control", Ui.teal) { toggleArm() }
        Ui.compactButton(connection, "Scan for SensaCT C5", Ui.teal) { startScan() }
        Ui.compactButton(connection, "Disconnect C5") {
            stopScan()
            AppState.disconnectC5()
            stopService(Intent(this, BleButtonService::class.java))
        }

        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        connection.addView(deviceList)
        showDevices()
        Ui.notice(connection, "Select the C5 once. SensaCT reconnects to that C5 automatically when it is in range and powered on.")

        val phone = Ui.card(pages)
        Ui.text(phone, "Phone permissions and setup", 22f, true)
        roleText = Ui.text(phone, "", 17f, true)
        defaultPhoneButton = Ui.compactButton(phone, "Set SensaCT as default Phone") { requestRole() }
        alertStatus = Ui.text(phone, "", 17f, true)
        refreshAlertStatus()
        Ui.compactButton(phone, "Call notifications") { requestNotifications() }
        Ui.compactButton(phone, "Allow contacts / caller names") { requestContacts() }
        Ui.compactButton(phone, "Default-app settings / restore Phone") {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }

        if (Build.VERSION.SDK_INT >= 34) {
            Ui.compactButton(phone, "Incoming-call full-screen permission") {
                val permissionIntent = Intent(
                    Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:$packageName")
                )
                try {
                    startActivity(permissionIntent)
                } catch (_: android.content.ActivityNotFoundException) {
                    message("This device does not provide the full-screen permission screen.")
                } catch (_: SecurityException) {
                    message("This device blocked access to the full-screen permission screen.")
                }
            }
        }

        Ui.notice(phone, "Call control resumes when the selected C5 is ready and SensaCT is the default Phone app. Turn OFF pauses call control. Disconnect C5 stops automatic reconnect.")

        val help = Ui.card(pages)
        Ui.text(help, "Using the SensaCT switch", 22f, true)
        Ui.instruction(help, "Short press", "Answer an incoming call or end an active call.")
        Ui.instruction(help, "Hold for 3 seconds", "Decline an incoming call.")

        val safety = Ui.card(pages)
        Ui.text(safety, "Support information", 20f, true)
        Ui.notice(safety, "The selected C5 uses the SensaCT BLE service. This prototype does not use application-level BLE authentication, so keep setup and pairing under caregiver/staff control.")
    }

    private fun buildLog() {
        Ui.compactButton(pages, "Back to Settings") { showPage("Setup") }
        val card = Ui.card(pages)
        Ui.text(card, "Local event log", 22f, true)
        Ui.notice(card, "For troubleshooting only. The last 100 events are kept in memory; caller numbers are not logged.")
        Ui.compactButton(card, "Clear log") { AppState.clearLog() }
        logText = Ui.text(card, "", 15f).apply { setTextIsSelectable(true) }
    }

    private fun refresh() {
        bleText?.text = AppState.bleStatus
        eventText?.text = "${AppState.lastEvent}\n${AppState.receivedCount} fresh events received"
        callText?.text = AppState.callStatus
        routeText?.text = AppState.routeStatus
        val isDefaultPhone = isDefaultDialer()
        roleText?.text = if (isDefaultPhone) {
            "SensaCT is the default Phone app"
        } else {
            "SensaCT is not the default Phone app"
        }
        defaultPhoneButton?.visibility = if (isDefaultPhone) View.GONE else View.VISIBLE

        remoteStateText?.apply {
            val feature = if (tab == "Home") "SensaCT switch" else "Call control"
            text = when {
                AppState.remoteEnabled -> "$feature ON"
                AppState.controlRequested -> "$feature paused"
                else -> "$feature OFF"
            }
            setTextColor(if (AppState.remoteEnabled) Ui.teal else Ui.amber)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }

        armButton?.let { button ->
            if (AppState.controlRequested) {
                button.text = "Turn OFF call control"
                button.contentDescription = "Turn off SensaCT call control"
                Ui.setButtonColor(button, Ui.red)
            } else {
                button.text = "Turn ON call control"
                button.contentDescription = "Turn on SensaCT call control"
                Ui.setButtonColor(button, Ui.teal)
            }
        }

        currentCallButton?.visibility = if (CallController.hasCalls()) View.VISIBLE else View.GONE
        logText?.text = AppState.logText()
    }

    private fun isDefaultDialer(): Boolean = AppState.isDefaultDialer()

    private fun requestRole() {
        if (isDefaultDialer()) return

        val role = getSystemService(RoleManager::class.java)
        if (role == null || !role.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            message("Phone role is unavailable on this device.")
            return
        }

        try {
            startActivityForResult(role.createRequestRoleIntent(RoleManager.ROLE_DIALER), 101)
        } catch (_: ActivityNotFoundException) {
            message("Open Android's Default apps settings to choose the Phone app.")
        }
    }

    private fun toggleArm() {
        if (AppState.controlRequested) {
            AppState.arm(false)
            return
        }

        if (!isDefaultDialer()) {
            requestRole()
            return
        }

        if (!AppState.subscribed) {
            message("Connect the SensaCT C5 in Settings and wait for notifications ON first.")
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Turn on SensaCT call control?")
            .setMessage("Short press will answer a ringing call or end an active call. Holding the SensaCT switch for 3 seconds will reject a ringing call.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Turn ON") { _, _ -> AppState.arm(true) }
            .show()
    }

    private fun refreshAlertStatus() {
        val status = alertStatus ?: return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(SensactInCallService.CHANNEL)
        val notifications = when {
            !manager.areNotificationsEnabled() -> "Notifications off"
            channel == null -> "Notifications allowed"
            channel.importance == NotificationManager.IMPORTANCE_NONE -> "Call notifications off"
            channel.importance < NotificationManager.IMPORTANCE_HIGH -> "Call alerts set to low priority"
            else -> "Call notifications on"
        }
        status.text = if (Build.VERSION.SDK_INT >= 34) {
            val fullScreen = if (manager.canUseFullScreenIntent()) "allowed" else "off"
            "$notifications\nFull-screen call alerts $fullScreen"
        } else {
            notifications
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 103)
            return
        }
        openNotificationSettings()
    }

    private fun openNotificationSettings() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(SensactInCallService.CHANNEL)
        val settings = if (manager.areNotificationsEnabled() && channel != null) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        try {
            startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (_: ActivityNotFoundException) {
            message("Open SensaCT Phone in Android Settings to manage call alerts.")
        }
    }

    private fun requestContacts() {
        if (hasContactsPermission()) {
            message("Contacts permission is already enabled. Saved caller names and photos can be shown.")
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), CALLER_NAMES_PERMISSION)
        }
    }

    private fun hasContactsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun showContacts() {
        contactsDialog?.dismiss()
        contactsDialog = ContactsDialog(this, ::placeCall).also { it.show() }
    }

    private fun neededBlePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun startScan() {
        val missing = neededBlePermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 102)
            return
        }

        if (Build.VERSION.SDK_INT <= 30 && !getSystemService(LocationManager::class.java).isLocationEnabled) {
            message("Android 11 needs Location ON for the Bluetooth scan. Enable Location, then scan again.")
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            return
        }

        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            message("No Bluetooth adapter is available on this phone.")
            return
        }

        if (!adapter.isEnabled) {
            startActivityForResult(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), 104)
            return
        }

        stopScan()
        results.clear()
        showDevices()
        scanner = adapter.bluetoothLeScanner

        try {
            scanning = true
            scanner?.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleButtonService.SERVICE_UUID)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                scanCallback
            )
            AppState.log("Scanning for C5 service for 15 seconds…")
            AppState.main.postDelayed(stopScanTask, 15000L)
        } catch (e: RuntimeException) {
            scanning = false
            message("Scan failed: ${e.javaClass.simpleName}")
        }
    }

    private fun stopScan() {
        AppState.main.removeCallbacks(stopScanTask)
        if (scanning) {
            try {
                scanner?.stopScan(scanCallback)
            } catch (_: RuntimeException) {
            }
        }
        scanning = false
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            AppState.main.post {
                if (!scanning) return@post
                val address = result.device.address
                val isNew = !results.containsKey(address)
                results[address] = result
                if (isNew) showDevices()
            }
        }

        override fun onScanFailed(errorCode: Int) {
            AppState.main.post {
                stopScan()
                AppState.log("Scan failed: $errorCode")
            }
        }
    }

    private fun showDevices() {
        val list = deviceList ?: return
        list.removeAllViews()

        if (results.isEmpty()) {
            Ui.notice(list, "No scan results yet.")
            return
        }

        results.forEach { (address, result) ->
            val name = result.scanRecord?.deviceName ?: "SensaCT-compatible service"
            Ui.button(list, "$name\n$address") {
                AlertDialog.Builder(this)
                    .setTitle("Connect and enable call control?")
                    .setMessage("$name\n$address\n\nConfirm this is your SensaCT C5. The app will reconnect to it and resume call control when the Bluetooth link is ready and SensaCT is the default Phone app.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Connect and enable") { _, _ ->
                        stopScan()
                        startC5Service(
                            Intent(this, BleButtonService::class.java)
                                .putExtra(BleButtonService.ADDRESS, address)
                        )
                    }
                    .show()
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == 102 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startScan()
        } else if (requestCode == 102) {
            message("Bluetooth scan permission was denied. SensaCT cannot connect until it is allowed.")
        } else if (requestCode == 103) {
            refreshAlertStatus()
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_DENIED) {
                AlertDialog.Builder(this)
                    .setMessage("Allow notifications for incoming call alerts.")
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Open settings") { _, _ -> openNotificationSettings() }
                    .show()
            }
        } else if (requestCode == 105) {
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                message("Tap Call when you are ready.")
            } else {
                message("Allow phone calls to place a call from SensaCT.")
            }
        } else if (requestCode == OPEN_CONTACTS_PERMISSION) {
            if (hasContactsPermission()) {
                showContacts()
            } else {
                AlertDialog.Builder(this)
                    .setMessage("Allow Contacts access to use your saved phone numbers in SensaCT.")
                    .setNegativeButton("Close", null)
                    .setPositiveButton("App settings") { _, _ ->
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", packageName, null))
                        )
                    }
                    .show()
            }
        } else if (requestCode == CALLER_NAMES_PERMISSION) {
            if (hasContactsPermission()) {
                message("Contacts enabled. Saved caller names and photos can now appear on the call screen.")
            } else {
                message("Contacts permission denied. Calls still work; the app will show the number when available.")
            }
        }
    }

    private fun showDialPad(initial: String) {
        contactsDialog?.dismiss()
        dialDialog?.dismiss()

        val dialog =
            Dialog(
                this,
                android.R.style.Theme_Material_Light_NoActionBar_Fullscreen
            )


        // ---------------------------------------------------------
        // FULL SCREEN CONTAINER
        // ---------------------------------------------------------

        val scroll =
            ScrollView(this).apply {

                setBackgroundColor(
                    Ui.background
                )

                isFillViewport =
                    true
            }


        val content =
            LinearLayout(this).apply {

                orientation =
                    LinearLayout.VERTICAL

                gravity =
                    Gravity.CENTER_HORIZONTAL

                setPadding(
                    Ui.dp(this@MainActivity, 22),
                    Ui.dp(this@MainActivity, 10),
                    Ui.dp(this@MainActivity, 22),
                    Ui.dp(this@MainActivity, 28)
                )
            }


        scroll.addView(
            content,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )


        // ---------------------------------------------------------
        // TITLE
        // ---------------------------------------------------------

        Ui.centeredText(
            content,
            "Dial a number",
            34f,
            true
        )


        // ---------------------------------------------------------
        // NUMBER DISPLAY
        // ---------------------------------------------------------

        val entry =
            EditText(this).apply {

                inputType =
                    InputType.TYPE_CLASS_PHONE

                hint =
                    "Phone number"

                setText(initial)

                textSize =
                    34f

                gravity =
                    Gravity.CENTER

                minHeight =
                    Ui.dp(
                        this@MainActivity,
                        82
                    )

                setSingleLine(true)

                // We already provide a large accessible keypad.
                // Avoid covering it with Android's keyboard.
                showSoftInputOnFocus =
                    false


                content.addView(
                    this,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {

                        bottomMargin =
                            Ui.dp(
                                this@MainActivity,
                                18
                            )
                    }
                )
            }

        dialDialog = dialog
        dialEntry = entry
        dialog.setOnDismissListener {
            if (dialDialog === dialog) {
                dialDialog = null
                dialEntry = null
            }
        }

        // ---------------------------------------------------------
        // LARGE NUMBER KEYS
        // ---------------------------------------------------------

        listOf(
            "123",
            "456",
            "789",
            "*0#"
        ).forEach { digits ->

            val row =
                LinearLayout(this).apply {

                    orientation =
                        LinearLayout.HORIZONTAL
                }


            content.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {

                    topMargin =
                        Ui.dp(
                            this@MainActivity,
                            7
                        )
                }
            )


            digits.forEach { digit ->

                val key =
                    Button(this).apply {

                        text =
                            digit.toString()

                        textSize =
                            30f

                        isAllCaps =
                            false

                        minHeight =
                            Ui.dp(
                                this@MainActivity,
                                82
                            )

                        gravity =
                            Gravity.CENTER

                        background =
                            Ui.shape(
                                this@MainActivity,
                                Ui.navy,
                                radius = 18
                            )

                        setTextColor(
                            android.graphics.Color.WHITE
                        )

                        contentDescription =
                            "Number $digit"


                        setOnClickListener {

                            entry.append(
                                digit.toString()
                            )
                        }
                    }


                row.addView(
                    key,
                    LinearLayout.LayoutParams(
                        0,
                        Ui.dp(
                            this@MainActivity,
                            82
                        ),
                        1f
                    ).apply {

                        marginStart =
                            Ui.dp(
                                this@MainActivity,
                                5
                            )

                        marginEnd =
                            Ui.dp(
                                this@MainActivity,
                                5
                            )
                    }
                )
            }
        }


        // ---------------------------------------------------------
        // DELETE
        // ---------------------------------------------------------

        Ui.button(
            content,
            "⌫  Delete last digit"
        ) {

            if (
                entry.text.isNotEmpty()
            ) {

                entry.text.delete(
                    entry.text.length - 1,
                    entry.text.length
                )
            }
        }


        Ui.compactButton(content, "Close dial pad") { dialog.dismiss() }

        // On a phone-sized screen, keep Call visible while the keypad scrolls.
        val footer = if (resources.configuration.screenHeightDp >= 360) {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 18), 0, Ui.dp(context, 18), Ui.dp(context, 12))
            }
        } else {
            content
        }
        Ui.primaryButton(footer, "Call", Ui.teal) {
            if (placeCall(entry.text.toString())) dialog.dismiss()
        }

        val layout = if (footer === content) scroll else LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.background)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(footer, LinearLayout.LayoutParams(-1, -2))
        }
        dialog.setContentView(layout)

        dialog.setOnShowListener {

            dialog.window?.apply {

                setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                statusBarColor =
                    Ui.navy

                navigationBarColor =
                    Ui.navy
            }
        }


        dialog.show()
    }

    private fun placeCall(raw: String): Boolean {
        val digits = PhoneNumberUtils.replaceUnicodeDigits(raw)
        val dialCharacters = "0123456789+*#,;"
        if (digits.any {
                it !in dialCharacters && it !in "()-." && !it.isWhitespace() &&
                    Character.getType(it) != Character.FORMAT.toInt()
            }
        ) {
            message("This number has unsupported characters. Enter the number using the dial pad.")
            return false
        }
        val number = digits.filter { it in dialCharacters }
        if (number.none { it in "0123456789*#" }) {
            message("Enter a number first.")
            return false
        }

        if (!isDefaultDialer()) {
            requestRole()
            return false
        }

        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 105)
            return false
        }

        return try {
            val extras = Bundle().apply {
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true)
            }
            getSystemService(TelecomManager::class.java)
                .placeCall(Uri.fromParts("tel", number, null), extras)
            true
        } catch (e: RuntimeException) {
            message("Call could not start: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun message(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        AppState.log(text)
    }

    companion object {
        internal const val SHOW_HOME = "com.example.sensactphone.SHOW_HOME"
        private const val CALLER_NAMES_PERMISSION = 106
        private const val OPEN_CONTACTS_PERMISSION = 107
    }
}
