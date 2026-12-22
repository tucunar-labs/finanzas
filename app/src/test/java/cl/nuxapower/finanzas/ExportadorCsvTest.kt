// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Persona
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.AnalisisTendencias
import cl.nuxapower.finanzas.domain.DeltaMensual
import cl.nuxapower.finanzas.domain.FormatoMontoCsv
import cl.nuxapower.finanzas.domain.OpcionesExportacionCsv
import cl.nuxapower.finanzas.domain.TendenciaMensual
import cl.nuxapower.finanzas.domain.escaparCampoCsv
import cl.nuxapower.finanzas.domain.exportarFilasCsv
import cl.nuxapower.finanzas.domain.exportarMovimientosCsv
import cl.nuxapower.finanzas.domain.exportarTendenciasCsv
import cl.nuxapower.finanzas.domain.formatearClpCsv
import cl.nuxapower.finanzas.domain.formatearMontoCsv
import cl.nuxapower.finanzas.domain.generarCsv
import cl.nuxapower.finanzas.domain.parsearCsvMovimientos
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportadorCsvTest {

    private val cats = listOf(
        Categoria("super", "Supermercado", "🛒", 1L, Tipo.GASTO),
        Categoria("ocio", "Ocio; \"Cine\", Teatro", "🎉", 2L, Tipo.GASTO, archivada = true),
        Categoria("sueldo", "Sueldo líquido", "💼", 3L, Tipo.INGRESO),
        Categoria("cafe", "Café & ñandú", "☕", 4L, Tipo.GASTO),
    )

    private val pers = listOf(
        Persona("a", "Alonso Burón", 1L),
        Persona("c", "Cata; \"Casa\", Ñuñoa", 2L),
    )

    private fun mov(
        id: String,
        tipo: Tipo,
        monto: Long,
        cat: String,
        per: String,
        fecha: String,
        nota: String = "",
        creadoPor: String = per,
        creadoEn: Instant? = null,
    ) = Movimiento(id, tipo, monto, cat, per, LocalDate.parse(fecha), nota, creadoPor, creadoEn)

    @Test fun listaVaciaEmiteSoloEncabezadoConCrlf() {
        val compat = exportarMovimientosCsv(emptyList())
        assertTrue(compat.startsWith("\uFEFF"))
        assertEquals("fecha;tipo;monto;categoria;persona;nota;creado_por\r\n", compat.removePrefix("\uFEFF"))

        val rfc = exportarMovimientosCsv(emptyList(), opciones = OpcionesExportacionCsv.RFC4180)
        assertFalse(rfc.startsWith("\uFEFF"))
        assertEquals("fecha,tipo,monto,categoria,persona,nota,creado_por\r\n", rfc)

        val comillas = exportarMovimientosCsv(
            emptyList(),
            opciones = OpcionesExportacionCsv(
                delimitador = ',',
                incluirBomUtf8 = false,
                siempreEntreComillas = true,
            ),
        )
        assertEquals("\"fecha\",\"tipo\",\"monto\",\"categoria\",\"persona\",\"nota\",\"creado_por\"\r\n", comillas)
    }

    @Test fun escaparCampoCsvCubreCasosBordeRfc4180() {
        assertEquals("", escaparCampoCsv(null))
        assertEquals("\"\"", escaparCampoCsv(null, siempreEntreComillas = true))
        assertEquals("", escaparCampoCsv(""))
        assertEquals("\"\"", escaparCampoCsv("", siempreEntreComillas = true))
        assertEquals("Supermercado", escaparCampoCsv("Supermercado"))
        assertEquals(" con espacios ", escaparCampoCsv(" con espacios "))
        assertEquals("\"Pan, leche\"", escaparCampoCsv("Pan, leche", delimitador = ','))
        assertEquals("\"Pan, leche\"", escaparCampoCsv("Pan, leche", delimitador = ';'))
        assertEquals("\"Ocio; Cine\"", escaparCampoCsv("Ocio; Cine", delimitador = ';'))
        assertEquals("Ocio; Cine", escaparCampoCsv("Ocio; Cine", delimitador = ','))
        assertEquals("\"\"\"\"", escaparCampoCsv("\""))
        assertEquals("\"dijo \"\"hola\"\"\"", escaparCampoCsv("dijo \"hola\""))
        assertEquals("\"a\nb\"", escaparCampoCsv("a\nb"))
        assertEquals("\"a\rb\"", escaparCampoCsv("a\rb"))
        assertEquals("\"a\r\nb\"", escaparCampoCsv("a\r\nb"))
        assertEquals("\"a, b; \"\"c\"\"\r\nd\"", escaparCampoCsv("a, b; \"c\"\r\nd", delimitador = ';'))
        assertEquals("Café con ñ y ü 🛒", escaparCampoCsv("Café con ñ y ü 🛒"))
    }

    @Test fun formateoClpManejaCeroNegativosYExtremosLong() {
        assertEquals("$0", formatearClpCsv(0L))
        assertEquals("$1", formatearClpCsv(1L))
        assertEquals("$999", formatearClpCsv(999L))
        assertEquals("$1.000", formatearClpCsv(1_000L))
        assertEquals("$12.500", formatearClpCsv(12_500L))
        assertEquals("$1.234.567.890", formatearClpCsv(1_234_567_890L))
        assertEquals("-$1", formatearClpCsv(-1L))
        assertEquals("-$12.500", formatearClpCsv(-12_500L))
        assertEquals("-$1.234.567", formatearClpCsv(-1_234_567L))
        assertEquals("$9.223.372.036.854.775.807", formatearClpCsv(Long.MAX_VALUE))
        assertEquals("-$9.223.372.036.854.775.808", formatearClpCsv(Long.MIN_VALUE))

        assertEquals("0", formatearMontoCsv(0L, FormatoMontoCsv.ENTERO_SIN_SEPARADOR))
        assertEquals("-12500", formatearMontoCsv(-12_500L, FormatoMontoCsv.ENTERO_SIN_SEPARADOR))
        assertEquals("9223372036854775807", formatearMontoCsv(Long.MAX_VALUE, FormatoMontoCsv.ENTERO_SIN_SEPARADOR))
        assertEquals("-9223372036854775808", formatearMontoCsv(Long.MIN_VALUE, FormatoMontoCsv.ENTERO_SIN_SEPARADOR))
        assertEquals("$12.500", formatearMontoCsv(12_500L, FormatoMontoCsv.CLP_FORMATEADO))
        assertEquals("-$12.500", formatearMontoCsv(-12_500L, FormatoMontoCsv.CLP_FORMATEADO))
    }

    @Test fun exportaMontosNegativosCeroYGrandesSinPerderPrecision() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 0L, "super", "a", "2026-10-01", "ajuste cero"),
            mov("2", Tipo.GASTO, -45_990L, "super", "a", "2026-10-02", "reversa"),
            mov("3", Tipo.INGRESO, 999_999_999_999L, "sueldo", "a", "2026-10-03", "gran ingreso"),
            mov("4", Tipo.INGRESO, Long.MAX_VALUE, "sueldo", "a", "2026-10-04", "max"),
            mov("5", Tipo.GASTO, Long.MIN_VALUE, "super", "a", "2026-10-05", "min"),
        )

        val csvEntero = exportarMovimientosCsv(movs, cats, pers, OpcionesExportacionCsv.RFC4180)
        val lineasEntero = csvEntero.trimEnd().split("\r\n")
        assertEquals(6, lineasEntero.size)
        assertEquals("2026-10-01,Gasto,0,Supermercado,Alonso Burón,ajuste cero,Alonso Burón", lineasEntero[1])
        assertEquals("2026-10-02,Gasto,-45990,Supermercado,Alonso Burón,reversa,Alonso Burón", lineasEntero[2])
        assertEquals("2026-10-03,Ingreso,999999999999,Sueldo líquido,Alonso Burón,gran ingreso,Alonso Burón", lineasEntero[3])
        assertEquals("2026-10-04,Ingreso,9223372036854775807,Sueldo líquido,Alonso Burón,max,Alonso Burón", lineasEntero[4])
        assertEquals("2026-10-05,Gasto,-9223372036854775808,Supermercado,Alonso Burón,min,Alonso Burón", lineasEntero[5])

        val csvClp = exportarMovimientosCsv(
            movs,
            cats,
            pers,
            OpcionesExportacionCsv(
                delimitador = ';',
                incluirBomUtf8 = false,
                formatoMonto = FormatoMontoCsv.CLP_FORMATEADO,
            ),
        )
        val lineasClp = csvClp.trimEnd().split("\r\n")
        assertTrue(lineasClp[1].contains(";$0;"))
        assertTrue(lineasClp[2].contains(";-$45.990;"))
        assertTrue(lineasClp[3].contains(";$999.999.999.999;"))
        assertTrue(lineasClp[4].contains(";$9.223.372.036.854.775.807;"))
        assertTrue(lineasClp[5].contains(";-$9.223.372.036.854.775.808;"))
    }

    @Test fun ordenDeterministaIndependienteDelOrdenDeEntrada() {
        val m1 = mov("b", Tipo.GASTO, 2_000L, "super", "a", "2026-10-02", "segundo por id", creadoEn = Instant.parse("2026-10-02T10:00:00Z"))
        val m2 = mov("a", Tipo.GASTO, 1_000L, "super", "a", "2026-10-02", "primero por id", creadoEn = Instant.parse("2026-10-02T10:00:00Z"))
        val m3 = mov("z", Tipo.GASTO, 500L, "super", "a", "2026-10-02", "sin timestamp", creadoEn = null)
        val m4 = mov("x", Tipo.INGRESO, 500_000L, "sueldo", "a", "2026-10-01", "dia anterior", creadoEn = Instant.parse("2026-10-01T08:00:00Z"))
        val m5 = mov("c", Tipo.GASTO, 3_000L, "super", "a", "2026-10-02", "mas tarde", creadoEn = Instant.parse("2026-10-02T15:00:00Z"))

        val esperado = exportarMovimientosCsv(listOf(m4, m3, m2, m1, m5), cats, pers)
        val permutacion1 = exportarMovimientosCsv(listOf(m5, m1, m4, m2, m3), cats, pers)
        val permutacion2 = exportarMovimientosCsv(listOf(m1, m2, m3, m4, m5), cats, pers)

        assertEquals(esperado, permutacion1)
        assertEquals(esperado, permutacion2)

        val lineas = esperado.removePrefix("\uFEFF").trimEnd().split("\r\n")
        assertEquals(6, lineas.size)
        assertTrue(lineas[1].endsWith("dia anterior;Alonso Burón"))
        assertTrue(lineas[2].endsWith("sin timestamp;Alonso Burón"))
        assertTrue(lineas[3].endsWith("primero por id;Alonso Burón"))
        assertTrue(lineas[4].endsWith("segundo por id;Alonso Burón"))
        assertTrue(lineas[5].endsWith("mas tarde;Alonso Burón"))
    }

    @Test fun roundTripExportarImportarConCamposComplejosYUnicode() {
        val originales = listOf(
            mov(
                id = "1",
                tipo = Tipo.INGRESO,
                monto = 1_850_000L,
                cat = "sueldo",
                per = "a",
                fecha = "2026-10-01",
                nota = "Bonificación año nuevo, áéíóúñÁÉÍÓÚÑüÜ 💼",
                creadoPor = "a",
                creadoEn = Instant.parse("2026-10-01T09:00:00Z"),
            ),
            mov(
                id = "2",
                tipo = Tipo.GASTO,
                monto = 14_990L,
                cat = "ocio",
                per = "c",
                fecha = "2026-10-02",
                nota = "entradas; \"estreno\", fila 3",
                creadoPor = "c",
                creadoEn = Instant.parse("2026-10-02T20:00:00Z"),
            ),
            mov(
                id = "3",
                tipo = Tipo.GASTO,
                monto = 6_500L,
                cat = "cafe",
                per = "a",
                fecha = "2026-10-03",
                nota = "línea 1\r\nlínea 2\nlínea 3\rlínea 4",
                creadoPor = "a",
                creadoEn = Instant.parse("2026-10-03T11:30:00Z"),
            ),
            mov(
                id = "4",
                tipo = Tipo.GASTO,
                monto = 3_200L,
                cat = "inexistente",
                per = "inexistente",
                fecha = "2026-10-04",
                nota = " nota con espacios ",
                creadoPor = "",
            ),
            mov(
                id = "5",
                tipo = Tipo.GASTO,
                monto = 900L,
                cat = "super",
                per = "a",
                fecha = "2026-10-05",
                nota = "\"",
                creadoPor = "a",
            ),
        )

        val csv = exportarMovimientosCsv(originales, cats, pers)
        val importado = parsearCsvMovimientos(csv)

        assertTrue(importado.valido)
        assertTrue(importado.errores.isEmpty())
        assertEquals(5, importado.filas.size)

        val f0 = importado.filas[0]
        assertEquals(LocalDate.of(2026, 10, 1), f0.fecha)
        assertEquals(Tipo.INGRESO, f0.tipo)
        assertEquals(1_850_000L, f0.monto)
        assertEquals("Sueldo líquido", f0.categoria)
        assertEquals("Alonso Burón", f0.persona)
        assertEquals("Bonificación año nuevo, áéíóúñÁÉÍÓÚÑüÜ 💼", f0.nota)
        assertEquals("Alonso Burón", f0.creadoPor)

        val f1 = importado.filas[1]
        assertEquals(LocalDate.of(2026, 10, 2), f1.fecha)
        assertEquals(Tipo.GASTO, f1.tipo)
        assertEquals(14_990L, f1.monto)
        assertEquals("Ocio; \"Cine\", Teatro", f1.categoria)
        assertEquals("Cata; \"Casa\", Ñuñoa", f1.persona)
        assertEquals("entradas; \"estreno\", fila 3", f1.nota)
        assertEquals("Cata; \"Casa\", Ñuñoa", f1.creadoPor)

        val f2 = importado.filas[2]
        assertEquals("Café & ñandú", f2.categoria)
        assertEquals("línea 1\r\nlínea 2\nlínea 3\rlínea 4", f2.nota)

        val f3 = importado.filas[3]
        assertEquals("", f3.categoria)
        assertEquals("", f3.persona)
        assertEquals(" nota con espacios ", f3.nota)
        assertEquals("", f3.creadoPor)

        val f4 = importado.filas[4]
        assertEquals("\"", f4.nota)

        // Round-trip secundario: filas -> CSV -> filas
        val reexportado = exportarFilasCsv(importado.filas)
        assertEquals(csv, reexportado)
        val reimportado = parsearCsvMovimientos(reexportado)
        assertTrue(reimportado.valido)
        assertEquals(importado.filas, reimportado.filas)
    }

    @Test fun roundTripSinBomYConTodasLasColumnasEntreComillas() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 25_000L, "super", "a", "2026-10-10", "pan, queso y \"palta\""),
        )

        val csv = exportarMovimientosCsv(
            movs,
            cats,
            pers,
            OpcionesExportacionCsv(
                delimitador = ';',
                incluirBomUtf8 = false,
                siempreEntreComillas = true,
            ),
        )
        assertFalse(csv.startsWith("\uFEFF"))
        assertTrue(csv.startsWith("\"fecha\";\"tipo\";\"monto\";\"categoria\";\"persona\";\"nota\";\"creado_por\"\r\n"))

        val res = parsearCsvMovimientos(csv)
        assertTrue(res.valido)
        assertEquals(1, res.filas.size)
        assertEquals("pan, queso y \"palta\"", res.filas[0].nota)
        assertEquals(25_000L, res.filas[0].monto)
    }

    @Test fun coincideConGenerarCsvEnMovimientosSinComas() {
        val movs = listOf(
            mov("1", Tipo.INGRESO, 1_000_000L, "sueldo", "a", "2026-10-01", "Pago mensual", creadoEn = Instant.parse("2026-10-01T10:00:00Z")),
            mov("2", Tipo.GASTO, 12_500L, "cafe", "a", "2026-10-02", "Café; \"doble\"", creadoEn = Instant.parse("2026-10-02T09:00:00Z")),
        )
        assertEquals(generarCsv(movs, cats, pers), exportarMovimientosCsv(movs, cats, pers))
    }

    @Test fun exportaTendenciasConCamposNulosYBalanceNegativo() {
        val vacio = exportarTendenciasCsv(AnalisisTendencias(emptyList(), emptyList(), 0L, 0L))
        assertEquals(
            "mes,ingresos,gastos,balance,tasa_ahorro_pct,delta_ingresos,delta_gastos,delta_balance,delta_ingresos_pct,delta_gastos_pct,delta_tasa_ahorro_pp\r\n",
            vacio,
        )

        val analisis = AnalisisTendencias(
            meses = listOf(
                TendenciaMensual(
                    mes = YearMonth.of(2026, 2),
                    ingresos = 1_000_000L,
                    gastos = 1_250_000L,
                    topCategoriasGasto = emptyList(),
                    deltaAnterior = DeltaMensual(
                        ingresos = 1_000_000L,
                        gastos = 500_000L,
                        balance = 500_000L,
                        ingresosPorcentaje = null,
                        gastosPorcentaje = 67,
                        tasaAhorroPuntos = null,
                    ),
                ),
                TendenciaMensual(
                    mes = YearMonth.of(2026, 1),
                    ingresos = 0L,
                    gastos = 750_000L,
                    topCategoriasGasto = emptyList(),
                    deltaAnterior = null,
                ),
            ),
            topCategoriasPeriodo = emptyList(),
            totalIngresos = 1_000_000L,
            totalGastos = 2_000_000L,
        )

        val csv = exportarTendenciasCsv(analisis)
        val lineas = csv.trimEnd().split("\r\n")
        assertEquals(3, lineas.size)
        // Ordenado cronológicamente: enero antes que febrero aunque en la entrada esté invertido.
        assertEquals("2026-01,0,750000,-750000,,,,,,,", lineas[1])
        assertEquals("2026-02,1000000,1250000,-250000,-25.00,1000000,500000,500000,,67,", lineas[2])
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaComillaComoDelimitador() {
        OpcionesExportacionCsv(delimitador = '"')
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaLfComoDelimitador() {
        OpcionesExportacionCsv(delimitador = '\n')
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaCrComoDelimitador() {
        OpcionesExportacionCsv(delimitador = '\r')
    }
}
