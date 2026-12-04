package mx.jorge.cornucopia

import java.io.File

/** Junta los hallazgos de todas las pruebas en app/build/qa/qa-report.md. */
object QaReport {
    private val file = File("build/qa/qa-report.md")

    @Synchronized
    fun section(title: String, lines: List<String>) {
        file.parentFile?.mkdirs()
        val text = buildString {
            append("\n## ").append(title).append("\n\n")
            lines.forEach { append(it).append('\n') }
        }
        file.appendText(text)
        println(text)
    }
}
