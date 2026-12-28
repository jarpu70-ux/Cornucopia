package mx.jorge.cornucopia.reloj

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Recibe el Catálogo y la última etiqueta cuando el teléfono los cambia (hilo de fondo). */
class DatosService : WearableListenerService() {

    override fun onDataChanged(events: DataEventBuffer) {
        val cambios = ArrayList<Pair<String, DataMap>>()
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val path = event.dataItem.uri.path ?: continue
            cambios.add(path to DataMapItem.fromDataItem(event.dataItem).dataMap)
        }
        for ((path, map) in cambios) runCatching { Datos.procesar(applicationContext, path, map) }
    }

    /** 1.1: el teléfono confirmó (o rechazó) un cambio de campos hecho en el reloj. */
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != Enlace.PATH_STATUS) return
        val estado = Enlace.Estado.parse(event.data) ?: return
        Datos.estadoGuardado(applicationContext, estado)
    }
}
