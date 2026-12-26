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
}

data class Access(val sms: Boolean = false, val alerts: Boolean = false, val notify: Boolean = false) {
    val nothing get() = !sms && !alerts
    val all get() = sms && alerts && notify
}
