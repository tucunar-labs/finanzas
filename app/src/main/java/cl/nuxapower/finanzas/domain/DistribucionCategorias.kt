// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import java.math.BigDecimal
import java.math.MathContext
import java.time.YearMonth
import kotlin.math.abs

const val ID_CATEGORIA_OTROS = "__otros__"
const val NOMBRE_CATEGORIA_OTROS = "Otros"
const val UMBRAL_HHI_MODERADA = 1_500.0
const val UMBRAL_HHI_ALTA = 2_500.0

private const val NOMBRE_SIN_CATEGORIA = "Sin categoría"
private const val ICONO_SIN_CATEGORIA = "❔"
private const val COLOR_SIN_CATEGORIA = 0xFF9E9E9E
private const val ICONO_OTROS = "📦"
private const val COLOR_OTROS = 0xFF78909C
private const val EPSILON_PORCENTAJE = 1e-9

private val CIEN_BD: BigDecimal = BigDecimal.valueOf(100L)

/** Clasificación estándar de concentración del gasto según el índice Herfindahl–Hirschman (HHI). */
enum class NivelConcentracion {
    /** HHI < 1500: gasto diversificado entre múltiples categorías. */
    BAJA,

    /** 1500 <= HHI <= 2500: concentración moderada del gasto. */
    MODERADA,

    /** HHI > 2500: gasto altamente concentrado en pocas categorías. */
    ALTA,
}

/** Estado de una categoría al comparar su participación porcentual mes contra mes. */
enum class EstadoCambioCategoria {
    /** Solo registra gasto en el mes actual. */
    NUEVA,

    /** Solo registraba gasto en el mes anterior. */
    DESAPARECIDA,

    /** Presente en ambos meses con mayor participación porcentual en el mes actual. */
    AUMENTO_PARTICIPACION,

    /** Presente en ambos meses con menor participación porcentual en el mes actual. */
    DISMINUCION_PARTICIPACION,

    /** Presente en ambos meses sin variación significativa de participación porcentual. */
    SIN_CAMBIO,
}

/** Gasto agregado y participación porcentual para una categoría (o bloque agrupado `"Otros"`). */
data class ParticipacionCategoria(
    val id: String,
    val nombre: String,
    val icono: String,
    val color: Long,
    /** Total gastado en CLP (siempre >= 0, suma saturada ante overflow). */
    val monto: Long,
    /** Participación porcentual sobre el total de gastos (`0.0..100.0`). */
    val porcentaje: Double,
    /** Cantidad de movimientos de gasto incluidos en esta categoría. */
    val cantidadMovimientos: Int,
    /** `true` si este elemento agrupa categorías menores bajo `"Otros"`. */
    val esOtros: Boolean = false,
) {
    /** Participación normalizada en el rango `0.0..1.0`. */
    val fraccion: Double get() = porcentaje / 100.0
}

/** Distribución de gastos por categoría junto con métricas de concentración HHI. */
data class DistribucionCategorias(
    /** Categorías con gasto positivo ordenadas por monto descendente, nombre e id ascendentes. */
    val categorias: List<ParticipacionCategoria>,
    /** Total de gastos en CLP (suma saturada ante overflow). */
    val totalGastos: Long,
    /** Total de movimientos de gasto válidos incluidos en la distribución. */
    val totalMovimientos: Int,
    /** Índice Herfindahl–Hirschman en escala `0.0..10000.0` (calculado sin agrupar en `"Otros"`). */
    val hhiPuntos: Double,
    /** Índice Herfindahl–Hirschman normalizado en escala `0.0..1.0`. */
    val hhiNormalizado: Double,
    /** Clasificación cualitativa derivada de [hhiPuntos]. */
    val nivelConcentracion: NivelConcentracion,
    /** Cantidad de categorías agrupadas dentro de `"Otros"` (`0` si no hubo rollup). */
    val categoriasAgrupadasEnOtros: Int = 0,
) {
    val estaVacia: Boolean get() = categorias.isEmpty()
    val cantidadCategorias: Int get() = categorias.size
}

/** Variación mes a mes de monto y participación porcentual para una categoría. */
data class DeltaParticipacionCategoria(
    val categoriaId: String,
    val nombre: String,
    /** Gasto del mes actual en CLP (`>= 0`). */
    val montoActual: Long,
    /** Gasto del mes anterior en CLP (`>= 0`). */
    val montoAnterior: Long,
    /** Diferencia saturada `montoActual - montoAnterior`. */
    val deltaMonto: Long,
    /** Participación porcentual en el mes actual (`0.0..100.0`). */
    val porcentajeActual: Double,
    /** Participación porcentual en el mes anterior (`0.0..100.0`). */
    val porcentajeAnterior: Double,
    /** Diferencia en puntos porcentuales (`porcentajeActual - porcentajeAnterior`). */
    val deltaPorcentajePuntos: Double,
    val estado: EstadoCambioCategoria,
)

private class AcumuladoCategoria(
    val id: String,
    val nombre: String,
    val icono: String,
    val color: Long,
    var montoSaturado: Long,
    var montoExacto: BigDecimal,
    var cantidadMovimientos: Int,
)

private val comparadorAcumulado: Comparator<AcumuladoCategoria> =
    compareByDescending<AcumuladoCategoria> { it.montoExacto }
        .thenBy { it.nombre }
        .thenBy { it.id }

private val comparadorParticipacion: Comparator<ParticipacionCategoria> =
    compareByDescending<ParticipacionCategoria> { it.monto }
        .thenBy { it.nombre }
        .thenBy { it.id }

private val comparadorDeltaParticipacion: Comparator<DeltaParticipacionCategoria> =
    compareByDescending<DeltaParticipacionCategoria> { abs(it.deltaPorcentajePuntos) }
        .thenByDescending { absSaturado(it.deltaMonto) }
        .thenBy { it.nombre }
        .thenBy { it.categoriaId }

/**
 * Calcula el índice Herfindahl–Hirschman (HHI) en escala `0.0..10000.0` a partir de
 * participaciones porcentuales (`0.0..100.0`).
 *
 * Ejemplos:
 * - Una sola categoría (100%): `10000.0`
 * - Cuatro categorías iguales (25% cada una): `2500.0`
 * - Sin datos: `0.0`
 */
fun calcularHhiPuntos(porcentajes: Iterable<Double>): Double {
    var suma = 0.0
    for (p in porcentajes) {
        if (p > 0.0 && p.isFinite()) {
            val acotado = p.coerceAtMost(100.0)
            suma += acotado * acotado
        }
    }
    return suma.coerceIn(0.0, 10_000.0)
}

/**
 * Clasifica un índice HHI en escala `0.0..10000.0`:
 * - `< 1500.0`: [NivelConcentracion.BAJA]
 * - `1500.0..2500.0`: [NivelConcentracion.MODERADA]
 * - `> 2500.0`: [NivelConcentracion.ALTA]
 */
fun clasificarConcentracionHhi(hhiPuntos: Double): NivelConcentracion = when {
    !hhiPuntos.isFinite() || hhiPuntos < UMBRAL_HHI_MODERADA -> NivelConcentracion.BAJA
    hhiPuntos <= UMBRAL_HHI_ALTA -> NivelConcentracion.MODERADA
    else -> NivelConcentracion.ALTA
}

/**
 * Agrupa una lista de participaciones en las primeras [topN] categorías (ordenadas de forma
 * determinista por monto descendente, nombre ascendente e id ascendente) más un bloque `"Otros"`
 * que conserva exactos los montos, porcentajes y conteos restantes.
 *
 * Casos borde:
 * - Si [categorias] está vacía, retorna lista vacía.
 * - Si `topN <= 0`, todas las categorías se consolidan en un único bloque `"Otros"`.
 * - Si `categorias.size <= topN`, retorna las categorías ordenadas sin crear `"Otros"`.
 */
fun agruparTopNCategorias(
    categorias: List<ParticipacionCategoria>,
    topN: Int,
): List<ParticipacionCategoria> {
    if (categorias.isEmpty()) return emptyList()
    val ordenadas = categorias.sortedWith(comparadorParticipacion)
    if (ordenadas.size <= topN) return ordenadas

    val limite = topN.coerceAtLeast(0)
    val visibles = ordenadas.take(limite)
    val restantes = ordenadas.drop(limite)

    var otrosMonto = 0L
    var otrosPorcentaje = 0.0
    var otrosMovimientos = 0
    for (item in restantes) {
        otrosMonto = sumarSaturado(otrosMonto, item.monto)
        otrosPorcentaje += item.porcentaje
        otrosMovimientos += item.cantidadMovimientos
    }

    val bloqueOtros = ParticipacionCategoria(
        id = ID_CATEGORIA_OTROS,
        nombre = NOMBRE_CATEGORIA_OTROS,
        icono = ICONO_OTROS,
        color = COLOR_OTROS,
        monto = otrosMonto,
        porcentaje = otrosPorcentaje.coerceIn(0.0, 100.0),
        cantidadMovimientos = otrosMovimientos,
        esOtros = true,
    )
    return visibles + bloqueOtros
}

/**
 * Calcula la distribución porcentual de gastos por categoría a partir de [movimientos].
 *
 * - Solo considera movimientos de tipo [Tipo.GASTO] con `monto > 0` (excluye ingresos y montos
 *   no positivos).
 * - Ordena determinísticamente por monto descendente, nombre ascendente e id ascendente.
 * - Calcula las métricas HHI sobre la distribución completa antes de aplicar [topN], para evitar
 *   que el agrupamiento en `"Otros"` distorsione la concentración real del gasto.
 * - Si [topN] no es `null` y hay más de [topN] categorías, agrupa la cola en `"Otros"` manteniendo
 *   exactos los totales, conteos y participaciones.
 */
fun calcularDistribucionCategorias(
    movimientos: List<Movimiento>,
    categorias: List<Categoria> = emptyList(),
    topN: Int? = null,
): DistribucionCategorias {
    val gastos = movimientos.filter { it.tipo == Tipo.GASTO && it.monto > 0L }
    if (gastos.isEmpty()) {
        return DistribucionCategorias(
            categorias = emptyList(),
            totalGastos = 0L,
            totalMovimientos = 0,
            hhiPuntos = 0.0,
            hhiNormalizado = 0.0,
            nivelConcentracion = NivelConcentracion.BAJA,
            categoriasAgrupadasEnOtros = 0,
        )
    }

    val catPorId = categorias.associateBy { it.id }
    var totalGastos = 0L
    var totalExacto = BigDecimal.ZERO
    val acumulados = mutableMapOf<String, AcumuladoCategoria>()

    for (mov in gastos) {
        val montoBd = BigDecimal.valueOf(mov.monto)
        totalGastos = sumarSaturado(totalGastos, mov.monto)
        totalExacto = totalExacto.add(montoBd)

        val existente = acumulados[mov.categoriaId]
        if (existente == null) {
            val cat = catPorId[mov.categoriaId]
            acumulados[mov.categoriaId] = AcumuladoCategoria(
                id = mov.categoriaId,
                nombre = cat?.nombre ?: NOMBRE_SIN_CATEGORIA,
                icono = cat?.icono ?: ICONO_SIN_CATEGORIA,
                color = cat?.color ?: COLOR_SIN_CATEGORIA,
                montoSaturado = mov.monto,
                montoExacto = montoBd,
                cantidadMovimientos = 1,
            )
        } else {
            existente.montoSaturado = sumarSaturado(existente.montoSaturado, mov.monto)
            existente.montoExacto = existente.montoExacto.add(montoBd)
            existente.cantidadMovimientos += 1
        }
    }

    val ordenados = acumulados.values.sortedWith(comparadorAcumulado)
    val participacionesCompletas = ordenados.map { ac ->
        ParticipacionCategoria(
            id = ac.id,
            nombre = ac.nombre,
            icono = ac.icono,
            color = ac.color,
            monto = ac.montoSaturado,
            porcentaje = calcularPorcentaje(ac.montoExacto, totalExacto),
            cantidadMovimientos = ac.cantidadMovimientos,
            esOtros = false,
        )
    }

    val hhiPuntos = calcularHhiPuntos(participacionesCompletas.map { it.porcentaje })
    val hhiNormalizado = (hhiPuntos / 10_000.0).coerceIn(0.0, 1.0)
    val nivelConcentracion = clasificarConcentracionHhi(hhiPuntos)

    val (finales, agrupadas) = if (topN == null || ordenados.size <= topN) {
        participacionesCompletas to 0
    } else {
        val limite = topN.coerceAtLeast(0)
        val visibles = participacionesCompletas.take(limite)
        val restantes = ordenados.drop(limite)

        var otrosSaturado = 0L
        var otrosExacto = BigDecimal.ZERO
        var otrosMovs = 0
        for (ac in restantes) {
            otrosSaturado = sumarSaturado(otrosSaturado, ac.montoSaturado)
            otrosExacto = otrosExacto.add(ac.montoExacto)
            otrosMovs += ac.cantidadMovimientos
        }

        val bloqueOtros = ParticipacionCategoria(
            id = ID_CATEGORIA_OTROS,
            nombre = NOMBRE_CATEGORIA_OTROS,
            icono = ICONO_OTROS,
            color = COLOR_OTROS,
            monto = otrosSaturado,
            porcentaje = calcularPorcentaje(otrosExacto, totalExacto),
            cantidadMovimientos = otrosMovs,
            esOtros = true,
        )
        (visibles + bloqueOtros) to restantes.size
    }

    return DistribucionCategorias(
        categorias = finales,
        totalGastos = totalGastos,
        totalMovimientos = gastos.size,
        hhiPuntos = hhiPuntos,
        hhiNormalizado = hhiNormalizado,
        nivelConcentracion = nivelConcentracion,
        categoriasAgrupadasEnOtros = agrupadas,
    )
}

/**
 * Calcula la distribución de gastos por categoría filtrando [movimientos] al [mes] indicado.
 */
fun calcularDistribucionCategorias(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    mes: YearMonth,
    topN: Int? = null,
): DistribucionCategorias = calcularDistribucionCategorias(
    movimientos = movimientos.filter { YearMonth.from(it.fecha) == mes },
    categorias = categorias,
    topN = topN,
)

/**
 * Compara la participación porcentual de gasto por categoría entre dos meses dados como
 * mapas `categoriaId -> monto en CLP`.
 *
 * - Ignora montos negativos o iguales a cero.
 * - Maneja meses sin gasto, categorías nuevas y categorías desaparecidas.
 * - Usa [BigDecimal] para los porcentajes y aritmética saturada `Long` para [DeltaParticipacionCategoria.deltaMonto].
 * - Ordena determinísticamente por `|deltaPorcentajePuntos|` descendente, `|deltaMonto|`
 *   descendente, nombre ascendente e id ascendente.
 */
fun compararParticipacionMeses(
    actual: Map<String, Long>,
    anterior: Map<String, Long>,
    categorias: List<Categoria> = emptyList(),
): List<DeltaParticipacionCategoria> {
    val actualValido = actual.filterValues { it > 0L }
    val anteriorValido = anterior.filterValues { it > 0L }
    val ids = actualValido.keys + anteriorValido.keys
    if (ids.isEmpty()) return emptyList()

    var totalActual = BigDecimal.ZERO
    for (monto in actualValido.values) {
        totalActual = totalActual.add(BigDecimal.valueOf(monto))
    }
    var totalAnterior = BigDecimal.ZERO
    for (monto in anteriorValido.values) {
        totalAnterior = totalAnterior.add(BigDecimal.valueOf(monto))
    }

    val catPorId = categorias.associateBy { it.id }

    return ids.map { id ->
        val montoActual = actualValido[id] ?: 0L
        val montoAnterior = anteriorValido[id] ?: 0L
        val pctActual = calcularPorcentaje(BigDecimal.valueOf(montoActual), totalActual)
        val pctAnterior = calcularPorcentaje(BigDecimal.valueOf(montoAnterior), totalAnterior)
        val deltaPct = pctActual - pctAnterior
        val estado = when {
            montoAnterior == 0L -> EstadoCambioCategoria.NUEVA
            montoActual == 0L -> EstadoCambioCategoria.DESAPARECIDA
            abs(deltaPct) <= EPSILON_PORCENTAJE -> EstadoCambioCategoria.SIN_CAMBIO
            deltaPct > 0.0 -> EstadoCambioCategoria.AUMENTO_PARTICIPACION
            else -> EstadoCambioCategoria.DISMINUCION_PARTICIPACION
        }
        DeltaParticipacionCategoria(
            categoriaId = id,
            nombre = catPorId[id]?.nombre ?: NOMBRE_SIN_CATEGORIA,
            montoActual = montoActual,
            montoAnterior = montoAnterior,
            deltaMonto = restarSaturado(montoActual, montoAnterior),
            porcentajeActual = pctActual,
            porcentajeAnterior = pctAnterior,
            deltaPorcentajePuntos = deltaPct,
            estado = estado,
        )
    }.sortedWith(comparadorDeltaParticipacion)
}

private fun calcularPorcentaje(parte: BigDecimal, total: BigDecimal): Double {
    if (total.signum() <= 0 || parte.signum() <= 0) return 0.0
    val porcentaje = parte.divide(total, MathContext.DECIMAL128).multiply(CIEN_BD).toDouble()
    return when {
        parte < total && porcentaje >= 100.0 -> Math.nextDown(100.0)
        parte.compareTo(total) == 0 -> 100.0
        else -> porcentaje.coerceIn(0.0, 100.0)
    }
}

private fun sumarSaturado(a: Long, b: Long): Long {
    val suma = a + b
    if (((a xor suma) and (b xor suma)) < 0L) {
        return if (a >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
    }
    return suma
}

private fun restarSaturado(a: Long, b: Long): Long {
    val resta = a - b
    if (((a xor b) and (a xor resta)) < 0L) {
        return if (a >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
    }
    return resta
}

private fun absSaturado(valor: Long): Long = when {
    valor == Long.MIN_VALUE -> Long.MAX_VALUE
    valor < 0L -> -valor
    else -> valor
}
