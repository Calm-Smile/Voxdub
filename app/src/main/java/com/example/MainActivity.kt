package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.VoxDubViewModel
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.navigation.VoxDubApp
import com.example.ui.theme.VoxDubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Configure Firebase App Check with launch intent before any UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        val app = application as VoxDubApplication
        setContent {
            val viewModel: VoxDubViewModel = viewModel(
                factory = VoxDubViewModel.Factory(app.container)
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isArabicUi = uiState.settings.appLanguage == "ar"
            val strings = if (isArabicUi) ArabicStrings else EnglishStrings
            val direction = if (isArabicUi) LayoutDirection.Rtl else LayoutDirection.Ltr

            CompositionLocalProvider(
                LocalAppStrings provides strings,
                LocalLayoutDirection provides direction,
            ) {
                VoxDubTheme(darkTheme = uiState.settings.darkTheme) {
                    VoxDubApp(state = uiState, viewModel = viewModel)
                }
            }
        }
    }
}
