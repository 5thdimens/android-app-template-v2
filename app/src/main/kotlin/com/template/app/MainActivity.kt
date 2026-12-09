package com.template.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.template.feature.media.CameraRoute
import com.template.feature.media.MediaDetailRoute
import com.template.feature.media.MediaHomeRoute
import com.template.feature.media.camera.CameraScreen
import com.template.feature.media.detail.MediaDetailScreen
import com.template.feature.media.home.MediaHomeScreen
import com.template.uikit.theme.AppTheme
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Shell host: Navigation3 back stack with feature entries.
 * Feature screens receive plain callbacks — navigation types stay in `:app`.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val backStack = rememberNavBackStack(MediaHomeRoute)

                NavDisplay(
                    backStack = backStack,
                    modifier = Modifier.fillMaxSize(),
                    onBack = {
                        // Never pop the root entry: an empty Nav3 back stack
                        // renders nothing instead of exiting the app.
                        if (backStack.size > 1) backStack.removeLastOrNull()
                    },
                    entryProvider = entryProvider {
                        entry<MediaHomeRoute> {
                            MediaHomeScreen(
                                viewModel = koinViewModel(),
                                onOpenCamera = { backStack.add(CameraRoute) },
                                onOpenDetail = { id -> backStack.add(MediaDetailRoute(id)) },
                            )
                        }
                        entry<CameraRoute> {
                            CameraScreen(
                                viewModel = koinViewModel(),
                                onCaptured = { mediaId ->
                                    backStack.removeLastOrNull()
                                    backStack.add(MediaDetailRoute(mediaId))
                                },
                                onBack = { backStack.removeLastOrNull() },
                            )
                        }
                        entry<MediaDetailRoute> { route ->
                            MediaDetailScreen(
                                viewModel = koinViewModel(
                                    parameters = { parametersOf(route.mediaId) },
                                ),
                                onBack = { backStack.removeLastOrNull() },
                            )
                        }
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ShellPreview() {
    AppTheme { Text("Template shell") }
}
