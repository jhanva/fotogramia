package dev.fotogramia.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UxMemoryTest {

    private val values = mutableMapOf<String, Any>()
    private val memory = UxMemory(
        object : UxMemory.Store {
            override fun getBoolean(key: String) = values[key] as? Boolean ?: false
            override fun putBoolean(key: String, value: Boolean) { values[key] = value }
            override fun getInt(key: String) = values[key] as? Int ?: 0
            override fun putInt(key: String, value: Int) { values[key] = value }
        },
    )

    @Test
    fun unaPistaSeMuestraHastaQueSeVe() {
        assertThat(memory.seen(UxMemory.HINT_EDITOR_CLIP)).isFalse()
        memory.markSeen(UxMemory.HINT_EDITOR_CLIP)
        assertThat(memory.seen(UxMemory.HINT_EDITOR_CLIP)).isTrue()
    }

    @Test
    fun queCambioSoloTrasActualizarYUnaVezPorVersion() {
        assertThat(memory.shouldShowWhatsNew(1, updated = false)).isFalse()
        assertThat(memory.shouldShowWhatsNew(1, updated = true)).isTrue()
        memory.markWhatsNewSeen(1)
        assertThat(memory.shouldShowWhatsNew(1, updated = true)).isFalse()
        assertThat(memory.shouldShowWhatsNew(2, updated = true)).isTrue()
    }
}
