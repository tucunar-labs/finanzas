package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Persona
import cl.nuxapower.finanzas.data.model.Tipo
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

private const val BOM_UTF8 = "\uFEFF"
private const val SEPARADOR_CSV = ';'
private val ENCABEZADO_CSV = listOf("fecha", "tipo", "monto", "categoria", "persona", "nota", "creado_por")

/**
 * Fila parseada desde el CSV exportado por [generarCsv].
 * Los campos de texto conservan el valor tal como estaba antes de escapar (incluyendo comillas, ";" y saltos de línea).
 */
data class FilaCsvMovimiento(
    /** Número de línea inicial en el archivo (1-based; el encabezado suele ser la línea 1). */
    val linea: Int,
    val fecha: LocalDate,
    val tipo: Tipo,
    /** Monto entero positivo en CLP. */
    val monto: Long,
    val categoria: String,
    val persona: String,
    val nota: String,
    val creadoPor: String,
)

data class ErrorCsv(
    /** Número de línea inicial donde ocurre el error (1-based). */
    val linea: Int,
    val mensaje: String,
)

data class ResultadoImportacionCsv(
    val filas: List<FilaCsvMovimiento>,
    val errores: List<ErrorCsv>,
) {
    val valido: Boolean get() = errores.isEmpty()
}

/**
 * CSV separado por ";" (Excel en español lo abre en columnas directamente) con BOM UTF-8
 * para que los acentos se vean bien. Montos enteros sin separador de miles.
 */
fun generarCsv(movimientos: List<Movimiento>, categorias: List<Categoria>, personas: List<Persona>): String {
    val cat = categorias.associateBy { it.id }
    val per = personas.associateBy { it.id }
    return buildString {
        append(BOM_UTF8)
        append(ENCABEZADO_CSV.joinToString(SEPARADOR_CSV.toString()))
        append("\r\n")
        movimientos.sortedWith(compareBy<Movimiento> { it.fecha }.thenBy { it.creadoEn }).forEach { m ->
            val campos = listOf(
                m.fecha.toString(),
                if (m.tipo == Tipo.GASTO) "Gasto" else "Ingreso",
                m.monto.toString(),
                cat[m.categoriaId]?.nombre.orEmpty(),
                per[m.personaId]?.nombre.orEmpty(),
                m.nota,
                per[m.creadoPor]?.nombre.orEmpty(),
            )
            append(campos.joinToString(SEPARADOR_CSV.toString()) { escapar(it) })
            append("\r\n")
        }
    }
}

/**
 * Parsea el formato CSV exportado por [generarCsv] (separado por ";", BOM UTF-8 opcional).
 * Soporta campos entre comillas con ";", comillas escapadas ("") y saltos de línea internos,
 * valida encabezado, fechas ISO (YYYY-MM-DD), tipo y montos enteros positivos, y reporta
 * errores por línea sin detener el parseo de las filas siguientes válidas.
 */
fun parsearCsvMovimientos(contenido: String): ResultadoImportacionCsv {
    val sinBom = contenido.removePrefix(BOM_UTF8)
    val registros = tokenizarCsv(sinBom)
    if (registros.isEmpty()) {
        return ResultadoImportacionCsv(
            filas = emptyList(),
            errores = listOf(ErrorCsv(1, "El archivo CSV está vacío")),
        )
    }

    val primero = registros.first()
    if (primero.error != null) {
        return ResultadoImportacionCsv(
            filas = emptyList(),
            errores = listOf(ErrorCsv(primero.linea, primero.error)),
        )
    }

    val encabezadoNormalizado = primero.campos.map { it.trim().lowercase(Locale.ROOT) }
    if (encabezadoNormalizado != ENCABEZADO_CSV) {
        val esperado = ENCABEZADO_CSV.joinToString(SEPARADOR_CSV.toString())
        val recibido = primero.campos.joinToString(SEPARADOR_CSV.toString())
        val pista = if (primero.campos.size == 1 && primero.campos[0].contains(',')) {
            " (¿el archivo usa ',' en vez de ';'?)"
        } else {
            ""
        }
        return ResultadoImportacionCsv(
            filas = emptyList(),
            errores = listOf(ErrorCsv(primero.linea, "Encabezado inválido: se esperaba '$esperado' y se recibió '$recibido'$pista")),
        )
    }

    val filas = mutableListOf<FilaCsvMovimiento>()
    val errores = mutableListOf<ErrorCsv>()

    for (reg in registros.drop(1)) {
        if (reg.error != null) {
            errores.add(ErrorCsv(reg.linea, reg.error))
            continue
        }
        if (reg.campos.size != ENCABEZADO_CSV.size) {
            errores.add(ErrorCsv(reg.linea, "Se esperaban ${ENCABEZADO_CSV.size} columnas y se encontraron ${reg.campos.size}"))
            continue
        }

        val erroresFila = mutableListOf<ErrorCsv>()

        val fechaTexto = reg.campos[0].trim()
        val fecha: LocalDate? = if (fechaTexto.isEmpty()) {
            erroresFila.add(ErrorCsv(reg.linea, "Fecha vacía"))
            null
        } else {
            try {
                LocalDate.parse(fechaTexto)
            } catch (_: DateTimeParseException) {
                erroresFila.add(ErrorCsv(reg.linea, "Fecha inválida: '$fechaTexto' (se espera YYYY-MM-DD)"))
                null
            }
        }

        val tipoTexto = reg.campos[1].trim()
        val tipo: Tipo? = when (tipoTexto.lowercase(Locale.ROOT)) {
            "gasto" -> Tipo.GASTO
            "ingreso" -> Tipo.INGRESO
            else -> {
                erroresFila.add(ErrorCsv(reg.linea, "Tipo inválido: '$tipoTexto' (se espera 'Gasto' o 'Ingreso')"))
                null
            }
        }

        val montoTexto = reg.campos[2].trim()
        val monto: Long? = if (montoTexto.isEmpty()) {
            erroresFila.add(ErrorCsv(reg.linea, "Monto vacío"))
            null
        } else {
            val parsed = montoTexto.toLongOrNull()
            when {
                parsed == null || montoTexto.startsWith('+') -> {
                    erroresFila.add(ErrorCsv(reg.linea, "Monto inválido: '$montoTexto' (se espera un entero positivo sin separadores)"))
                    null
                }
                parsed <= 0L -> {
                    erroresFila.add(ErrorCsv(reg.linea, "Monto debe ser mayor que 0: '$montoTexto'"))
                    null
                }
                else -> parsed
            }
        }

        if (erroresFila.isNotEmpty() || fecha == null || tipo == null || monto == null) {
            errores.addAll(erroresFila)
        } else {
            filas.add(
                FilaCsvMovimiento(
                    linea = reg.linea,
                    fecha = fecha,
                    tipo = tipo,
                    monto = monto,
                    categoria = reg.campos[3],
                    persona = reg.campos[4],
                    nota = reg.campos[5],
                    creadoPor = reg.campos[6],
                ),
            )
        }
    }

    return ResultadoImportacionCsv(filas = filas, errores = errores)
}

private data class RegistroCrudo(
    val linea: Int,
    val campos: List<String> = emptyList(),
    val error: String? = null,
)

private fun tokenizarCsv(texto: String): List<RegistroCrudo> {
    val registros = mutableListOf<RegistroCrudo>()
    val n = texto.length
    var i = 0
    var linea = 1

    fun avanzarFinDeLinea() {
        while (i < n && texto[i] != '\n' && texto[i] != '\r') {
            i++
        }
        if (i < n) {
            i += if (texto[i] == '\r' && i + 1 < n && texto[i + 1] == '\n') 2 else 1
            linea++
        }
    }

    while (i < n) {
        val lineaInicio = linea
        val campos = mutableListOf<String>()
        var huboComillas = false
        var errorRegistro: String? = null

        while (true) {
            if (i < n && texto[i] == '"') {
                huboComillas = true
                i++ // consumir comilla de apertura
                val valor = StringBuilder()
                var cerrada = false
                while (i < n) {
                    val c = texto[i]
                    when {
                        c == '"' -> {
                            if (i + 1 < n && texto[i + 1] == '"') {
                                valor.append('"')
                                i += 2
                            } else {
                                i++ // consumir comilla de cierre
                                cerrada = true
                                break
                            }
                        }
                        c == '\r' -> {
                            if (i + 1 < n && texto[i + 1] == '\n') {
                                valor.append("\r\n")
                                i += 2
                            } else {
                                valor.append('\r')
                                i++
                            }
                            linea++
                        }
                        c == '\n' -> {
                            valor.append('\n')
                            i++
                            linea++
                        }
                        else -> {
                            valor.append(c)
                            i++
                        }
                    }
                }
                if (!cerrada) {
                    errorRegistro = "Comilla sin cerrar"
                    break
                }
                campos.add(valor.toString())
                if (i >= n) {
                    break
                }
                when (texto[i]) {
                    SEPARADOR_CSV -> {
                        i++
                        if (i == n) {
                            campos.add("")
                            break
                        }
                    }
                    '\r' -> {
                        i += if (i + 1 < n && texto[i + 1] == '\n') 2 else 1
                        linea++
                        break
                    }
                    '\n' -> {
                        i++
                        linea++
                        break
                    }
                    else -> {
                        errorRegistro = "Carácter inesperado después de comilla de cierre: '${texto[i]}'"
                        avanzarFinDeLinea()
                        break
                    }
                }
            } else {
                val valor = StringBuilder()
                var finRegistro = false
                while (i < n) {
                    val c = texto[i]
                    when (c) {
                        SEPARADOR_CSV -> {
                            i++
                            break
                        }
                        '\r' -> {
                            i += if (i + 1 < n && texto[i + 1] == '\n') 2 else 1
                            linea++
                            finRegistro = true
                            break
                        }
                        '\n' -> {
                            i++
                            linea++
                            finRegistro = true
                            break
                        }
                        '"' -> {
                            errorRegistro = "Comilla inesperada en campo sin comillas"
                            avanzarFinDeLinea()
                            finRegistro = true
                            break
                        }
                        else -> {
                            valor.append(c)
                            i++
                        }
                    }
                }
                if (errorRegistro != null) {
                    break
                }
                campos.add(valor.toString())
                if (finRegistro) {
                    break
                }
                if (i == n) {
                    if (texto[n - 1] == SEPARADOR_CSV) {
                        campos.add("")
                    }
                    break
                }
            }
        }

        if (errorRegistro != null) {
            registros.add(RegistroCrudo(lineaInicio, error = errorRegistro))
        } else if (campos.size != 1 || campos[0].isNotBlank() || huboComillas) {
            registros.add(RegistroCrudo(lineaInicio, campos = campos))
        }
    }

    return registros
}

private fun escapar(v: String): String =
    if (v.any { it == SEPARADOR_CSV || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
