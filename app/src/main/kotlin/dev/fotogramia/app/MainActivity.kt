package dev.fotogramia.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import dev.fotogramia.core.designsystem.FotogramiaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FotogramiaTheme {
                // Surface fija el color de contenido del tema para todo el texto de la pantalla.
                Surface(color = MaterialTheme.colorScheme.background) {
                    CapabilitiesScreen()
                }
            }
        }
    }
}
