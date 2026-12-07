package com.harsh.pdfhinditranslator

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.harsh.pdfhinditranslator.pdf_reader.ReaderScreen
import com.harsh.pdfhinditranslator.ui.*

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        app.models.refreshAsync() // model may have finished (or been removed) while we were in the background
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainVm = viewModel()
            val st by vm.prefs.state.collectAsStateWithLifecycle()
            AppTheme(st.theme) {
                CompositionLocalProvider(LocalHaptics provides st.haptics) { AppRoot(vm) }
            }
        }
    }
}

@Composable
fun AppRoot(vm: MainVm) {
    val nav = rememberNavController()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.msg.collect { snack.showSnackbar(it) } }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Box(Modifier.fillMaxSize()) {
        NavHost(nav, startDestination = "home") {
            composable("home") { HomeScreen(vm, nav) }
            composable("options/{id}") { OptionsScreen(vm, nav, it.arguments?.getString("id") ?: "") }
            composable("progress/{id}") { ProgressScreen(vm, nav, it.arguments?.getString("id") ?: "") }
            composable("ocr/{id}") { OcrReviewScreen(vm, nav, it.arguments?.getString("id") ?: "") }
            composable("result/{id}") { ResultScreen(vm, nav, it.arguments?.getString("id") ?: "") }
            composable("reader/{id}/{which}") {
                ReaderScreen(vm, nav, it.arguments?.getString("id") ?: "", it.arguments?.getString("which") ?: "original")
            }
            composable("settings") { SettingsScreen(vm, nav) }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
