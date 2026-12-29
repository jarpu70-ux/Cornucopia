package mx.jorge.cornucopia

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Recibe lo que pide Cornucopia en el reloj (1.29). Corre en un hilo de fondo. */
class WatchService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WatchLink.PATH_SYNC -> runCatching { WatchLink.pushAllNow(applicationContext) }
            WatchLink.PATH_PRINTED -> {
                val order = WatchPrinter.Order.fromMessage(event.sourceNodeId, event.path, event.data) ?: return
                val printed = runCatching {
                    org.json.JSONObject(String(event.data, Charsets.UTF_8)).optInt("impresas", 0)
                }.getOrDefault(0)
                WatchPrinter.recordFromWatch(applicationContext, order, printed)
            }
            WatchLink.PATH_SAVE -> {
                val order = WatchPrinter.Order.fromMessage(event.sourceNodeId, event.path, event.data) ?: return
                WatchPrinter.saveFields(applicationContext, order)
            }
            WatchLink.PATH_PRINT, WatchLink.PATH_REPEAT -> {
                val order = WatchPrinter.Order.fromMessage(event.sourceNodeId, event.path, event.data) ?: return
                WatchPrinter.handle(applicationContext, order)
            }
        }
    }
}
