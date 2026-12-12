package dev.fotogramia.app

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Los avisos de terceros que se muestran en la app (Fase 5, bloque F). MIT y BSD-3 exigen el aviso
 * de copyright en cada copia distribuida: si se agrega un componente con esas licencias, se
 * agrega aquí y en el archivo.
 */
class ThirdPartyNoticesTest {

    private val text = File("src/main/assets/$NOTICES_ASSET").readText()

    @Test
    fun incluyeElAvisoDeCadaComponenteMitYBsd() {
        val required = mapOf(
            "whisper.cpp" to "Copyright (c) 2023-2026 The ggml authors",
            "OpenAI Whisper" to "Copyright (c) 2022 OpenAI",
            "Silero VAD" to "Copyright (c) 2020-present Silero Team",
            "Real-ESRGAN" to "Copyright (c) 2021, Xintao Wang",
            "checker-qual" to "Copyright 2004-present by the Checker Framework developers",
        )
        for ((component, notice) in required) {
            assertWithMessage(component).that(text).contains(notice)
        }
        assertThat(text).contains("Permission is hereby granted, free of charge")
        assertThat(text).contains("Redistribution and use in source and binary forms")
    }

    @Test
    fun incluyeLaLicenciaApacheYElNoticeDeJakarta() {
        assertThat(text).contains("TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION")
        assertThat(text).contains("Notices for Eclipse Jakarta Dependency Injection")
    }

    @Test
    fun incluyeLaLicenciaDeLaFuenteInter() {
        // La OFL exige acompañar la fuente con su aviso de copyright y el texto de la licencia.
        assertThat(text).contains("Copyright (c) 2016 The Inter Project Authors")
        assertThat(text).contains("SIL OPEN FONT LICENSE Version 1.1")
        assertThat(text).contains("PERMISSION AND CONDITIONS")
    }

    @Test
    fun separaEnParrafosConTitulos() {
        val paragraphs = noticeParagraphs(text)
        assertThat(paragraphs.count { it.startsWith("=== ") }).isAtLeast(8)
        assertThat(paragraphs.none { it.isBlank() }).isTrue()
    }
}
