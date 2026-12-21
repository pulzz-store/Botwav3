package id.pulzzstore.asistenjp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object ActionLog {
    private const val MAX_LINES = 160
    private val lines = ArrayDeque<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(message: String) {
        val stamp = timeFmt.format(Date())
        val entry = "$stamp | $message"
        if (lines.size >= MAX_LINES) {
            lines.removeFirst()
        }
        lines.addLast(entry)
        notifyListeners()
    }

    @Synchronized
    fun clear() {
        lines.clear()
        notifyListeners()
    }

    @Synchronized
    fun dump(): String {
        if (lines.isEmpty()) return "Belum ada aktivitas."
        return lines.joinToString("\n")
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (l in listeners) {
            try {
                l.invoke()
            } catch (_: Exception) {
            }
        }
    }
}
