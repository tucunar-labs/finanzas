// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import java.time.Month
import java.time.YearMonth

private const val NOMBRE_SIN_CATEGORIA = "Sin categoría"
private const val ICONO_SIN_CATEGORIA = "❔"
private const val COLOR_SIN_CATEGORIA = 0xFF9E9E9E
private const val MESES_EN_ANIO = 12

/** Métricas agregadas para un mes calendario dentro de un resumen anual. */
data class ResumenMensualAnual(
    val mes: YearMonth,
    val ingresos: Long,
    val gastos: Long,
    val cantidadMovimientos: Int,
) {
    val balance: Long get() = ingresos - gastos

    /**
     * Tasa de ahorro del mes como porcentaje (p. ej. 25.0 = 25%).
     * Null si no hubo ingresos positivos en el mes.
     */
    val tasaAhorro: Double? get() = calcularTasaAhorro(ingresos, gastos)

    val tieneMovimientos: Boolean get() = cantidadMovimientos > 0
}

/** Desglose anual acumulado para una categoría de gasto o ingreso. */
data class CategoriaAnual(
    val id: String,
    val nombre: String,
    val icono: String,
    val color: Long,
    val monto: Long,
    /** Participación respecto al total anual del mismo tipo de movimiento (0f..1f). */
    val fraccion: Float,
    val cantidadMovimientos: Int,
) {
    val promedioMensual: Double get() = monto.toDouble() / MESES_EN_ANIO
}

/** Resumen financiero consolidado para un año calendario completo (enero a diciembre). */
data class ResumenAnual(
    val anio: Int,
    /** Serie fija de 12 meses ordenada de enero a diciembre de [anio]. */
    val meses: List<ResumenMensualAnual>,
    val totalIngresos: Long,
    val totalGastos: Long,
    val cantidadMovimientos: Int,
    val mesesConMovimientos: Int,
    /** Mes activo con mayor balance neto (en empate gana el primero del año); null si no hubo movimientos. */
    val mejorMesBalance: ResumenMensualAnual?,
    /** Mes activo con menor balance neto (en empate gana el primero del año); null si no hubo movimientos. */
    val peorMesBalance: ResumenMensualAnual?,
    /** Categorías de gasto del año ordenadas por monto descendente. */
    val gastoPorCategoria: List<CategoriaAnual>,
    /** Categorías de ingreso del año ordenadas por monto descendente. */
    val ingresoPorCategoria: List<CategoriaAnual>,
) {
    val balanceTotal: Long get() = totalIngresos - totalGastos

    /**
     * Tasa de ahorro anual como porcentaje: `(totalIngresos - totalGastos) * 100.0 / totalIngresos`.
     * Null si `totalIngresos <= 0`.
     */
    val tasaAhorro: Double? get() = calcularTasaAhorro(totalIngresos, totalGastos)

    val promedioMensualIngresos: Double get() = totalIngresos.toDouble() / MESES_EN_ANIO
    val promedioMensualGastos: Double get() = totalGastos.toDouble() / MESES_EN_ANIO
    val promedioMensualBalance: Double get() = balanceTotal.toDouble() / MESES_EN_ANIO

    val promedioIngresosMesActivo: Double
        get() = if (mesesConMovimientos == 0) 0.0 else totalIngresos.toDouble() / mesesConMovimientos

    val promedioGastosMesActivo: Double
        get() = if (mesesConMovimientos == 0) 0.0 else totalGastos.toDouble() / mesesConMovimientos

    val promedioBalanceMesActivo: Double
        get() = if (mesesConMovimientos == 0) 0.0 else balanceTotal.toDouble() / mesesConMovimientos
}

/**
 * Consolida los movimientos del año calendario [anio] en 12 buckets mensuales (enero..diciembre),
 * totales anuales, tasa de ahorro, mejor y peor mes por balance neto, y desglose anual por
 * categoría con su participación sobre el total del tipo correspondiente.
 *
 * Solo los meses con movimientos compiten por [ResumenAnual.mejorMesBalance] y
 * [ResumenAnual.peorMesBalance]. Los movimientos de otros años se ignoran.
 */
fun calcularResumenAnual(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    anio: Int,
): ResumenAnual {
    require(anio in 1..9999) { "anio debe estar entre 1 y 9999" }

    val catPorId = categorias.associateBy { it.id }
    val delAnio = movimientos.filter { it.fecha.year == anio }
    val porMes = delAnio.groupBy { YearMonth.from(it.fecha) }

    val meses = Month.entries.map { month ->
        val ym = YearMonth.of(anio, month)
        val movsMes = porMes[ym].orEmpty()
        var ingresos = 0L
        var gastos = 0L
        for (mov in movsMes) {
            when (mov.tipo) {
                Tipo.INGRESO -> ingresos += mov.monto
                Tipo.GASTO -> gastos += mov.monto
            }
        }
        ResumenMensualAnual(
            mes = ym,
            ingresos = ingresos,
            gastos = gastos,
            cantidadMovimientos = movsMes.size,
        )
    }

    val totalIngresos = meses.sumOf { it.ingresos }
    val totalGastos = meses.sumOf { it.gastos }
    val mesesActivos = meses.filter { it.tieneMovimientos }

    val mejorMes = mesesActivos.minWithOrNull(
        compareByDescending<ResumenMensualAnual> { it.balance }.thenBy { it.mes },
    )
    val peorMes = mesesActivos.minWithOrNull(
        compareBy<ResumenMensualAnual> { it.balance }.thenBy { it.mes },
    )

    fun desglosePorCategoria(tipo: Tipo, totalTipo: Long): List<CategoriaAnual> =
        delAnio
            .filter { it.tipo == tipo }
            .groupBy { it.categoriaId }
            .mapNotNull { (id, lista) ->
                val monto = lista.sumOf { it.monto }
                if (monto <= 0L) return@mapNotNull null
                val cat = catPorId[id]
                CategoriaAnual(
                    id = id,
                    nombre = cat?.nombre ?: NOMBRE_SIN_CATEGORIA,
                    icono = cat?.icono ?: ICONO_SIN_CATEGORIA,
                    color = cat?.color ?: COLOR_SIN_CATEGORIA,
                    monto = monto,
                    fraccion = if (totalTipo == 0L) 0f else monto.toFloat() / totalTipo,
                    cantidadMovimientos = lista.size,
                )
            }
            .sortedWith(
                compareByDescending<CategoriaAnual> { it.monto }
                    .thenBy { it.nombre }
                    .thenBy { it.id },
            )

    return ResumenAnual(
        anio = anio,
        meses = meses,
        totalIngresos = totalIngresos,
        totalGastos = totalGastos,
        cantidadMovimientos = delAnio.size,
        mesesConMovimientos = mesesActivos.size,
        mejorMesBalance = mejorMes,
        peorMesBalance = peorMes,
        gastoPorCategoria = desglosePorCategoria(Tipo.GASTO, totalGastos),
        ingresoPorCategoria = desglosePorCategoria(Tipo.INGRESO, totalIngresos),
    )
}
