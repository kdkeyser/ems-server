package io.konektis.ems.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import io.konektis.ems.EmsApplication
import io.konektis.ems.ui.theme.EmsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The phone's own icons at the top get the color that is readable on ours.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as EmsApplication
        setContent {
            EmsTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    EmsNavHost(app)
                }
            }
        }
    }
}
