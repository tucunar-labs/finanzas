// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val NOMBRE_SIN_CATEGORIA = "Sin categoría"
private const val ICONO_SIN_CATEGORIA = "❔"
private const val COLOR_SIN_CATEGORIA = 0xFF9E9E9E
private const val EPSILON_TOLERANCIA = 1e-9
private const val MESES_EN_ANIO = 12L

/** Patrón recurrente mensual detectado para un tipo y categoría con montos similares. */
data class MovimientoRecurrente(
    val tipo: Tipo,
    val categoriaId: String,
    val nombreCategoria: String,
    val iconoCategoria: String,
    val colorCategoria: Long,
    /** Monto mensual promedio estimado redondeado al entero más cercano. */
    val montoPromedio: Long,
    val montoMinimo: Long,
    val montoMaximo: Long,
    /** Día del mes promedio habitual de ocurrencia (1..31). */
    val diaEstimado: Int,
    /** Meses calendario distintos en los que apareció el patrón, en orden cronológico. */
    val meses: List<YearMonth>,
    /** Última fecha registrada perteneciente a este patrón. */
    val ultimaFecha: LocalDate,
    /** Próxima fecha estimada (mes siguiente al último, ajustada al largo de ese mes). */
    val proximaFechaEstimada: LocalDate,
    /** Movimientos que componen el patrón, ordenados por fecha ascendente e id. */
    val movimientos: List<Movimiento>,
) {
    /** Cantidad de meses distintos en los que se detectó el patrón. */
    val ocurrencias: Int get() = meses.size

    /** Indica si los meses observados son estrictamente consecutivos sin saltos. */
    val esConsecutivo: Boolean
        get() = meses.zipWithNext().all { (a, b) -> a.plusMonths(1) == b }
}

private val comparadorRecurrentes: Comparator<MovimientoRecurrente> =
    compareByDescending<MovimientoRecurrente> { it.montoPromedio }
        .thenByDescending { it.ocurrencias }
        .thenBy { it.nombreCategoria }
        .thenBy { it.categoriaId }
        .thenBy { it.diaEstimado }

/** Resultado consolidado de la detección de gastos e ingresos recurrentes mensuales. */
data class ResumenRecurrentes(
    /** Gastos recurrentes detectados, ordenados por monto promedio descendente. */
    val gastos: List<MovimientoRecurrente>,
    /** Ingresos recurrentes detectados, ordenados por monto promedio descendente. */
    val ingresos: List<MovimientoRecurrente>,
    /** Total mensual comprometido estimado en gastos recurrentes. */
    val totalGastoMensualComprometido: Long,
    /** Total mensual estimado en ingresos recurrentes. */
    val totalIngresoMensualEstimado: Long,
) {
    /** Todos los patrones detectados (gastos e ingresos), ordenados por monto promedio descendente. */
    val todos: List<MovimientoRecurrente>
        get() = (gastos + ingresos).sortedWith(comparadorRecurrentes)

    /** Flujo neto mensual recurrente estimado (ingresos recurrentes menos gastos comprometidos). */
    val balanceMensualRecurrente: Long
        get() = totalIngresoMensualEstimado - totalGastoMensualComprometido

    /** Proyección anual de gastos recurrentes comprometidos. */
    val gastoAnualComprometido: Long
        get() = totalGastoMensualComprometido * MESES_EN_ANIO

    /** Proyección anual de ingresos recurrentes estimados. */
    val ingresoAnualEstimado: Long
        get() = totalIngresoMensualEstimado * MESES_EN_ANIO
}

private class GrupoRecurrente(primero: Movimiento, primerMes: YearMonth) {
    val movimientos = mutableListOf(primero)
    val meses = mutableSetOf(primerMes)
    private var sumaMontos: Double = primero.monto.toDouble()
    private var sumaDias: Int = primero.fecha.dayOfMonth

    val promedio: Double get() = sumaMontos / movimientos.size
    val diaPromedio: Double get() = sumaDias.toDouble() / movimientos.size

    fun agregar(movimiento: Movimiento, mes: YearMonth) {
        movimientos.add(movimiento)
        meses.add(mes)
        sumaMontos += movimiento.monto.toDouble()
        sumaDias += movimiento.fecha.dayOfMonth
    }
}

/**
 * Detecta gastos e ingresos mensuales recurrentes agrupando movimientos por `(tipo, categoriaId)`
 * y formando grupos donde cada mes calendario aporta a lo sumo un movimiento cuyo monto está
 * dentro de `[toleranciaMonto]` respecto al promedio actual del grupo:
 * `abs(monto - promedio) / promedio <= toleranciaMonto`.
 *
 * Un grupo se considera recurrente cuando acumula al menos [minimoOcurrencias] meses distintos.
 * Los movimientos con `monto <= 0` se ignoran.
 *
 * Además de los patrones detectados, calcula el total mensual comprometido en gastos
 * recurrentes ([ResumenRecurrentes.totalGastoMensualComprometido]) y el ingreso mensual
 * recurrente estimado ([ResumenRecurrentes.totalIngresoMensualEstimado]).
 */
fun detectarRecurrentes(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    toleranciaMonto: Double = 0.10,
    minimoOcurrencias: Int = 2,
): ResumenRecurrentes {
    require(toleranciaMonto in 0.0..1.0) { "toleranciaMonto debe estar entre 0.0 y 1.0" }
    require(minimoOcurrencias >= 2) { "minimoOcurrencias debe ser al menos 2" }

    val catPorId = categorias.associateBy { it.id }
    val porTipoYCategoria = movimientos
        .filter { it.monto > 0L }
        .groupBy { it.tipo to it.categoriaId }

    val detectados = mutableListOf<MovimientoRecurrente>()

    for ((clave, lista) in porTipoYCategoria) {
        val (tipo, categoriaId) = clave
        val ordenados = lista.sortedWith(compareBy<Movimiento> { it.fecha }.thenBy { it.id })
        val grupos = mutableListOf<GrupoRecurrente>()

        for (mov in ordenados) {
            val mes = YearMonth.from(mov.fecha)
            val mejorGrupo = grupos
                .withIndex()
                .filter { (_, g) ->
                    mes !in g.meses && dentroDeTolerancia(mov.monto, g.promedio, toleranciaMonto)
                }
                .minWithOrNull(
                    compareBy<IndexedValue<GrupoRecurrente>> { (_, g) ->
                        abs(mov.monto.toDouble() - g.promedio)
                    }.thenBy { (_, g) ->
                        abs(mov.fecha.dayOfMonth.toDouble() - g.diaPromedio)
                    }.thenBy { it.index },
                )
                ?.value

            if (mejorGrupo != null) {
                mejorGrupo.agregar(mov, mes)
            } else {
                grupos.add(GrupoRecurrente(mov, mes))
            }
        }

        val cat = catPorId[categoriaId]
        val nombre = cat?.nombre ?: NOMBRE_SIN_CATEGORIA
        val icono = cat?.icono ?: ICONO_SIN_CATEGORIA
        val color = cat?.color ?: COLOR_SIN_CATEGORIA

        for (grupo in grupos) {
            if (grupo.meses.size < minimoOcurrencias) continue
            val movsOrdenados = grupo.movimientos.toList()
            val mesesOrdenados = grupo.meses.sorted()
            val montos = movsOrdenados.map { it.monto }
            val diaEstimado = grupo.diaPromedio.roundToInt().coerceIn(1, 31)
            val ultimaFecha = movsOrdenados.last().fecha
            val siguienteMes = mesesOrdenados.last().plusMonths(1)
            val proximaFecha = siguienteMes.atDay(diaEstimado.coerceAtMost(siguienteMes.lengthOfMonth()))

            detectados.add(
                MovimientoRecurrente(
                    tipo = tipo,
                    categoriaId = categoriaId,
                    nombreCategoria = nombre,
                    iconoCategoria = icono,
                    colorCategoria = color,
                    montoPromedio = grupo.promedio.roundToLong(),
                    montoMinimo = montos.min(),
                    montoMaximo = montos.max(),
                    diaEstimado = diaEstimado,
                    meses = mesesOrdenados,
                    ultimaFecha = ultimaFecha,
                    proximaFechaEstimada = proximaFecha,
                    movimientos = movsOrdenados,
                ),
            )
        }
    }

    val gastos = detectados
        .filter { it.tipo == Tipo.GASTO }
        .sortedWith(comparadorRecurrentes)
    val ingresos = detectados
        .filter { it.tipo == Tipo.INGRESO }
        .sortedWith(comparadorRecurrentes)

    return ResumenRecurrentes(
        gastos = gastos,
        ingresos = ingresos,
        totalGastoMensualComprometido = gastos.sumOf { it.montoPromedio },
        totalIngresoMensualEstimado = ingresos.sumOf { it.montoPromedio },
    )
}

private fun dentroDeTolerancia(monto: Long, referencia: Double, tolerancia: Double): Boolean {
    if (referencia <= 0.0) return false
    return abs(monto.toDouble() - referencia) / referencia <= tolerancia + EPSILON_TOLERANCIA
}
