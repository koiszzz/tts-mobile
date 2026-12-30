package com.voicebox.tts

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.voicebox.tts.ui.components.AppTab
import com.voicebox.tts.ui.components.VoiceBoxBottomBar
import com.voicebox.tts.ui.screens.HomeScreen
import com.voicebox.tts.ui.screens.ModelDetailScreen
import com.voicebox.tts.ui.screens.ModelsHubScreen
import com.voicebox.tts.ui.screens.SettingsScreen
import com.voicebox.tts.ui.screens.ShareServerScreen
import com.voicebox.tts.ui.screens.SystemTtsSetupScreen
import com.voicebox.tts.ui.theme.VoiceBoxTheme
import com.voicebox.tts.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val initialTarget = intent?.getStringExtra("navigate_to")

        setContent {
            VoiceBoxTheme {
                VoiceBoxAppRoot(initialTarget = initialTarget)
            }
        }
    }
}

@Composable
private fun VoiceBoxAppRoot(
    initialTarget: String? = null,
    viewModel: MainViewModel = viewModel()
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    val showBottomBar = currentRoute in AppTab.entries.map { it.route }

    LaunchedEffect(Unit) {
        viewModel.toastMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(initialTarget) {
        when (initialTarget) {
            "models" -> navController.navigate(AppTab.MODELS.route) { launchSingleTop = true }
            "share" -> navController.navigate(AppTab.SHARE.route) { launchSingleTop = true }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                VoiceBoxBottomBar(
                    currentRoute = currentRoute,
                    onSelect = { tab ->
                        navController.navigate(tab.route) {
                            popUpTo(AppTab.HOME.route) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            NavHost(
                navController = navController,
                startDestination = AppTab.HOME.route
            ) {
                composable(AppTab.HOME.route) {
                    HomeScreen(
                        viewModel = viewModel,
                        onOpenModels = {
                            navController.navigate(AppTab.MODELS.route) { launchSingleTop = true }
                        },
                        onOpenShare = {
                            navController.navigate(AppTab.SHARE.route) { launchSingleTop = true }
                        },
                        onOpenSystemSetup = {
                            navController.navigate("system-tts-setup")
                        }
                    )
                }

                composable(AppTab.MODELS.route) {
                    ModelsHubScreen(
                        viewModel = viewModel,
                        onOpenModelDetail = { modelId ->
                            navController.navigate("model-detail/${Uri.encode(modelId)}")
                        }
                    )
                }

                composable(
                    route = "model-detail/{modelId}",
                    arguments = listOf(navArgument("modelId") { type = NavType.StringType })
                ) { entry ->
                    val rawId = entry.arguments?.getString("modelId") ?: "kokoro-82m"
                    ModelDetailScreen(
                        modelId = Uri.decode(rawId),
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                        onOpenSystemSetup = { navController.navigate("system-tts-setup") }
                    )
                }

                composable(AppTab.SHARE.route) {
                    ShareServerScreen(viewModel = viewModel)
                }

                composable("system-tts-setup") {
                    SystemTtsSetupScreen(
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() }
                    )
                }

                composable(AppTab.SETTINGS.route) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onOpenSystemSetup = { navController.navigate("system-tts-setup") }
                    )
                }
            }
        }
    }
}
