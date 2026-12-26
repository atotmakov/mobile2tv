package app.mobile2tv

import android.content.Context

/** The viewer's page or direct input only. No resolved video, TV or relay details. */
internal class LastLink(context: Context) {
    private val preferences = context.getSharedPreferences("last_cast", Context.MODE_PRIVATE)

    fun read(): String? {
        val link = preferences.getString("source", null) ?: return null
        if (mediaUrl(link) != null) return link
        clear()
        return null
    }

    fun save(input: String) {
        val link = input.trim()
        if (mediaUrl(link) != null) preferences.edit().putString("source", link).apply()
    }

    fun clear() = preferences.edit().remove("source").apply()
}
