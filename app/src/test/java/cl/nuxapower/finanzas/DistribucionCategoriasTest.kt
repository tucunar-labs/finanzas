// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.EstadoCambioCategoria
import cl.nuxapower.finanzas.domain.ID_CATEGORIA_OTROS
import cl.nuxapower.finanzas.domain.NOMBRE_CATEGORIA_OTROS
import cl.nuxapower.finanzas.domain.NivelConcentracion
import cl.nuxapower.finanzas.domain.ParticipacionCategoria
import cl.nuxapower.finanzas.domain.agruparTopNCategorias
import cl.nuxapower.finanzas.domain.calcularDistribucionCategorias
import cl.nuxapower.finanzas.domain.calcularHhiPuntos
import cl.nuxapower.finanzas.domain.clasificarConcentracionHhi
import cl.nuxapower.finanzas.domain.compararParticipacionMeses
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DistribucionCategoriasTest {

    private val cats = listOf(
        Categoria("arriendo", "Arriendo", "🏠", 0xFF111111, Tipo.GASTO),
        Categoria("super", "Supermercado", "🛒", 0xFF222222, Tipo.GASTO),
        Categoria("transporte", "Transporte", "🚌", 0xFF333333, Tipo.GASTO),
        Categoria("salud", "Salud", "🩺", 0xFF444444, Tipo.GASTO),
        Categoria("ocio", "Ocio", "🎉", 0xFF555555, Tipo.GASTO),
        Categoria("cuentas", "Cuentas", "💡", 0xFF666666, Tipo.GASTO),
        Categoria("sueldo", "Sueldo", "💼", 0xFF777777, Tipo.INGRESO),
    )

    private fun mov(
        id: String,
        tipo: Tipo,
        monto: Long,
        cat: String,
        fecha: String = "2026-06-10",
    ) = Movimiento(id, tipo, monto, cat, "p1", LocalDate.parse(fecha), "", "p1")

    @Test fun entradaVaciaYSoloIngresosRetornanDistribucionVacia() {
        val vacia = calcularDistribucionCategorias(emptyList(), cats)
        assertTrue(vacia.estaVacia)
        assertEquals(0, vacia.cantidadCategorias)
        assertEquals(0L, vacia.totalGastos)
        assertEquals(0, vacia.totalMovimientos)
        assertEquals(0.0, vacia.hhiPuntos, 1e-9)
        assertEquals(0.0, vacia.hhiNormalizado, 1e-9)
        assertEquals(NivelConcentracion.BAJA, vacia.nivelConcentracion)
        assertEquals(0, vacia.categoriasAgrupadasEnOtros)

        val soloIngresos = calcularDistribucionCategorias(
            listOf(
                mov("i1", Tipo.INGRESO, 1_500_000L, "sueldo"),
                mov("i2", Tipo.INGRESO, 300_000L, "sueldo"),
            ),
            cats,
        )
        assertTrue(soloIngresos.estaVacia)
        assertEquals(0L, soloIngresos.totalGastos)
        assertEquals(0, soloIngresos.totalMovimientos)
    }

    @Test fun unaSolaCategoriaTieneHhiMaximoDiezMil() {
        val movs = listOf(
            mov("g1", Tipo.GASTO, 350_000L, "arriendo"),
            mov("g2", Tipo.GASTO, 150_000L, "arriendo"),
            mov("i1", Tipo.INGRESO, 2_000_000L, "sueldo"),
        )

        val dist = calcularDistribucionCategorias(movs, cats)

        assertFalse(dist.estaVacia)
        assertEquals(1, dist.cantidadCategorias)
        assertEquals(500_000L, dist.totalGastos)
        assertEquals(2, dist.totalMovimientos)
        assertEquals(10_000.0, dist.hhiPuntos, 1e-9)
        assertEquals(1.0, dist.hhiNormalizado, 1e-9)
        assertEquals(NivelConcentracion.ALTA, dist.nivelConcentracion)

        val unica = dist.categorias.single()
        assertEquals("arriendo", unica.id)
        assertEquals("Arriendo", unica.nombre)
        assertEquals(500_000L, unica.monto)
        assertEquals(100.0, unica.porcentaje, 1e-9)
        assertEquals(1.0, unica.fraccion, 1e-9)
        assertEquals(2, unica.cantidadMovimientos)
        assertFalse(unica.esOtros)
    }

    @Test fun distribucionUniformeYClasificacionHhi() {
        // 4 categorías iguales => 25% cada una => HHI = 2500.0 (límite superior MODERADA)
        val movs4 = listOf(
            mov("g1", Tipo.GASTO, 100_000L, "arriendo"),
            mov("g2", Tipo.GASTO, 100_000L, "super"),
            mov("g3", Tipo.GASTO, 100_000L, "transporte"),
            mov("g4", Tipo.GASTO, 100_000L, "salud"),
        )
        val dist4 = calcularDistribucionCategorias(movs4, cats)
        assertEquals(4, dist4.cantidadCategorias)
        assertEquals(400_000L, dist4.totalGastos)
        assertEquals(2_500.0, dist4.hhiPuntos, 1e-9)
        assertEquals(0.25, dist4.hhiNormalizado, 1e-9)
        assertEquals(NivelConcentracion.MODERADA, dist4.nivelConcentracion)
        assertTrue(dist4.categorias.all { abs(it.porcentaje - 25.0) < 1e-9 })

        // 10 categorías iguales => 10% cada una => HHI = 1000.0 (BAJA)
        val movs10 = (1..10).map { mov("m$it", Tipo.GASTO, 50_000L, "cat_$it") }
        val dist10 = calcularDistribucionCategorias(movs10)
        assertEquals(1_000.0, dist10.hhiPuntos, 1e-9)
        assertEquals(0.1, dist10.hhiNormalizado, 1e-9)
        assertEquals(NivelConcentracion.BAJA, dist10.nivelConcentracion)

        // 3 categorías iguales => HHI = 3333.333... (ALTA)
        val movs3 = listOf(
            mov("a", Tipo.GASTO, 100_000L, "arriendo"),
            mov("b", Tipo.GASTO, 100_000L, "super"),
            mov("c", Tipo.GASTO, 100_000L, "salud"),
        )
        val dist3 = calcularDistribucionCategorias(movs3, cats)
        assertEquals(10_000.0 / 3.0, dist3.hhiPuntos, 1e-9)
        assertEquals(NivelConcentracion.ALTA, dist3.nivelConcentracion)

        assertEquals(NivelConcentracion.BAJA, clasificarConcentracionHhi(1_499.99))
        assertEquals(NivelConcentracion.MODERADA, clasificarConcentracionHhi(1_500.0))
        assertEquals(NivelConcentracion.MODERADA, clasificarConcentracionHhi(2_500.0))
        assertEquals(NivelConcentracion.ALTA, clasificarConcentracionHhi(2_500.01))
        assertEquals(NivelConcentracion.BAJA, clasificarConcentracionHhi(Double.NaN))
        assertEquals(0.0, calcularHhiPuntos(listOf(0.0, -5.0, Double.NaN)), 1e-9)
    }

    @Test fun desempateDeterministaPorMontoDescNombreAscEIdAsc() {
        val categoriasConEmpate = listOf(
            Categoria("c_id", "Alpha", "a", 0xFF111111, Tipo.GASTO),
            Categoria("a_id", "Alpha", "b", 0xFF222222, Tipo.GASTO),
            Categoria("b_id", "Beta", "c", 0xFF333333, Tipo.GASTO),
            Categoria("z_id", "Gamma", "d", 0xFF444444, Tipo.GASTO),
        )
        val movs = listOf(
            mov("1", Tipo.GASTO, 200_000L, "b_id"),
            mov("2", Tipo.GASTO, 200_000L, "c_id"),
            mov("3", Tipo.GASTO, 200_000L, "a_id"),
            mov("4", Tipo.GASTO, 400_000L, "z_id"),
        )

        val dist = calcularDistribucionCategorias(movs, categoriasConEmpate)

        assertEquals(
            listOf("z_id", "a_id", "c_id", "b_id"),
            dist.categorias.map { it.id },
        )
    }

    @Test fun topNMasOtrosConservaTotalesYHhiOriginal() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 400_000L, "arriendo"),
            mov("2", Tipo.GASTO, 250_000L, "super"),
            mov("3", Tipo.GASTO, 150_000L, "transporte"),
            mov("4", Tipo.GASTO, 100_000L, "salud"),
            mov("5", Tipo.GASTO, 60_000L, "ocio"),
            mov("6", Tipo.GASTO, 40_000L, "cuentas"),
        )

        val sinAgrupar = calcularDistribucionCategorias(movs, cats, topN = null)
        val top2 = calcularDistribucionCategorias(movs, cats, topN = 2)

        assertEquals(3, top2.categorias.size)
        assertEquals(4, top2.categoriasAgrupadasEnOtros)
        assertEquals(listOf("arriendo", "super", ID_CATEGORIA_OTROS), top2.categorias.map { it.id })

        val otros = top2.categorias.last()
        assertTrue(otros.esOtros)
        assertEquals(NOMBRE_CATEGORIA_OTROS, otros.nombre)
        assertEquals(350_000L, otros.monto)
        assertEquals(35.0, otros.porcentaje, 1e-9)
        assertEquals(4, otros.cantidadMovimientos)

        assertEquals(1_000_000L, top2.categorias.sumOf { it.monto })
        assertEquals(100.0, top2.categorias.sumOf { it.porcentaje }, 1e-9)
        assertEquals(6, top2.categorias.sumOf { it.cantidadMovimientos })
        // El HHI no se distorsiona por el rollup en "Otros"
        assertEquals(sinAgrupar.hhiPuntos, top2.hhiPuntos, 1e-9)
        assertEquals(sinAgrupar.hhiNormalizado, top2.hhiNormalizado, 1e-9)
        assertEquals(sinAgrupar.nivelConcentracion, top2.nivelConcentracion)
    }

    @Test fun topNCeroNegativoYMayorIgualAlTotal() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 300_000L, "arriendo"),
            mov("2", Tipo.GASTO, 200_000L, "super"),
            mov("3", Tipo.GASTO, 100_000L, "ocio"),
        )

        val top0 = calcularDistribucionCategorias(movs, cats, topN = 0)
        assertEquals(1, top0.categorias.size)
        assertEquals(3, top0.categoriasAgrupadasEnOtros)
        assertTrue(top0.categorias.single().esOtros)
        assertEquals(600_000L, top0.categorias.single().monto)
        assertEquals(100.0, top0.categorias.single().porcentaje, 1e-9)
        assertEquals(3, top0.categorias.single().cantidadMovimientos)

        val topNeg = calcularDistribucionCategorias(movs, cats, topN = -2)
        assertEquals(top0.categorias, topNeg.categorias)
        assertEquals(3, topNeg.categoriasAgrupadasEnOtros)

        val topExacto = calcularDistribucionCategorias(movs, cats, topN = 3)
        assertEquals(3, topExacto.categorias.size)
        assertEquals(0, topExacto.categoriasAgrupadasEnOtros)
        assertTrue(topExacto.categorias.none { it.esOtros })

        val topGrande = calcularDistribucionCategorias(movs, cats, topN = 10)
        assertEquals(topExacto.categorias, topGrande.categorias)
        assertEquals(0, topGrande.categoriasAgrupadasEnOtros)

        assertTrue(agruparTopNCategorias(emptyList(), topN = 0).isEmpty())
        val suelta = listOf(
            ParticipacionCategoria("b", "Beta", "b", 0xFF000000, 100L, 25.0, 1),
            ParticipacionCategoria("a", "Alpha", "a", 0xFF000000, 300L, 75.0, 2),
        )
        val agrupadaDirecta = agruparTopNCategorias(suelta, topN = 1)
        assertEquals(listOf("a", ID_CATEGORIA_OTROS), agrupadaDirecta.map { it.id })
        assertEquals(100L, agrupadaDirecta[1].monto)
        assertEquals(25.0, agrupadaDirecta[1].porcentaje, 1e-9)
    }

    @Test fun filtraPorMesYCategoriaDesconocidaUsaRespaldo() {
        val movs = listOf(
            mov("j1", Tipo.GASTO, 200_000L, "arriendo", "2026-06-05"),
            mov("j2", Tipo.GASTO, 50_000L, "desconocida", "2026-06-12"),
            mov("m1", Tipo.GASTO, 900_000L, "super", "2026-05-20"),
        )

        val distJunio = calcularDistribucionCategorias(movs, cats, YearMonth.of(2026, 6))

        assertEquals(250_000L, distJunio.totalGastos)
        assertEquals(2, distJunio.totalMovimientos)
        assertEquals(listOf("arriendo", "desconocida"), distJunio.categorias.map { it.id })
        assertEquals("Sin categoría", distJunio.categorias[1].nombre)
        assertEquals(80.0, distJunio.categorias[0].porcentaje, 1e-9)
        assertEquals(20.0, distJunio.categorias[1].porcentaje, 1e-9)
    }

    @Test fun excluyeMontosCeroYNegativosYSoportaOverflowLong() {
        val movs = listOf(
            mov("neg", Tipo.GASTO, -100_000L, "ocio"),
            mov("cero", Tipo.GASTO, 0L, "salud"),
            mov("max1", Tipo.GASTO, Long.MAX_VALUE, "arriendo"),
            mov("max2", Tipo.GASTO, Long.MAX_VALUE, "super"),
        )

        val dist = calcularDistribucionCategorias(movs, cats)

        assertEquals(2, dist.cantidadCategorias)
        assertEquals(2, dist.totalMovimientos)
        assertEquals(Long.MAX_VALUE, dist.totalGastos)
        // Aunque el Long total se sature, los porcentajes y HHI se calculan exactos con BigDecimal
        assertEquals(50.0, dist.categorias[0].porcentaje, 1e-9)
        assertEquals(50.0, dist.categorias[1].porcentaje, 1e-9)
        assertEquals(5_000.0, dist.hhiPuntos, 1e-9)
        assertEquals(0.5, dist.hhiNormalizado, 1e-9)
        assertEquals(NivelConcentracion.ALTA, dist.nivelConcentracion)
    }

    @Test fun deltaMesAMesCubreNuevaDesaparecidaAumentoDisminucionYSinCambio() {
        val actual = mapOf(
            "arriendo" to 500_000L,   // 50% (antes 50% -> SIN_CAMBIO)
            "super" to 300_000L,      // 30% (antes 20% -> +10 pp)
            "transporte" to 100_000L, // 10% (antes 0%  -> NUEVA, +10 pp)
            "salud" to 100_000L,      // 10% (antes 20% -> -10 pp)
        )
        val anterior = mapOf(
            "arriendo" to 250_000L,   // 50%
            "super" to 100_000L,      // 20%
            "salud" to 100_000L,      // 20%
            "ocio" to 50_000L,        // 10% (actual 0% -> DESAPARECIDA, -10 pp)
        )

        val deltaList = compararParticipacionMeses(actual, anterior, cats)
        assertEquals(
            listOf("super", "transporte", "ocio", "salud", "arriendo"),
            deltaList.map { it.categoriaId },
        )
        val deltas = deltaList.associateBy { it.categoriaId }

        assertEquals(5, deltas.size)

        val arriendo = deltas.getValue("arriendo")
        assertEquals(EstadoCambioCategoria.SIN_CAMBIO, arriendo.estado)
        assertEquals(250_000L, arriendo.deltaMonto)
        assertEquals(0.0, arriendo.deltaPorcentajePuntos, 1e-9)

        val superCat = deltas.getValue("super")
        assertEquals(EstadoCambioCategoria.AUMENTO_PARTICIPACION, superCat.estado)
        assertEquals(200_000L, superCat.deltaMonto)
        assertEquals(10.0, superCat.deltaPorcentajePuntos, 1e-9)

        val transporte = deltas.getValue("transporte")
        assertEquals(EstadoCambioCategoria.NUEVA, transporte.estado)
        assertEquals(0L, transporte.montoAnterior)
        assertEquals(100_000L, transporte.deltaMonto)
        assertEquals(10.0, transporte.porcentajeActual, 1e-9)
        assertEquals(0.0, transporte.porcentajeAnterior, 1e-9)
        assertEquals(10.0, transporte.deltaPorcentajePuntos, 1e-9)

        val salud = deltas.getValue("salud")
        assertEquals(EstadoCambioCategoria.DISMINUCION_PARTICIPACION, salud.estado)
        assertEquals(0L, salud.deltaMonto)
        assertEquals(-10.0, salud.deltaPorcentajePuntos, 1e-9)

        val ocio = deltas.getValue("ocio")
        assertEquals(EstadoCambioCategoria.DESAPARECIDA, ocio.estado)
        assertEquals(0L, ocio.montoActual)
        assertEquals(-50_000L, ocio.deltaMonto)
        assertEquals(0.0, ocio.porcentajeActual, 1e-9)
        assertEquals(10.0, ocio.porcentajeAnterior, 1e-9)
        assertEquals(-10.0, ocio.deltaPorcentajePuntos, 1e-9)
    }

    @Test fun deltaMesAMesManejaMesesSinGastoNegativosYOverflow() {
        assertTrue(compararParticipacionMeses(emptyMap(), emptyMap(), cats).isEmpty())
        assertTrue(
            compararParticipacionMeses(
                mapOf("arriendo" to 0L, "super" to -50L),
                mapOf("salud" to 0L),
                cats,
            ).isEmpty(),
        )

        val soloActual = compararParticipacionMeses(
            actual = mapOf("super" to 120_000L),
            anterior = emptyMap(),
            categorias = cats,
        )
        assertEquals(1, soloActual.size)
        assertEquals(EstadoCambioCategoria.NUEVA, soloActual[0].estado)
        assertEquals(100.0, soloActual[0].porcentajeActual, 1e-9)
        assertEquals(0.0, soloActual[0].porcentajeAnterior, 1e-9)
        assertEquals(100.0, soloActual[0].deltaPorcentajePuntos, 1e-9)

        val soloAnterior = compararParticipacionMeses(
            actual = emptyMap(),
            anterior = mapOf("ocio" to 80_000L),
            categorias = cats,
        )
        assertEquals(1, soloAnterior.size)
        assertEquals(EstadoCambioCategoria.DESAPARECIDA, soloAnterior[0].estado)
        assertEquals(0.0, soloAnterior[0].porcentajeActual, 1e-9)
        assertEquals(100.0, soloAnterior[0].porcentajeAnterior, 1e-9)
        assertEquals(-100.0, soloAnterior[0].deltaPorcentajePuntos, 1e-9)

        val overflow = compararParticipacionMeses(
            actual = mapOf("arriendo" to Long.MAX_VALUE, "super" to Long.MAX_VALUE),
            anterior = mapOf("arriendo" to Long.MAX_VALUE),
            categorias = cats,
        ).associateBy { it.categoriaId }
        assertEquals(50.0, overflow.getValue("arriendo").porcentajeActual, 1e-9)
        assertEquals(100.0, overflow.getValue("arriendo").porcentajeAnterior, 1e-9)
        assertEquals(-50.0, overflow.getValue("arriendo").deltaPorcentajePuntos, 1e-9)
        assertEquals(EstadoCambioCategoria.DISMINUCION_PARTICIPACION, overflow.getValue("arriendo").estado)
        assertEquals(50.0, overflow.getValue("super").porcentajeActual, 1e-9)
        assertEquals(EstadoCambioCategoria.NUEVA, overflow.getValue("super").estado)
    }
}
