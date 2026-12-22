// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.calcularResumenAnual
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumenAnualTest {

    private val cats = listOf(
        Categoria("super", "Supermercado", "🛒", 0xFF111111, Tipo.GASTO),
        Categoria("arriendo", "Arriendo", "🏠", 0xFF222222, Tipo.GASTO),
        Categoria("transporte", "Transporte", "🚌", 0xFF333333, Tipo.GASTO),
        Categoria("ocio", "Ocio", "🎉", 0xFF444444, Tipo.GASTO, archivada = true),
        Categoria("sueldo", "Sueldo", "💼", 0xFF555555, Tipo.INGRESO),
        Categoria("freelance", "Freelance", "💻", 0xFF666666, Tipo.INGRESO),
    )

    private fun mov(id: String, tipo: Tipo, monto: Long, cat: String, fecha: String) =
        Movimiento(id, tipo, monto, cat, "a", LocalDate.parse(fecha), "", "a")

    @Test fun anioSinMovimientos() {
        val r = calcularResumenAnual(emptyList(), cats, 2026)

        assertEquals(2026, r.anio)
        assertEquals(12, r.meses.size)
        assertEquals((1..12).map { YearMonth.of(2026, it) }, r.meses.map { it.mes })
        assertTrue(r.meses.all { it.ingresos == 0L && it.gastos == 0L && it.balance == 0L })
        assertTrue(r.meses.all { it.cantidadMovimientos == 0 && !it.tieneMovimientos && it.tasaAhorro == null })

        assertEquals(0L, r.totalIngresos)
        assertEquals(0L, r.totalGastos)
        assertEquals(0L, r.balanceTotal)
        assertEquals(0, r.cantidadMovimientos)
        assertEquals(0, r.mesesConMovimientos)
        assertNull(r.tasaAhorro)
        assertNull(r.mejorMesBalance)
        assertNull(r.peorMesBalance)
        assertTrue(r.gastoPorCategoria.isEmpty())
        assertTrue(r.ingresoPorCategoria.isEmpty())

        assertEquals(0.0, r.promedioMensualIngresos, 0.0001)
        assertEquals(0.0, r.promedioMensualGastos, 0.0001)
        assertEquals(0.0, r.promedioMensualBalance, 0.0001)
        assertEquals(0.0, r.promedioIngresosMesActivo, 0.0001)
        assertEquals(0.0, r.promedioGastosMesActivo, 0.0001)
        assertEquals(0.0, r.promedioBalanceMesActivo, 0.0001)
    }

    @Test fun ignoraMovimientosDeOtrosAnios() {
        val movs = listOf(
            mov("p1", Tipo.INGRESO, 500_000, "sueldo", "2025-12-31"),
            mov("a1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-01-01"),
            mov("a2", Tipo.GASTO, 250_000, "super", "2026-12-31"),
            mov("f1", Tipo.GASTO, 999_999, "arriendo", "2027-01-01"),
        )

        val r = calcularResumenAnual(movs, cats, 2026)

        assertEquals(2, r.cantidadMovimientos)
        assertEquals(2, r.mesesConMovimientos)
        assertEquals(1_000_000L, r.totalIngresos)
        assertEquals(250_000L, r.totalGastos)
        assertEquals(750_000L, r.balanceTotal)
        assertEquals(YearMonth.of(2026, 1), r.mejorMesBalance?.mes)
        assertEquals(YearMonth.of(2026, 12), r.peorMesBalance?.mes)
    }

    @Test fun bucketsMensualesTotalesPromediosYTasaDeAhorro() {
        val movs = listOf(
            // Enero: +1.000k - 600k = +400k (40%)
            mov("e1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-01-05"),
            mov("e2", Tipo.GASTO, 400_000, "arriendo", "2026-01-06"),
            mov("e3", Tipo.GASTO, 200_000, "super", "2026-01-12"),
            // Marzo: +1.200k - 400k = +800k (66.67%) — mejor mes
            mov("m1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-03-01"),
            mov("m2", Tipo.INGRESO, 200_000, "freelance", "2026-03-15"),
            mov("m3", Tipo.GASTO, 400_000, "arriendo", "2026-03-05"),
            // Junio: +0 - 300k = -300k (tasa null) — peor mes
            mov("j1", Tipo.GASTO, 200_000, "super", "2026-06-10"),
            mov("j2", Tipo.GASTO, 100_000, "transporte", "2026-06-20"),
            // Diciembre: +800k - 900k = -100k (-12.5%)
            mov("d1", Tipo.INGRESO, 800_000, "sueldo", "2026-12-01"),
            mov("d2", Tipo.GASTO, 400_000, "arriendo", "2026-12-05"),
            mov("d3", Tipo.GASTO, 300_000, "super", "2026-12-10"),
            mov("d4", Tipo.GASTO, 200_000, "ocio", "2026-12-22"),
        )

        val r = calcularResumenAnual(movs, cats, 2026)

        assertEquals(12, r.meses.size)
        assertEquals(12, r.cantidadMovimientos)
        assertEquals(4, r.mesesConMovimientos)

        val ene = r.meses[0]
        assertEquals(YearMonth.of(2026, 1), ene.mes)
        assertEquals(1_000_000L, ene.ingresos)
        assertEquals(600_000L, ene.gastos)
        assertEquals(400_000L, ene.balance)
        assertEquals(3, ene.cantidadMovimientos)
        assertTrue(ene.tieneMovimientos)
        assertEquals(40.0, ene.tasaAhorro!!, 0.0001)

        val feb = r.meses[1]
        assertFalse(feb.tieneMovimientos)
        assertEquals(0, feb.cantidadMovimientos)
        assertNull(feb.tasaAhorro)

        val jun = r.meses[5]
        assertEquals(0L, jun.ingresos)
        assertEquals(300_000L, jun.gastos)
        assertEquals(-300_000L, jun.balance)
        assertNull(jun.tasaAhorro)

        val dic = r.meses[11]
        assertEquals(-100_000L, dic.balance)
        assertEquals(-12.5, dic.tasaAhorro!!, 0.0001)

        // Totales anuales: ingresos = 3.000k, gastos = 2.200k, balance = +800k
        assertEquals(3_000_000L, r.totalIngresos)
        assertEquals(2_200_000L, r.totalGastos)
        assertEquals(800_000L, r.balanceTotal)
        assertEquals(800_000.0 * 100.0 / 3_000_000.0, r.tasaAhorro!!, 0.0001)

        // Promedios sobre 12 meses
        assertEquals(250_000.0, r.promedioMensualIngresos, 0.0001)
        assertEquals(2_200_000.0 / 12.0, r.promedioMensualGastos, 0.0001)
        assertEquals(800_000.0 / 12.0, r.promedioMensualBalance, 0.0001)

        // Promedios sobre 4 meses activos
        assertEquals(750_000.0, r.promedioIngresosMesActivo, 0.0001)
        assertEquals(550_000.0, r.promedioGastosMesActivo, 0.0001)
        assertEquals(200_000.0, r.promedioBalanceMesActivo, 0.0001)

        // Mejor y peor mes neto
        assertNotNull(r.mejorMesBalance)
        assertEquals(YearMonth.of(2026, 3), r.mejorMesBalance!!.mes)
        assertEquals(800_000L, r.mejorMesBalance!!.balance)

        assertNotNull(r.peorMesBalance)
        assertEquals(YearMonth.of(2026, 6), r.peorMesBalance!!.mes)
        assertEquals(-300_000L, r.peorMesBalance!!.balance)
    }

    @Test fun mejorYPeorMesSoloConsideranMesesConMovimientos() {
        // Todos deficitarios: los meses vacíos (balance 0) NO deben ganar como mejor mes.
        val movsDeficit = listOf(
            mov("1", Tipo.GASTO, 100_000, "super", "2026-04-10"),
            mov("2", Tipo.GASTO, 250_000, "arriendo", "2026-08-05"),
        )
        val rd = calcularResumenAnual(movsDeficit, cats, 2026)
        assertEquals(YearMonth.of(2026, 4), rd.mejorMesBalance!!.mes)
        assertEquals(-100_000L, rd.mejorMesBalance!!.balance)
        assertEquals(YearMonth.of(2026, 8), rd.peorMesBalance!!.mes)
        assertEquals(-250_000L, rd.peorMesBalance!!.balance)
        assertNull(rd.tasaAhorro)

        // Todos superavitarios: los meses vacíos (balance 0) NO deben ganar como peor mes.
        val movsSuperavit = listOf(
            mov("3", Tipo.INGRESO, 300_000, "sueldo", "2026-02-01"),
            mov("4", Tipo.INGRESO, 500_000, "sueldo", "2026-09-01"),
        )
        val rs = calcularResumenAnual(movsSuperavit, cats, 2026)
        assertEquals(YearMonth.of(2026, 9), rs.mejorMesBalance!!.mes)
        assertEquals(YearMonth.of(2026, 2), rs.peorMesBalance!!.mes)
        assertEquals(100.0, rs.tasaAhorro!!, 0.0001)

        // Un solo mes activo: es simultáneamente el mejor y el peor.
        val unico = calcularResumenAnual(listOf(mov("5", Tipo.INGRESO, 150_000, "freelance", "2026-07-15")), cats, 2026)
        assertEquals(YearMonth.of(2026, 7), unico.mejorMesBalance!!.mes)
        assertEquals(YearMonth.of(2026, 7), unico.peorMesBalance!!.mes)
    }

    @Test fun desempateDeterministicoEnMejorYPeorMes() {
        val movs = listOf(
            mov("1", Tipo.INGRESO, 200_000, "sueldo", "2026-05-01"),
            mov("2", Tipo.INGRESO, 200_000, "sueldo", "2026-10-01"),
            mov("3", Tipo.GASTO, 100_000, "super", "2026-03-01"),
            mov("4", Tipo.GASTO, 100_000, "super", "2026-11-01"),
        )

        val r = calcularResumenAnual(movs, cats, 2026)
        // Empate en +200k entre mayo y octubre -> gana mayo (primero cronológicamente).
        assertEquals(YearMonth.of(2026, 5), r.mejorMesBalance!!.mes)
        // Empate en -100k entre marzo y noviembre -> gana marzo (primero cronológicamente).
        assertEquals(YearMonth.of(2026, 3), r.peorMesBalance!!.mes)
    }

    @Test fun desglosePorCategoriaConParticipacionesArchivadasYDesconocidas() {
        val movs = listOf(
            // Gastos: total = 1.000k
            mov("g1", Tipo.GASTO, 300_000, "super", "2026-01-10"),
            mov("g2", Tipo.GASTO, 100_000, "super", "2026-06-10"),
            mov("g3", Tipo.GASTO, 400_000, "arriendo", "2026-02-05"),
            mov("g4", Tipo.GASTO, 120_000, "ocio", "2026-07-01"), // archivada
            mov("g5", Tipo.GASTO, 80_000, "desconocida", "2026-08-01"),
            mov("g6", Tipo.GASTO, 0, "cero", "2026-09-01"), // monto 0 se excluye del desglose
            // Ingresos: total = 2.000k
            mov("i1", Tipo.INGRESO, 1_500_000, "sueldo", "2026-01-01"),
            mov("i2", Tipo.INGRESO, 500_000, "freelance", "2026-04-01"),
        )

        val r = calcularResumenAnual(movs, cats, 2026)

        // Gastos: Arriendo y Supermercado empatan en 400k -> Arriendo primero alfabéticamente.
        assertEquals(listOf("arriendo", "super", "ocio", "desconocida"), r.gastoPorCategoria.map { it.id })
        assertEquals(1f, r.gastoPorCategoria.map { it.fraccion }.sum(), 0.0001f)

        val arriendo = r.gastoPorCategoria[0]
        assertEquals("Arriendo", arriendo.nombre)
        assertEquals("🏠", arriendo.icono)
        assertEquals(0xFF222222, arriendo.color)
        assertEquals(400_000L, arriendo.monto)
        assertEquals(0.4f, arriendo.fraccion, 0.0001f)
        assertEquals(1, arriendo.cantidadMovimientos)
        assertEquals(400_000.0 / 12.0, arriendo.promedioMensual, 0.0001)

        val superCat = r.gastoPorCategoria[1]
        assertEquals(400_000L, superCat.monto)
        assertEquals(0.4f, superCat.fraccion, 0.0001f)
        assertEquals(2, superCat.cantidadMovimientos)

        val ocio = r.gastoPorCategoria[2]
        assertEquals("Ocio", ocio.nombre)
        assertEquals(0.12f, ocio.fraccion, 0.0001f)

        val desconocida = r.gastoPorCategoria[3]
        assertEquals("Sin categoría", desconocida.nombre)
        assertEquals("❔", desconocida.icono)
        assertEquals(0xFF9E9E9E, desconocida.color)
        assertEquals(0.08f, desconocida.fraccion, 0.0001f)

        // La categoría con monto 0 no aparece, pero su movimiento sí cuenta en el total del mes/año.
        assertTrue(r.gastoPorCategoria.none { it.id == "cero" })
        assertEquals(8, r.cantidadMovimientos)

        // Ingresos: Sueldo 75%, Freelance 25%
        assertEquals(listOf("sueldo", "freelance"), r.ingresoPorCategoria.map { it.id })
        assertEquals(0.75f, r.ingresoPorCategoria[0].fraccion, 0.0001f)
        assertEquals(0.25f, r.ingresoPorCategoria[1].fraccion, 0.0001f)
        assertEquals(1f, r.ingresoPorCategoria.map { it.fraccion }.sum(), 0.0001f)
    }

    @Test fun anioBisiestoIncluye29DeFebrero() {
        val movs = listOf(
            mov("b1", Tipo.GASTO, 50_000, "super", "2024-02-29"),
            mov("b2", Tipo.INGRESO, 200_000, "sueldo", "2024-02-01"),
        )

        val r = calcularResumenAnual(movs, cats, 2024)
        val feb = r.meses[1]
        assertEquals(YearMonth.of(2024, 2), feb.mes)
        assertEquals(200_000L, feb.ingresos)
        assertEquals(50_000L, feb.gastos)
        assertEquals(150_000L, feb.balance)
        assertEquals(2, feb.cantidadMovimientos)
        assertEquals(75.0, feb.tasaAhorro!!, 0.0001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaAnioCero() {
        calcularResumenAnual(emptyList(), cats, 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaAnioMayorA9999() {
        calcularResumenAnual(emptyList(), cats, 10000)
    }
}
