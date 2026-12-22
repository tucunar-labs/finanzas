// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import java.time.YearMonth
import java.time.temporal.ChronoUnit

private const val NOMBRE_SIN_CATEGORIA = "Sin categoría"
private const val ICONO_SIN_CATEGORIA = "❔"
private const val COLOR_SIN_CATEGORIA = 0xFF9E9E9E

/** Gasto agregado para una categoría en un mes o en la ventana analizada. */
data class CategoriaTendencia(
    val id: String,
    val nombre: String,
    val icono: String,
    val color: Long,
    val monto: Long,
    /** Fracción respecto al total de gastos del mes/período (0f..1f). */
    val fraccion: Float,
    /** Diferencia absoluta contra el mes anterior (null cuando no hay mes previo comparable). */
    val deltaMonto: Long? = null,
    /** Variación porcentual redondeada contra el mes anterior (null si el mes previo fue 0 o no existe). */
    val variacionPorcentual: Int? = null,
)

/** Cambio mes a mes respecto al mes calendario inmediatamente anterior. */
data class DeltaMensual(
    val ingresos: Long,
    val gastos: Long,
    val balance: Long,
    /** Variación porcentual de ingresos; null si el mes anterior tuvo ingresos 0. */
    val ingresosPorcentaje: Int?,
    /** Variación porcentual de gastos; null si el mes anterior tuvo gastos 0. */
    val gastosPorcentaje: Int?,
    /** Diferencia en puntos porcentuales de la tasa de ahorro (null si alguno de los meses no tuvo ingresos). */
    val tasaAhorroPuntos: Double?,
)

/** Métricas de flujo de caja y categorías principales para un mes específico. */
data class TendenciaMensual(
    val mes: YearMonth,
    val ingresos: Long,
    val gastos: Long,
    val topCategoriasGasto: List<CategoriaTendencia>,
    val deltaAnterior: DeltaMensual? = null,
) {
    val balance: Long get() = ingresos - gastos

    /**
     * Tasa de ahorro del mes como porcentaje (p. ej. 25.0 = 25%).
     * Null si no hubo ingresos positivos en el mes.
     */
    val tasaAhorro: Double? get() = calcularTasaAhorro(ingresos, gastos)
}

/** Resultado consolidado del análisis de tendencias mensuales en una ventana de meses. */
data class AnalisisTendencias(
    /** Serie mensual ordenada del mes más antiguo al más reciente. */
    val meses: List<TendenciaMensual>,
    /** Top N categorías de gasto acumuladas en toda la ventana. */
    val topCategoriasPeriodo: List<CategoriaTendencia>,
    val totalIngresos: Long,
    val totalGastos: Long,
) {
    val balanceTotal: Long get() = totalIngresos - totalGastos
    val tasaAhorroPeriodo: Double? get() = calcularTasaAhorro(totalIngresos, totalGastos)
    val promedioMensualIngresos: Double get() = if (meses.isEmpty()) 0.0 else totalIngresos.toDouble() / meses.size
    val promedioMensualGastos: Double get() = if (meses.isEmpty()) 0.0 else totalGastos.toDouble() / meses.size
    val promedioMensualBalance: Double get() = if (meses.isEmpty()) 0.0 else balanceTotal.toDouble() / meses.size
}

/**
 * Tasa de ahorro en porcentaje: `(ingresos - gastos) * 100.0 / ingresos`.
 * Retorna `null` cuando `ingresos <= 0`.
 */
fun calcularTasaAhorro(ingresos: Long, gastos: Long): Double? =
    if (ingresos <= 0L) null else (ingresos - gastos) * 100.0 / ingresos

/**
 * Analiza flujo de caja mensual, balance neto, tasa de ahorro, top [topN] categorías de gasto
 * y deltas mes a mes en una ventana contigua de [cantidadMeses] terminando en [hasta]
 * (ordenada del mes más antiguo al más reciente).
 *
 * Para el primer mes de la ventana, el delta solo se calcula si existen movimientos en el mes
 * inmediatamente anterior (`hasta.minusMonths(cantidadMeses.toLong())`). Para los demás meses
 * de la serie, siempre se compara contra el mes anterior de la propia ventana.
 */
fun analizarTendenciasMensuales(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    hasta: YearMonth,
    cantidadMeses: Int = 6,
    topN: Int = 5,
): AnalisisTendencias {
    require(cantidadMeses > 0) { "cantidadMeses debe ser mayor que 0" }
    require(topN >= 0) { "topN no puede ser negativo" }

    val catPorId = categorias.associateBy { it.id }
    val movsPorMes = movimientos.groupBy { YearMonth.from(it.fecha) }
    val ventana = (cantidadMeses - 1 downTo 0).map { hasta.minusMonths(it.toLong()) }
    val mesPrevioVentana = ventana.first().minusMonths(1)
    val mesesCalculados = listOf(mesPrevioVentana) + ventana

    val ingresosPorMes = mutableMapOf<YearMonth, Long>()
    val gastosPorMes = mutableMapOf<YearMonth, Long>()
    val gastosPorCategoriaMes = mutableMapOf<YearMonth, Map<String, Long>>()

    for (mes in mesesCalculados) {
        val delMes = movsPorMes[mes].orEmpty()
        ingresosPorMes[mes] = delMes.filter { it.tipo == Tipo.INGRESO }.sumOf { it.monto }
        val gastosMes = delMes.filter { it.tipo == Tipo.GASTO }
        gastosPorMes[mes] = gastosMes.sumOf { it.monto }
        gastosPorCategoriaMes[mes] = gastosMes
            .groupBy { it.categoriaId }
            .mapValues { (_, lista) -> lista.sumOf { it.monto } }
    }

    fun topCategorias(
        sumas: Map<String, Long>,
        totalGastos: Long,
        previas: Map<String, Long>?,
    ): List<CategoriaTendencia> {
        if (topN == 0 || sumas.isEmpty()) return emptyList()
        return sumas.entries
            .filter { it.value > 0L }
            .sortedWith(
                compareByDescending<Map.Entry<String, Long>> { it.value }
                    .thenBy { catPorId[it.key]?.nombre ?: NOMBRE_SIN_CATEGORIA }
                    .thenBy { it.key },
            )
            .take(topN)
            .map { (id, monto) ->
                val cat = catPorId[id]
                val montoPrevio = previas?.let { it[id] ?: 0L }
                CategoriaTendencia(
                    id = id,
                    nombre = cat?.nombre ?: NOMBRE_SIN_CATEGORIA,
                    icono = cat?.icono ?: ICONO_SIN_CATEGORIA,
                    color = cat?.color ?: COLOR_SIN_CATEGORIA,
                    monto = monto,
                    fraccion = if (totalGastos == 0L) 0f else monto.toFloat() / totalGastos,
                    deltaMonto = montoPrevio?.let { monto - it },
                    variacionPorcentual = montoPrevio?.let { variacion(monto, it) },
                )
            }
    }

    val serie = ventana.mapIndexed { indice, mes ->
        val ingresos = ingresosPorMes.getValue(mes)
        val gastos = gastosPorMes.getValue(mes)
        val mesPrevio = mes.minusMonths(1)
        val tieneMesPrevioComparable = indice > 0 || movsPorMes.containsKey(mesPrevio)

        val delta = if (tieneMesPrevioComparable) {
            val ingresosPrev = ingresosPorMes.getValue(mesPrevio)
            val gastosPrev = gastosPorMes.getValue(mesPrevio)
            val tasaActual = calcularTasaAhorro(ingresos, gastos)
            val tasaPrevia = calcularTasaAhorro(ingresosPrev, gastosPrev)
            DeltaMensual(
                ingresos = ingresos - ingresosPrev,
                gastos = gastos - gastosPrev,
                balance = (ingresos - gastos) - (ingresosPrev - gastosPrev),
                ingresosPorcentaje = variacion(ingresos, ingresosPrev),
                gastosPorcentaje = variacion(gastos, gastosPrev),
                tasaAhorroPuntos = if (tasaActual != null && tasaPrevia != null) tasaActual - tasaPrevia else null,
            )
        } else {
            null
        }

        val sumasActuales = gastosPorCategoriaMes.getValue(mes)
        val sumasPrevias = if (tieneMesPrevioComparable) gastosPorCategoriaMes.getValue(mesPrevio) else null

        TendenciaMensual(
            mes = mes,
            ingresos = ingresos,
            gastos = gastos,
            topCategoriasGasto = topCategorias(sumasActuales, gastos, sumasPrevias),
            deltaAnterior = delta,
        )
    }

    val totalIngresos = serie.sumOf { it.ingresos }
    val totalGastos = serie.sumOf { it.gastos }

    val gastosAcumulados = mutableMapOf<String, Long>()
    for (mes in ventana) {
        for ((id, monto) in gastosPorCategoriaMes.getValue(mes)) {
            gastosAcumulados[id] = (gastosAcumulados[id] ?: 0L) + monto
        }
    }

    return AnalisisTendencias(
        meses = serie,
        topCategoriasPeriodo = topCategorias(gastosAcumulados, totalGastos, previas = null),
        totalIngresos = totalIngresos,
        totalGastos = totalGastos,
    )
}

/**
 * Analiza todos los meses contiguos desde el movimiento más antiguo hasta el más reciente
 * en [movimientos]. Retorna un [AnalisisTendencias] vacío si no hay movimientos.
 */
fun analizarTendenciasMensuales(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    topN: Int = 5,
): AnalisisTendencias {
    require(topN >= 0) { "topN no puede ser negativo" }
    if (movimientos.isEmpty()) {
        return AnalisisTendencias(
            meses = emptyList(),
            topCategoriasPeriodo = emptyList(),
            totalIngresos = 0L,
            totalGastos = 0L,
        )
    }
    val mesesPresentes = movimientos.map { YearMonth.from(it.fecha) }
    val desde = mesesPresentes.min()
    val hasta = mesesPresentes.max()
    val cantidadMeses = ChronoUnit.MONTHS.between(desde, hasta).toInt() + 1
    return analizarTendenciasMensuales(
        movimientos = movimientos,
        categorias = categorias,
        hasta = hasta,
        cantidadMeses = cantidadMeses,
        topN = topN,
    )
}
