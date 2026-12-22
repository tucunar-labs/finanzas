// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToLong

/** Estado del ritmo de gasto respecto al presupuesto mensual. */
enum class EstadoRitmo {
    /** Dentro del presupuesto y con proyección de cierre menor o igual al tope. */
    OK,

    /** Aún dentro del presupuesto, pero al ritmo actual proyecta excederlo antes de fin de mes. */
    ATENCION,

    /** El gasto acumulado ya superó el presupuesto mensual. */
    EXCEDIDO,
}

/** Proyección y ritmo de gasto para una categoría con presupuesto definido. */
data class ProyeccionCategoria(
    val categoria: Categoria,
    val presupuesto: Long,
    val gastado: Long,
    /** Gasto promedio por día transcurrido (0.0 si aún no transcurren días del mes). */
    val gastoDiarioPromedio: Double,
    /** Gasto proyectado al cierre del mes según el ritmo diario actual. */
    val proyectadoFinMes: Long,
    /** Presupuesto restante dividido por los días que quedan del mes (0.0 si no quedan días o ya se agotó). */
    val presupuestoDiarioRestante: Double,
    /** Gasto diario uniforme objetivo para cerrar el mes exactamente en el presupuesto. */
    val presupuestoDiarioObjetivo: Double,
    /** Gasto lineal esperado hasta el día de corte. */
    val gastoEsperadoHastaHoy: Long,
    val estado: EstadoRitmo,
) {
    /** Monto restante respecto al presupuesto (negativo si ya se excedió). */
    val restante: Long get() = presupuesto - gastado

    /** Diferencia entre la proyección de cierre y el presupuesto (positivo = sobregiro proyectado). */
    val desvioProyectado: Long get() = proyectadoFinMes - presupuesto

    /** Diferencia entre lo gastado y lo esperado linealmente hasta hoy (positivo = adelantado al ritmo). */
    val diferenciaRitmo: Long get() = gastado - gastoEsperadoHastaHoy

    /** Fracción proyectada respecto al presupuesto (p. ej. 1.2 = 120% proyectado). */
    val fraccionProyectada: Double get() = if (presupuesto > 0L) proyectadoFinMes.toDouble() / presupuesto else 0.0

    /** Fracción actual gastada respecto al presupuesto. */
    val fraccionGastada: Double get() = if (presupuesto > 0L) gastado.toDouble() / presupuesto else 0.0
}

/** Consolidado mensual del ritmo de gasto y proyección de cierre para categorías presupuestadas. */
data class ResumenProyeccionPresupuesto(
    val mes: YearMonth,
    /** Mes del que provienen los montos presupuestados (null si no existe presupuesto vigente). */
    val origen: YearMonth?,
    /** Días transcurridos considerados para el cálculo (0 en meses futuros, [diasDelMes] en pasados). */
    val diasTranscurridos: Int,
    /** Días que restan en el mes después de [diasTranscurridos]. */
    val diasRestantes: Int,
    val diasDelMes: Int,
    /** Proyecciones por categoría presupuestada, en el mismo orden que [EstadoPresupuesto.conPresupuesto]. */
    val categorias: List<ProyeccionCategoria>,
    val totalPresupuesto: Long,
    val totalGastado: Long,
    val totalGastoDiarioPromedio: Double,
    val totalProyectadoFinMes: Long,
    val totalPresupuestoDiarioRestante: Double,
    val totalPresupuestoDiarioObjetivo: Double,
    val totalGastoEsperadoHastaHoy: Long,
    val estadoGlobal: EstadoRitmo,
) {
    val totalRestante: Long get() = totalPresupuesto - totalGastado
    val totalDesvioProyectado: Long get() = totalProyectadoFinMes - totalPresupuesto
    val fraccionTiempo: Double get() = if (diasDelMes > 0) diasTranscurridos.toDouble() / diasDelMes else 0.0
    val fraccionProyectadaGlobal: Double
        get() = if (totalPresupuesto > 0L) totalProyectadoFinMes.toDouble() / totalPresupuesto else 0.0
    val cantidadOk: Int get() = categorias.count { it.estado == EstadoRitmo.OK }
    val cantidadAtencion: Int get() = categorias.count { it.estado == EstadoRitmo.ATENCION }
    val cantidadExcedidas: Int get() = categorias.count { it.estado == EstadoRitmo.EXCEDIDO }
}

/**
 * Clasifica el estado del ritmo de gasto comparando lo gastado y lo proyectado contra el presupuesto:
 * - [EstadoRitmo.EXCEDIDO] si `gastado > presupuesto`.
 * - [EstadoRitmo.ATENCION] si aún no se excede, pero `proyectadoFinMes > presupuesto`.
 * - [EstadoRitmo.OK] en caso contrario.
 */
fun clasificarRitmo(gastado: Long, proyectadoFinMes: Long, presupuesto: Long): EstadoRitmo = when {
    gastado > presupuesto -> EstadoRitmo.EXCEDIDO
    proyectadoFinMes > presupuesto -> EstadoRitmo.ATENCION
    else -> EstadoRitmo.OK
}

/**
 * Proyecta el gasto al cierre del mes para un [EstadoPresupuesto] ya calculado,
 * usando [hoy] para determinar los días transcurridos y restantes:
 * - Mes pasado (`estado.mes < hoy`): `diasTranscurridos = diasDelMes`, `diasRestantes = 0`.
 * - Mes en curso (`estado.mes == hoy`): `diasTranscurridos = hoy.dayOfMonth`, `diasRestantes = diasDelMes - hoy.dayOfMonth`.
 * - Mes futuro (`estado.mes > hoy`): `diasTranscurridos = 0`, `diasRestantes = diasDelMes`.
 *
 * Solo incluye categorías con presupuesto positivo ([EstadoPresupuesto.conPresupuesto]).
 */
fun proyectarPresupuesto(
    estado: EstadoPresupuesto,
    hoy: LocalDate = LocalDate.now(),
): ResumenProyeccionPresupuesto {
    val diasDelMes = estado.mes.lengthOfMonth()
    val mesActual = YearMonth.from(hoy)
    val diasTranscurridos = when {
        estado.mes < mesActual -> diasDelMes
        estado.mes > mesActual -> 0
        else -> hoy.dayOfMonth.coerceIn(1, diasDelMes)
    }
    val diasRestantes = diasDelMes - diasTranscurridos

    val proyecciones = estado.conPresupuesto.map { linea ->
        val gastoDiario = calcularGastoDiario(linea.gastado, diasTranscurridos)
        val proyectado = calcularProyeccionCierre(linea.gastado, diasTranscurridos, diasDelMes)
        val diarioRestante = calcularPresupuestoDiarioRestante(linea.restante, diasRestantes)
        val diarioObjetivo = linea.presupuesto.toDouble() / diasDelMes
        val esperado = calcularEsperadoHastaHoy(linea.presupuesto, diasTranscurridos, diasDelMes)
        ProyeccionCategoria(
            categoria = linea.categoria,
            presupuesto = linea.presupuesto,
            gastado = linea.gastado,
            gastoDiarioPromedio = gastoDiario,
            proyectadoFinMes = proyectado,
            presupuestoDiarioRestante = diarioRestante,
            presupuestoDiarioObjetivo = diarioObjetivo,
            gastoEsperadoHastaHoy = esperado,
            estado = clasificarRitmo(linea.gastado, proyectado, linea.presupuesto),
        )
    }

    val totalPresupuesto = estado.totalPresupuesto
    val totalGastado = estado.totalGastadoPresupuestado
    val totalProyectado = calcularProyeccionCierre(totalGastado, diasTranscurridos, diasDelMes)

    return ResumenProyeccionPresupuesto(
        mes = estado.mes,
        origen = estado.origen,
        diasTranscurridos = diasTranscurridos,
        diasRestantes = diasRestantes,
        diasDelMes = diasDelMes,
        categorias = proyecciones,
        totalPresupuesto = totalPresupuesto,
        totalGastado = totalGastado,
        totalGastoDiarioPromedio = calcularGastoDiario(totalGastado, diasTranscurridos),
        totalProyectadoFinMes = totalProyectado,
        totalPresupuestoDiarioRestante = calcularPresupuestoDiarioRestante(totalPresupuesto - totalGastado, diasRestantes),
        totalPresupuestoDiarioObjetivo = totalPresupuesto.toDouble() / diasDelMes,
        totalGastoEsperadoHastaHoy = calcularEsperadoHastaHoy(totalPresupuesto, diasTranscurridos, diasDelMes),
        estadoGlobal = clasificarRitmo(totalGastado, totalProyectado, totalPresupuesto),
    )
}

/**
 * Calcula el presupuesto vigente para [mes] y proyecta el ritmo y cierre mensual de cada categoría presupuestada.
 */
fun proyectarPresupuesto(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    porMes: Map<YearMonth, Map<String, Long>>,
    mes: YearMonth,
    hoy: LocalDate = LocalDate.now(),
): ResumenProyeccionPresupuesto = proyectarPresupuesto(
    estado = calcularPresupuesto(movimientos, categorias, porMes, mes),
    hoy = hoy,
)

private fun calcularGastoDiario(gastado: Long, diasTranscurridos: Int): Double =
    if (diasTranscurridos <= 0) 0.0 else gastado.toDouble() / diasTranscurridos

private fun calcularProyeccionCierre(gastado: Long, diasTranscurridos: Int, diasDelMes: Int): Long = when {
    diasTranscurridos <= 0 || diasTranscurridos >= diasDelMes -> gastado
    else -> (gastado.toDouble() * diasDelMes / diasTranscurridos).roundToLong()
}

private fun calcularPresupuestoDiarioRestante(restante: Long, diasRestantes: Int): Double =
    if (diasRestantes <= 0 || restante <= 0L) 0.0 else restante.toDouble() / diasRestantes

private fun calcularEsperadoHastaHoy(presupuesto: Long, diasTranscurridos: Int, diasDelMes: Int): Long = when {
    diasTranscurridos <= 0 -> 0L
    diasTranscurridos >= diasDelMes -> presupuesto
    else -> (presupuesto.toDouble() * diasTranscurridos / diasDelMes).roundToLong()
}
