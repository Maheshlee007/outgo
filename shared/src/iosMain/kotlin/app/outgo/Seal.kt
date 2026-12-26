package app.outgo.data

// Part of the iPhone version, which does not exist yet: use CryptoKit through a small Swift bridge, with the same file format.
actual fun seal(text: String, password: String): String = throw UnsupportedOperationException("Locked backups need the iPhone version")
actual fun unseal(sealed: String, password: String): String? = null
