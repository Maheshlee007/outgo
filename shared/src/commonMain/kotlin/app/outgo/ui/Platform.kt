package app.outgo.ui

/** What only the phone can do. Android implements it; the screenshots use a stand-in. */
interface Platform {
    val canReadAlerts: Boolean

    /** Re-read whenever the app comes to the front, because these are changed in the phone's settings. */
    fun access(): Access

    fun askSms()
    fun openNotificationAccess()
    fun askNotify()
    fun openAppInfo()

    /** Finds payments in the last [days] days of SMS. Calls back with how many are new. */
    fun readOldSms(days: Int, done: (Int) -> Unit)

    fun saveFile(name: String, mime: String, content: String)
    fun openFile(onText: (String) -> Unit)

    /** Apps that could send payment alerts: package to name. */
    fun installedApps(): List<Pair<String, String>>
    fun canLock(): Boolean
    fun shareText(text: String)
    val version: String

    /** Who made the phone, in lower case: some makers stop apps in the background unless told not to. */
    val maker: String
    fun askBattery()

    /** Lets you pick the folder for the daily backup. Calls back with its address and its name. */
    fun pickFolder(done: (String, String) -> Unit)
    /** Saves a backup there now. Calls back with whether it worked. */
    fun backUpNow(done: (Boolean) -> Unit)
}

data class Access(
    val sms: Boolean = false, val alerts: Boolean = false, val notify: Boolean = false,
    /** Android may not put the app to sleep. */
    val awake: Boolean = true,
    /** Access to alerts is on and Android is really delivering them. */
    val listening: Boolean = true,
) {
    val nothing get() = !sms && !alerts
    val all get() = sms && alerts && notify
}
