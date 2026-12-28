package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.VoxDubViewModel
import com.example.ui.navigation.VoxDubApp
import com.example.ui.theme.VoxDubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as VoxDubApplication
        setContent {
            val viewModel: VoxDubViewModel = viewModel(
                factory = VoxDubViewModel.Factory(app.container)
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            VoxDubTheme(darkTheme = uiState.settings.darkTheme) {
                VoxDubApp(state = uiState, viewModel = viewModel)
            }
        }
    }
}
