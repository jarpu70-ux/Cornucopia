package mx.jorge.cornucopia
// Copia de app/src/test (misma impresora simulada) para las pruebas de impresión directa del reloj.

import com.muse.niimbot.NiimbotException
import com.muse.niimbot.NiimbotPacket
import com.muse.niimbot.NiimbotTransport
import com.muse.niimbot.Opcodes
import com.muse.niimbot.PacketBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.Collections

/**
 * Impresora NIIMBOT simulada: habla el mismo protocolo que la real (GetInfo, RFID,
 * densidad, PrintStart, SetPageSize, filas 0x83/0x84/0x85, PageEnd, estado, PrintEnd)
 * y reconstruye cada página impresa punto por punto.
 */
class FakeNiimbot(
    val modelId: Int,
    var battery: Int = 3,
    var rollBarcode: String? = "092323003",
    var rollTotal: Int = 150,
    var rollUsed: Int = 10,
) : NiimbotTransport {
    override val name = "FAKE-$modelId"

    @Volatile var connected = false
    /** false = apagada o fuera de alcance: no responde nada. */
    @Volatile var alive = true
    /** Página (1, 2, …) cuyo PageEnd devuelve error (tapa abierta, sin papel). */
    @Volatile var errorOnPage = -1
    /** Deja de responder justo después de terminar esta cantidad de páginas (antes de PrintEnd). */
    @Volatile var dieAfterPages = -1
    /** Deja de responder después de cerrar esta cantidad de trabajos completos (PrintEnd). */
    @Volatile var dieAfterJobs = -1
    private var jobsEnded = 0

    val pages: MutableList<Array<BooleanArray>> = Collections.synchronizedList(ArrayList())
    val pageDensities: MutableList<Int> = Collections.synchronizedList(ArrayList())
    val protocolErrors: MutableList<String> = Collections.synchronizedList(ArrayList())
    val commands: MutableList<String> = Collections.synchronizedList(ArrayList())

    private val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 8192)
    override val inbound: Flow<ByteArray> = incoming
    private val buffer = PacketBuffer()
    private val outbox = Channel<ByteArray>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var density = 0
    private var pagesPrinted = 0
    private var current: Array<BooleanArray>? = null

    init {
        // Un solo emisor, en orden, con la latencia mínima de un enlace real.
        scope.launch {
            for (bytes in outbox) {
                delay(1)
                incoming.subscriptionCount.first { it > 0 }
                // Fragmentado como en RFCOMM: el driver debe reensamblar.
                val cut = bytes.size / 2
                incoming.emit(bytes.copyOfRange(0, cut))
                incoming.emit(bytes.copyOfRange(cut, bytes.size))
            }
        }
    }

    override val isConnected: Boolean get() = connected

    override suspend fun connect() {
        if (!alive) throw NiimbotException("No NIIMBOT printer could be reached")
        connected = true
    }

    override suspend fun write(bytes: ByteArray) {
        if (!connected) throw IOException("socket closed")
        buffer.append(bytes)
        for (p in buffer.drain()) handle(p)
    }

    override fun close() {
        connected = false
    }

    private fun reply(type: Int, data: ByteArray) {
        if (!alive) return
        outbox.trySend(NiimbotPacket(type, data).toBytes())
    }

    private fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun be16(d: ByteArray, i: Int) = ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)

    @Synchronized
    private fun handle(p: NiimbotPacket) {
        if (!alive) return
        if (p.type != Opcodes.ROW_BITMAP && p.type != Opcodes.ROW_EMPTY && p.type != Opcodes.ROW_INDEXED)
            commands.add(Opcodes.name(p.type))
        val d = p.data
        when (p.type) {
            Opcodes.GET_INFO -> {
                val key = d[0].toInt()
                val data = when (key) {
                    Opcodes.Info.DEVICE_TYPE -> u16(modelId)
                    Opcodes.Info.SOFT_VERSION, Opcodes.Info.HARD_VERSION -> byteArrayOf(1, 0)
                    Opcodes.Info.BATTERY -> byteArrayOf(battery.toByte())
                    Opcodes.Info.DEVICE_SERIAL -> "FAKE0001".toByteArray()
                    else -> byteArrayOf(0)
                }
                reply(Opcodes.GET_INFO + key, data)
            }
            Opcodes.GET_RFID -> {
                val code = rollBarcode
                if (code == null) reply(Opcodes.R_GET_RFID, byteArrayOf(0)) else {
                    val serial = "SN123".toByteArray()
                    val out = ArrayList<Byte>()
                    repeat(8) { out.add((it + 1).toByte()) }
                    out.add(code.length.toByte()); code.toByteArray().forEach { out.add(it) }
                    out.add(serial.size.toByte()); serial.forEach { out.add(it) }
                    u16(rollTotal).forEach { out.add(it) }
                    u16(rollUsed).forEach { out.add(it) }
                    out.add(1)
                    reply(Opcodes.R_GET_RFID, out.toByteArray())
                }
            }
            Opcodes.SET_LABEL_TYPE -> reply(Opcodes.R_SET_LABEL, byteArrayOf(1))
            Opcodes.SET_DENSITY -> {
                density = d[0].toInt()
                if (density !in 1..5) protocolErrors.add("densidad fuera de rango: $density")
                reply(Opcodes.R_SET_DENSITY, byteArrayOf(1))
            }
            Opcodes.PRINT_START -> {
                pagesPrinted = 0
                reply(Opcodes.R_PRINT_START, byteArrayOf(1))
            }
            Opcodes.PRINT_STATUS -> reply(Opcodes.R_PRINT_STATUS,
                u16(pagesPrinted) + byteArrayOf(100, 100, 0, 0, 0, 0))
            Opcodes.SET_PAGE_SIZE -> {
                val rows = be16(d, 0); val cols = be16(d, 2)
                if (cols > 144) protocolErrors.add("página más ancha que el cabezal: $cols")
                current = Array(rows) { BooleanArray(cols) }
                reply(Opcodes.R_SET_PAGE_SIZE, byteArrayOf(1))
            }
            Opcodes.ROW_EMPTY -> { /* ya está en blanco */ }
            Opcodes.ROW_BITMAP -> {
                val page = current ?: run { protocolErrors.add("fila antes de SetPageSize"); return }
                val idx = be16(d, 0); val repeat = d[5].toInt() and 0xFF
                val cols = page[0].size
                val packed = d.copyOfRange(6, d.size)
                if (packed.size != (cols + 7) / 8) protocolErrors.add("fila $idx de ${packed.size} bytes")
                var bits = 0
                for (r in idx until idx + repeat) {
                    if (r >= page.size) { protocolErrors.add("fila $r fuera de la página"); break }
                    for (x in 0 until cols) {
                        val on = (packed[x / 8].toInt() shr (7 - x % 8)) and 1 == 1
                        page[r][x] = on
                        if (r == idx && on) bits++
                    }
                }
                val counted = (d[2].toInt() and 0xFF) + (d[3].toInt() and 0xFF) + (d[4].toInt() and 0xFF)
                if (counted != bits) protocolErrors.add("popcount de la fila $idx: $counted ≠ $bits")
            }
            Opcodes.ROW_INDEXED -> {
                val page = current ?: return
                val idx = be16(d, 0); val repeat = d[5].toInt() and 0xFF
                var i = 6
                val xs = ArrayList<Int>()
                while (i + 1 < d.size) { xs.add(be16(d, i)); i += 2 }
                for (r in idx until idx + repeat) for (x in xs) {
                    if (r < page.size && x < page[0].size) page[r][x] = true
                    else protocolErrors.add("punto ($r,$x) fuera de la página")
                }
            }
            Opcodes.PAGE_END -> {
                val number = pages.size + 1
                if (number == errorOnPage) {
                    reply(Opcodes.R_ERROR, byteArrayOf(1))
                    return
                }
                current?.let { pages.add(it); pageDensities.add(density) }
                current = null
                pagesPrinted++
                rollUsed++
                reply(Opcodes.R_PAGE_END, byteArrayOf(1))
            }
            Opcodes.PRINT_END -> {
                if (dieAfterPages > 0 && pages.size >= dieAfterPages) {
                    // La etiqueta ya salió y se confirmó; se apaga antes de contestar PrintEnd.
                    alive = false
                    return
                }
                reply(Opcodes.R_PRINT_END, byteArrayOf(1))
                jobsEnded++
                if (dieAfterJobs > 0 && jobsEnded >= dieAfterJobs) scope.launch { delay(5); alive = false }
            }
            else -> { /* heartbeat, etc. */ }
        }
    }
}
