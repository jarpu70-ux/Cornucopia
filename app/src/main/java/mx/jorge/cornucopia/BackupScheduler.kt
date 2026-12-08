package mx.jorge.cornucopia

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.Calendar

/**
 * Respaldo automático a las 4:00 PM y a las 12:00 AM (00:00), aunque la app esté cerrada.
 *
 * Usa una alarma inexacta (no requiere permiso de alarmas exactas): Android puede
 * retrasarla unos minutos para ahorrar batería. Si el teléfono estaba apagado a esa hora,
 * el respaldo de ese horario se hace al encender o al abrir la app.
 */
object BackupScheduler {
    /** Horarios del día: (hora, nombre en el archivo). */
    private val SLOTS = listOf(0 to "0000", 16 to "1600")

    class Slot(@JvmField val time: Long, @JvmField val label: String)

    /** El siguiente horario después de [now]. */
    @JvmStatic
    fun next(now: Long): Slot {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        for (dayOffset in 0..1) {
            for ((hour, label) in SLOTS) {
                val t = Calendar.getInstance().apply {
                    timeInMillis = now
                    add(Calendar.DAY_OF_YEAR, dayOffset)
                    set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                if (t.timeInMillis > c.timeInMillis) return Slot(t.timeInMillis, label)
            }
        }
        throw IllegalStateException("sin horario")
    }

    /** El último horario que ya pasó (o es ahora). */
    @JvmStatic
    fun previous(now: Long): Slot {
        var best: Slot? = null
        for (dayOffset in -1..0) {
            for ((hour, label) in SLOTS) {
                val t = Calendar.getInstance().apply {
                    timeInMillis = now
                    add(Calendar.DAY_OF_YEAR, dayOffset)
                    set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                if (t.timeInMillis <= now && (best == null || t.timeInMillis > best.time)) best = Slot(t.timeInMillis, label)
            }
        }
        return best!!
    }

    /** Programa la siguiente alarma (reemplaza la anterior). */
    @JvmStatic
    fun schedule(context: Context) {
        runCatching {
            val slot = next(System.currentTimeMillis())
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val intent = Intent(context, BackupAlarmReceiver::class.java)
                .setAction(BackupAlarmReceiver.ACTION)
                .putExtra("time", slot.time).putExtra("label", slot.label)
            val pi = PendingIntent.getBroadcast(context, 7, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, slot.time, pi)
        }
    }

    /** Si el último horario pasó sin respaldo (teléfono apagado, etc.), lo hace ahora. */
    @JvmStatic
    fun catchUp(context: Context) {
        val slot = previous(System.currentTimeMillis())
        if (CatalogBackup.lastScheduledSlot(context) < slot.time) {
            CatalogBackup.scheduledBackup(context, slot.time, slot.label)
        }
    }
}

class BackupAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                if (intent.action == ACTION) {
                    val time = intent.getLongExtra("time", System.currentTimeMillis())
                    val label = intent.getStringExtra("label") ?: BackupScheduler.previous(System.currentTimeMillis()).label
                    CatalogBackup.scheduledBackup(app, time, label)
                } else {
                    // Encendido o app actualizada: ponerse al día y volver a programar.
                    BackupScheduler.catchUp(app)
                }
                BackupScheduler.schedule(app)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION = "mx.jorge.cornucopia.RESPALDO_PROGRAMADO"
    }
}
