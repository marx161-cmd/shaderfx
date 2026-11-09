package dev.marx.shaderfx.cutout.prefs

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Xml
import dev.marx.shaderfx.cutout.util.log
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * Read-only SharedPreferences over /data/local/tmp/shaderfx/cutout_prefs.xml (standard Android
 * prefs XML, seeded from phdp's phdp_settings.xml). Replaces phdp's libxposed remote prefs:
 * polled every POLL_MS, every changed key goes to the listeners, so the file is live-editable
 * like the shaderfx shader files.
 */
class FilePrefs(private val file: File) : SharedPreferences {
    @Volatile private var map: Map<String, Any> = emptyMap()
    private var mtime = -2L
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            reloadIfChanged()
            handler.postDelayed(this, POLL_MS)
        }
    }

    init {
        reloadIfChanged(notify = false)
        handler.postDelayed(poll, POLL_MS)
    }

    fun reloadIfChanged(notify: Boolean = true) {
        val m = if (file.exists()) file.lastModified() else -1L
        if (m == mtime) return
        mtime = m
        val next = runCatching { parse(file) }.getOrElse {
            log("prefs parse failed file=$file", it)
            return
        }
        val old = map
        map = next
        log("prefs loaded file=$file keys=${next.size}")
        if (!notify) return
        val changed = (old.keys + next.keys).filter { old[it] != next[it] }
        for (k in changed) for (l in listeners.toList()) runCatching { l.onSharedPreferenceChanged(this, k) }
    }

    override fun getAll(): Map<String, *> = map
    override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        map[key] as? Set<String> ?: defValues
    override fun getInt(key: String, defValue: Int): Int = (map[key] as? Number)?.toInt() ?: defValue
    override fun getLong(key: String, defValue: Long): Long = (map[key] as? Number)?.toLong() ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = (map[key] as? Number)?.toFloat() ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException("read-only")
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners += l
    }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners -= l
    }

    companion object {
        const val POLL_MS = 2000L

        fun parse(file: File): Map<String, Any> {
            if (!file.exists()) return emptyMap()
            val out = HashMap<String, Any>()
            file.inputStream().use { input ->
                val p = Xml.newPullParser()
                p.setInput(input, "UTF-8")
                var setName: String? = null
                var set: MutableSet<String>? = null
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    if (p.eventType == XmlPullParser.END_TAG && p.name == "set") {
                        if (setName != null && set != null) out[setName] = set
                        setName = null; set = null
                        continue
                    }
                    if (p.eventType != XmlPullParser.START_TAG) continue
                    val name = p.getAttributeValue(null, "name")
                    val value = p.getAttributeValue(null, "value")
                    when (p.name) {
                        "boolean" -> out[name] = value.toBoolean()
                        "int" -> out[name] = value.toInt()
                        "long" -> out[name] = value.toLong()
                        "float" -> out[name] = value.toFloat()
                        "string" -> if (set != null) set.add(p.nextText()) else out[name] = p.nextText()
                        "set" -> { setName = name; set = LinkedHashSet() }
                    }
                }
            }
            return out
        }
    }
}
