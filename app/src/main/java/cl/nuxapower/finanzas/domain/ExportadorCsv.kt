// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Persona
import cl.nuxapower.finanzas.data.model.Tipo
import java.util.Locale

private const val EXPORT_BOM_UTF8 = "\uFEFF"
private const val CRLF = "\r\n"
private const val SEPARADOR_IMPORTADOR = ';'
private const val SEPARADOR_RFC4180 = ','

private val ENCABEZADO_MOVIMIENTOS_CSV = listOf(
    "fecha",
    "tipo",
    "monto",
    "categoria",
    "persona",
    "nota",
    "creado_por",
)

private val ENCABEZADO_TENDENCIAS_CSV = listOf(
    "mes",
    "ingresos",
    "gastos",
    "balance",
    "tasa_ahorro_pct",
    "delta_ingresos",
    "delta_gastos",
    "delta_balance",
    "delta_ingresos_pct",
    "delta_gastos_pct",
    "delta_tasa_ahorro_pp",
)

/** Formato de serialización para montos CLP al exportar CSV. */
enum class FormatoMontoCsv {
    /**
     * Entero CLP sin separador de miles (p. ej. `12500`, `0`, `-12500`).
     * Requerido para compatibilidad de ida y vuelta con [parsearCsvMovimientos].
     */
    ENTERO_SIN_SEPARADOR,

    /** Formato CLP legible con símbolo `$` y punto de miles (p. ej. `$12.500`, `$0`, `-$12.500`). */
    CLP_FORMATEADO,
}

/** Opciones de serialización RFC 4180 para [exportarMovimientosCsv] y exportadores relacionados. */
data class OpcionesExportacionCsv(
    val delimitador: Char = SEPARADOR_IMPORTADOR,
    val incluirBomUtf8: Boolean = true,
    val siempreEntreComillas: Boolean = false,
    val formatoMonto: FormatoMontoCsv = FormatoMontoCsv.ENTERO_SIN_SEPARADOR,
) {
    init {
        require(delimitador != '"' && delimitador != '\r' && delimitador != '\n') {
            "El delimitador CSV no puede ser comilla doble ni salto de línea"
        }
    }

    companion object {
        /**
         * Configuración por defecto compatible directamente con [parsearCsvMovimientos]
         * (`;`, BOM UTF-8, enteros sin separador de miles).
         */
        val COMPATIBLE_IMPORTADOR = OpcionesExportacionCsv(
            delimitador = SEPARADOR_IMPORTADOR,
            incluirBomUtf8 = true,
            siempreEntreComillas = false,
            formatoMonto = FormatoMontoCsv.ENTERO_SIN_SEPARADOR,
        )

        /** Configuración estándar RFC 4180 (`,`, sin BOM UTF-8, enteros sin separador de miles). */
        val RFC4180 = OpcionesExportacionCsv(
            delimitador = SEPARADOR_RFC4180,
            incluirBomUtf8 = false,
            siempreEntreComillas = false,
            formatoMonto = FormatoMontoCsv.ENTERO_SIN_SEPARADOR,
        )
    }
}

private val comparadorMovimientosExportCsv: Comparator<Movimiento> =
    compareBy<Movimiento> { it.fecha }
        .thenBy { it.creadoEn }
        .thenBy { it.id }
        .thenBy { it.tipo.ordinal }
        .thenBy { it.monto }
        .thenBy { it.categoriaId }
        .thenBy { it.personaId }
        .thenBy { it.nota }
        .thenBy { it.creadoPor }

private val comparadorFilasExportCsv: Comparator<FilaCsvMovimiento> =
    compareBy<FilaCsvMovimiento> { it.fecha }
        .thenBy { it.linea }
        .thenBy { it.tipo.ordinal }
        .thenBy { it.monto }
        .thenBy { it.categoria }
        .thenBy { it.persona }
        .thenBy { it.nota }
        .thenBy { it.creadoPor }

/**
 * Escapa un campo individual siguiendo RFC 4180.
 *
 * - Valores `null` se serializan como cadena vacía (`""` si [siempreEntreComillas] es `true`).
 * - Si el valor contiene [delimitador], `,`, `"`, `\r` o `\n`, o si [siempreEntreComillas] es
 *   `true`, el campo se envuelve en comillas dobles y cada `"` interno se duplica (`""`).
 */
fun escaparCampoCsv(
    valor: String?,
    delimitador: Char = SEPARADOR_RFC4180,
    siempreEntreComillas: Boolean = false,
): String {
    val texto = valor.orEmpty()
    val requiereComillas = siempreEntreComillas ||
        texto.any { it == delimitador || it == ',' || it == '"' || it == '\r' || it == '\n' }
    return if (requiereComillas) {
        "\"" + texto.replace("\"", "\"\"") + "\""
    } else {
        texto
    }
}

/**
 * Formatea un monto entero CLP con símbolo `$` y punto como separador de miles,
 * de forma pura, independiente del `Locale` del sistema y segura ante overflow en `Long.MIN_VALUE`.
 *
 * Ejemplos: `0L -> "$0"`, `12500L -> "$12.500"`, `-12500L -> "-$12.500"`.
 */
fun formatearClpCsv(monto: Long): String {
    val negativo = monto < 0L
    val digitos = if (negativo) monto.toString().substring(1) else monto.toString()
    val agrupado = buildString(digitos.length + digitos.length / 3) {
        val largo = digitos.length
        for (i in 0 until largo) {
            if (i > 0 && (largo - i) % 3 == 0) append('.')
            append(digitos[i])
        }
    }
    return if (negativo) "-$" + agrupado else "$" + agrupado
}

/** Serializa un monto CLP según el [formato] seleccionado. */
fun formatearMontoCsv(
    monto: Long,
    formato: FormatoMontoCsv = FormatoMontoCsv.ENTERO_SIN_SEPARADOR,
): String = when (formato) {
    FormatoMontoCsv.ENTERO_SIN_SEPARADOR -> monto.toString()
    FormatoMontoCsv.CLP_FORMATEADO -> formatearClpCsv(monto)
}

/**
 * Exporta una lista de [Movimiento] en formato CSV RFC 4180 con finales de línea CRLF y orden
 * determinista (`fecha`, `creadoEn`, `id`, y desempate por campos de contenido).
 *
 * Con [OpcionesExportacionCsv.COMPATIBLE_IMPORTADOR] (valor por defecto), la salida es
 * directamente compatible de ida y vuelta con [parsearCsvMovimientos] siempre que los montos sean
 * enteros positivos (> 0). Los montos cero o negativos se serializan fielmente sin lanzar errores.
 * Categorías o personas inexistentes se exportan como cadena vacía.
 */
fun exportarMovimientosCsv(
    movimientos: List<Movimiento>,
    categorias: List<Categoria> = emptyList(),
    personas: List<Persona> = emptyList(),
    opciones: OpcionesExportacionCsv = OpcionesExportacionCsv.COMPATIBLE_IMPORTADOR,
): String {
    val catPorId = categorias.associateBy { it.id }
    val perPorId = personas.associateBy { it.id }
    val filas = movimientos
        .sortedWith(comparadorMovimientosExportCsv)
        .map { m ->
            listOf(
                m.fecha.toString(),
                etiquetaTipo(m.tipo),
                formatearMontoCsv(m.monto, opciones.formatoMonto),
                catPorId[m.categoriaId]?.nombre,
                perPorId[m.personaId]?.nombre,
                m.nota,
                perPorId[m.creadoPor]?.nombre,
            )
        }
    return construirDocumentoCsv(ENCABEZADO_MOVIMIENTOS_CSV, filas, opciones)
}

/**
 * Exporta filas ya parseadas ([FilaCsvMovimiento]) en formato CSV RFC 4180 con el mismo esquema de
 * columnas que [exportarMovimientosCsv] y [parsearCsvMovimientos], en orden determinista.
 */
fun exportarFilasCsv(
    filas: List<FilaCsvMovimiento>,
    opciones: OpcionesExportacionCsv = OpcionesExportacionCsv.COMPATIBLE_IMPORTADOR,
): String {
    val registros = filas
        .sortedWith(comparadorFilasExportCsv)
        .map { f ->
            listOf(
                f.fecha.toString(),
                etiquetaTipo(f.tipo),
                formatearMontoCsv(f.monto, opciones.formatoMonto),
                f.categoria,
                f.persona,
                f.nota,
                f.creadoPor,
            )
        }
    return construirDocumentoCsv(ENCABEZADO_MOVIMIENTOS_CSV, registros, opciones)
}

/**
 * Exporta la serie mensual de un [AnalisisTendencias] en formato CSV RFC 4180 ordenada
 * cronológicamente por mes (`YYYY-MM`). Los campos opcionales o nulos (por ejemplo,
 * `tasaAhorro` cuando no hay ingresos o `deltaAnterior` en el primer mes sin base previa)
 * se exportan como cadena vacía.
 */
fun exportarTendenciasCsv(
    analisis: AnalisisTendencias,
    opciones: OpcionesExportacionCsv = OpcionesExportacionCsv.RFC4180,
): String {
    val filas = analisis.meses
        .sortedBy { it.mes }
        .map { t ->
            val delta = t.deltaAnterior
            listOf(
                t.mes.toString(),
                formatearMontoCsv(t.ingresos, opciones.formatoMonto),
                formatearMontoCsv(t.gastos, opciones.formatoMonto),
                formatearMontoCsv(t.balance, opciones.formatoMonto),
                formatearDecimalOpcional(t.tasaAhorro),
                delta?.let { formatearMontoCsv(it.ingresos, opciones.formatoMonto) },
                delta?.let { formatearMontoCsv(it.gastos, opciones.formatoMonto) },
                delta?.let { formatearMontoCsv(it.balance, opciones.formatoMonto) },
                delta?.ingresosPorcentaje?.toString(),
                delta?.gastosPorcentaje?.toString(),
                formatearDecimalOpcional(delta?.tasaAhorroPuntos),
            )
        }
    return construirDocumentoCsv(ENCABEZADO_TENDENCIAS_CSV, filas, opciones)
}

private fun etiquetaTipo(tipo: Tipo): String = when (tipo) {
    Tipo.GASTO -> "Gasto"
    Tipo.INGRESO -> "Ingreso"
}

private fun formatearDecimalOpcional(valor: Double?): String =
    valor?.let { String.format(Locale.ROOT, "%.2f", it) }.orEmpty()

private fun construirDocumentoCsv(
    encabezado: List<String>,
    filas: List<List<String?>>,
    opciones: OpcionesExportacionCsv,
): String {
    val sep = opciones.delimitador.toString()
    return buildString {
        if (opciones.incluirBomUtf8) {
            append(EXPORT_BOM_UTF8)
        }
        append(
            encabezado.joinToString(sep) {
                escaparCampoCsv(it, opciones.delimitador, opciones.siempreEntreComillas)
            },
        )
        append(CRLF)
        for (fila in filas) {
            append(
                fila.joinToString(sep) {
                    escaparCampoCsv(it, opciones.delimitador, opciones.siempreEntreComillas)
                },
            )
            append(CRLF)
        }
    }
}
