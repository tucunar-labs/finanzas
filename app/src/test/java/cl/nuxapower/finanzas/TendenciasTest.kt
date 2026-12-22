// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.analizarTendenciasMensuales
import cl.nuxapower.finanzas.domain.calcularTasaAhorro
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TendenciasTest {

    private val cats = listOf(
        Categoria("super", "Supermercado", "🛒", 0xFF111111, Tipo.GASTO),
        Categoria("arriendo", "Arriendo", "🏠", 0xFF222222, Tipo.GASTO),
        Categoria("transporte", "Transporte", "🚌", 0xFF333333, Tipo.GASTO),
        Categoria("ocio", "Ocio", "🎉", 0xFF444444, Tipo.GASTO, archivada = true),
        Categoria("sueldo", "Sueldo", "💼", 0xFF555555, Tipo.INGRESO),
    )

    private fun mov(id: String, tipo: Tipo, monto: Long, cat: String, fecha: String) =
        Movimiento(id, tipo, monto, cat, "a", LocalDate.parse(fecha), "", "a")

    @Test fun tasaDeAhorro() {
        assertEquals(25.0, calcularTasaAhorro(1_000_000, 750_000)!!, 0.0001)
        assertEquals(0.0, calcularTasaAhorro(100_000, 100_000)!!, 0.0001)
        assertEquals(-50.0, calcularTasaAhorro(100_000, 150_000)!!, 0.0001)
        assertEquals(100.0, calcularTasaAhorro(100_000, 0)!!, 0.0001)
        assertNull(calcularTasaAhorro(0, 50_000))
        assertNull(calcularTasaAhorro(0, 0))
        assertNull(calcularTasaAhorro(-100_000, 50_000))
    }

    @Test fun movimientosVacios() {
        val auto = analizarTendenciasMensuales(emptyList(), cats)
        assertTrue(auto.meses.isEmpty())
        assertTrue(auto.topCategoriasPeriodo.isEmpty())
        assertEquals(0L, auto.totalIngresos)
        assertEquals(0L, auto.totalGastos)
        assertEquals(0L, auto.balanceTotal)
        assertNull(auto.tasaAhorroPeriodo)
        assertEquals(0.0, auto.promedioMensualIngresos, 0.0001)
        assertEquals(0.0, auto.promedioMensualGastos, 0.0001)
        assertEquals(0.0, auto.promedioMensualBalance, 0.0001)

        val ventana = analizarTendenciasMensuales(emptyList(), cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 3)
        assertEquals(listOf(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10)), ventana.meses.map { it.mes })
        assertNull(ventana.meses[0].deltaAnterior)
        assertNotNull(ventana.meses[1].deltaAnterior)
        assertEquals(0L, ventana.meses[1].deltaAnterior!!.gastos)
        assertNull(ventana.meses[1].deltaAnterior!!.gastosPorcentaje)
        assertNull(ventana.meses[1].deltaAnterior!!.tasaAhorroPuntos)
        assertTrue(ventana.meses.all { it.ingresos == 0L && it.gastos == 0L && it.topCategoriasGasto.isEmpty() })
    }

    @Test fun flujoMensualYDeltasConMesPrevioFueraDeVentana() {
        val movs = listOf(
            // Julio (fuera de ventana [ago..oct], pero sirve de base para delta de agosto)
            mov("j1", Tipo.INGRESO, 800_000, "sueldo", "2026-07-01"),
            mov("j2", Tipo.GASTO, 400_000, "arriendo", "2026-07-05"),
            // Agosto
            mov("a1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-08-01"),
            mov("a2", Tipo.GASTO, 400_000, "arriendo", "2026-08-05"),
            mov("a3", Tipo.GASTO, 100_000, "super", "2026-08-12"),
            // Septiembre (déficit)
            mov("s1", Tipo.INGRESO, 500_000, "sueldo", "2026-09-01"),
            mov("s2", Tipo.GASTO, 400_000, "arriendo", "2026-09-05"),
            mov("s3", Tipo.GASTO, 200_000, "super", "2026-09-10"),
            // Octubre
            mov("o1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-10-01"),
            mov("o2", Tipo.GASTO, 200_000, "super", "2026-10-10"),
            mov("o3", Tipo.GASTO, 50_000, "ocio", "2026-10-15"),
            // Noviembre (posterior a hasta: debe ignorarse)
            mov("n1", Tipo.INGRESO, 9_999_999, "sueldo", "2026-11-01"),
            mov("n2", Tipo.GASTO, 5_000_000, "arriendo", "2026-11-01"),
        )

        val analisis = analizarTendenciasMensuales(movs, cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 3, topN = 5)

        assertEquals(listOf(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10)), analisis.meses.map { it.mes })

        val ago = analisis.meses[0]
        assertEquals(1_000_000L, ago.ingresos)
        assertEquals(500_000L, ago.gastos)
        assertEquals(500_000L, ago.balance)
        assertEquals(50.0, ago.tasaAhorro!!, 0.0001)
        assertNotNull(ago.deltaAnterior)
        assertEquals(200_000L, ago.deltaAnterior!!.ingresos)
        assertEquals(25, ago.deltaAnterior!!.ingresosPorcentaje)
        assertEquals(100_000L, ago.deltaAnterior!!.gastos)
        assertEquals(25, ago.deltaAnterior!!.gastosPorcentaje)
        assertEquals(100_000L, ago.deltaAnterior!!.balance)
        // Julio tuvo tasa 50% (400k/800k), agosto 50% (500k/1M) => 0 puntos
        assertEquals(0.0, ago.deltaAnterior!!.tasaAhorroPuntos!!, 0.0001)

        val sep = analisis.meses[1]
        assertEquals(500_000L, sep.ingresos)
        assertEquals(600_000L, sep.gastos)
        assertEquals(-100_000L, sep.balance)
        assertEquals(-20.0, sep.tasaAhorro!!, 0.0001)
        assertEquals(-500_000L, sep.deltaAnterior!!.ingresos)
        assertEquals(-50, sep.deltaAnterior!!.ingresosPorcentaje)
        assertEquals(100_000L, sep.deltaAnterior!!.gastos)
        assertEquals(20, sep.deltaAnterior!!.gastosPorcentaje)
        assertEquals(-600_000L, sep.deltaAnterior!!.balance)
        assertEquals(-70.0, sep.deltaAnterior!!.tasaAhorroPuntos!!, 0.0001)

        val oct = analisis.meses[2]
        assertEquals(1_000_000L, oct.ingresos)
        assertEquals(250_000L, oct.gastos)
        assertEquals(750_000L, oct.balance)
        assertEquals(75.0, oct.tasaAhorro!!, 0.0001)
        assertEquals(500_000L, oct.deltaAnterior!!.ingresos)
        assertEquals(100, oct.deltaAnterior!!.ingresosPorcentaje)
        assertEquals(-350_000L, oct.deltaAnterior!!.gastos)
        assertEquals(-58, oct.deltaAnterior!!.gastosPorcentaje)
        assertEquals(850_000L, oct.deltaAnterior!!.balance)
        assertEquals(95.0, oct.deltaAnterior!!.tasaAhorroPuntos!!, 0.0001)

        // Totales y promedios de la ventana [ago..oct]
        assertEquals(2_500_000L, analisis.totalIngresos)
        assertEquals(1_350_000L, analisis.totalGastos)
        assertEquals(1_150_000L, analisis.balanceTotal)
        assertEquals(46.0, analisis.tasaAhorroPeriodo!!, 0.0001)
        assertEquals(2_500_000.0 / 3.0, analisis.promedioMensualIngresos, 0.0001)
        assertEquals(450_000.0, analisis.promedioMensualGastos, 0.0001)
        assertEquals(1_150_000.0 / 3.0, analisis.promedioMensualBalance, 0.0001)
    }

    @Test fun topNCategoriasDeltasYDesempateDeterministico() {
        val movs = listOf(
            // Septiembre
            mov("s1", Tipo.GASTO, 100_000, "super", "2026-09-02"),
            mov("s2", Tipo.INGRESO, 500_000, "sueldo", "2026-09-01"),
            // Octubre: Supermercado y Arriendo empatan en 150k, Ocio (archivada) 50k, desconocida 30k, cero 0
            mov("o1", Tipo.GASTO, 150_000, "super", "2026-10-02"),
            mov("o2", Tipo.GASTO, 150_000, "arriendo", "2026-10-03"),
            mov("o3", Tipo.GASTO, 50_000, "ocio", "2026-10-04"),
            mov("o4", Tipo.GASTO, 30_000, "desconocida", "2026-10-05"),
            mov("o5", Tipo.GASTO, 20_000, "transporte", "2026-10-06"),
            mov("o6", Tipo.GASTO, 0, "cero", "2026-10-07"),
            mov("o7", Tipo.INGRESO, 900_000, "sueldo", "2026-10-01"),
        )

        val analisis = analizarTendenciasMensuales(movs, cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 2, topN = 3)

        val sep = analisis.meses[0]
        assertNull(sep.deltaAnterior)
        assertEquals(1, sep.topCategoriasGasto.size)
        assertNull(sep.topCategoriasGasto[0].deltaMonto)
        assertNull(sep.topCategoriasGasto[0].variacionPorcentual)

        val oct = analisis.meses[1]
        assertEquals(400_000L, oct.gastos)
        // Empate 150k: "Arriendo" va antes que "Supermercado" alfabéticamente; 3ra es "Ocio" (archivada).
        assertEquals(listOf("arriendo", "super", "ocio"), oct.topCategoriasGasto.map { it.id })
        // Fracción se calcula sobre el total real de gastos del mes (400k), no solo la suma del top 3 (350k).
        assertEquals(0.375f, oct.topCategoriasGasto[0].fraccion, 0.0001f)
        assertEquals(0.375f, oct.topCategoriasGasto[1].fraccion, 0.0001f)
        assertEquals(0.125f, oct.topCategoriasGasto[2].fraccion, 0.0001f)

        // Arriendo no existía en septiembre -> delta = +150k, variación % = null
        assertEquals(150_000L, oct.topCategoriasGasto[0].deltaMonto)
        assertNull(oct.topCategoriasGasto[0].variacionPorcentual)
        // Supermercado pasó de 100k a 150k -> delta = +50k, variación = +50%
        assertEquals(50_000L, oct.topCategoriasGasto[1].deltaMonto)
        assertEquals(50, oct.topCategoriasGasto[1].variacionPorcentual)

        // Top 3 del período acumulado (sep+oct = 500k total; super=250k, arriendo=150k, ocio=50k)
        assertEquals(listOf("super", "arriendo", "ocio"), analisis.topCategoriasPeriodo.map { it.id })
        assertEquals(0.5f, analisis.topCategoriasPeriodo[0].fraccion, 0.0001f)
        assertTrue(analisis.topCategoriasPeriodo.all { it.deltaMonto == null && it.variacionPorcentual == null })
        assertTrue(analisis.topCategoriasPeriodo.none { it.id == "sueldo" })

        // Categoría desconocida usa valores por defecto y categoría con monto 0 no entra en top
        val sinLimite = analizarTendenciasMensuales(movs, cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 1, topN = 10)
        val desconocida = sinLimite.meses.single().topCategoriasGasto.first { it.id == "desconocida" }
        assertEquals("Sin categoría", desconocida.nombre)
        assertEquals("❔", desconocida.icono)
        assertEquals(0xFF9E9E9E, desconocida.color)
        assertTrue(sinLimite.meses.single().topCategoriasGasto.none { it.id == "cero" })
    }

    @Test fun topNCeroOmiteCategorias() {
        val movs = listOf(mov("1", Tipo.GASTO, 25_000, "super", "2026-10-05"))
        val analisis = analizarTendenciasMensuales(movs, cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 1, topN = 0)
        assertEquals(25_000L, analisis.totalGastos)
        assertTrue(analisis.meses.single().topCategoriasGasto.isEmpty())
        assertTrue(analisis.topCategoriasPeriodo.isEmpty())
    }

    @Test fun rangoAutomaticoConHuecosYCruceDeAnio() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 40_000, "super", "2025-12-20"),
            mov("2", Tipo.INGRESO, 200_000, "sueldo", "2025-12-01"),
            // Enero 2026 sin movimientos
            mov("3", Tipo.GASTO, 60_000, "arriendo", "2026-02-05"),
        )

        val analisis = analizarTendenciasMensuales(movs, cats, topN = 3)
        assertEquals(
            listOf(YearMonth.of(2025, 12), YearMonth.of(2026, 1), YearMonth.of(2026, 2)),
            analisis.meses.map { it.mes },
        )

        val dic = analisis.meses[0]
        assertNull(dic.deltaAnterior)
        assertEquals(80.0, dic.tasaAhorro!!, 0.0001)

        val ene = analisis.meses[1]
        assertEquals(0L, ene.ingresos)
        assertEquals(0L, ene.gastos)
        assertNull(ene.tasaAhorro)
        assertEquals(-200_000L, ene.deltaAnterior!!.ingresos)
        assertEquals(-100, ene.deltaAnterior!!.ingresosPorcentaje)
        assertEquals(-40_000L, ene.deltaAnterior!!.gastos)
        assertEquals(-100, ene.deltaAnterior!!.gastosPorcentaje)
        assertNull(ene.deltaAnterior!!.tasaAhorroPuntos)

        val feb = analisis.meses[2]
        assertEquals(60_000L, feb.gastos)
        assertEquals(60_000L, feb.deltaAnterior!!.gastos)
        assertNull(feb.deltaAnterior!!.gastosPorcentaje)
        assertEquals(-60_000L, feb.deltaAnterior!!.balance)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaCantidadMesesInvalida() {
        analizarTendenciasMensuales(emptyList(), cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaTopNNegativo() {
        analizarTendenciasMensuales(emptyList(), cats, hasta = YearMonth.of(2026, 10), cantidadMeses = 3, topN = -1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaTopNNegativoEnRangoAutomatico() {
        analizarTendenciasMensuales(emptyList(), cats, topN = -1)
    }
}
