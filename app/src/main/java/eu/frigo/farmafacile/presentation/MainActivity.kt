package eu.frigo.farmafacile.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import eu.frigo.farmafacile.data.repository.DefaultListInitializer
import eu.frigo.farmafacile.domain.model.ThemeMode
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.presentation.navigation.FarmaFacileNavGraph
import eu.frigo.farmafacile.presentation.navigation.Screen
import eu.frigo.farmafacile.presentation.theme.FarmaFacileTheme
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var defaultListInitializer: DefaultListInitializer

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Permission result handled
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Request POST_NOTIFICATIONS on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val themeMode by settingsRepository.getThemeMode()
                .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val dynamicColor by settingsRepository.isDynamicColorEnabled()
                .collectAsStateWithLifecycle(initialValue = true)
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            // Ensure first-launch default list exists and resolve start destination BEFORE mounting NavHost
            var startDestination by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                val defaultListId = defaultListInitializer.ensureInitializedAndResolveDefaultListId()
                startDestination = if (defaultListId != null) {
                    Screen.ListDetail.createRoute(defaultListId)
                } else {
                    Screen.Lists.route
                }
            }

            FarmaFacileTheme(darkTheme = darkTheme, dynamicColor = dynamicColor) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val resolvedStart = startDestination
                    if (resolvedStart != null) {
                        val navController = rememberNavController()
                        FarmaFacileNavGraph(
                            navController = navController,
                            startDestination = resolvedStart
                        )
                    }
                }
            }
        }
    }
}
