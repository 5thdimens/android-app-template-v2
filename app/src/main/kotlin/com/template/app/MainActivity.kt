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
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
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
 *
 * Entry decorators are passed EXPLICITLY: NavDisplay's default only installs
 * the saveable-state decorator. Without [rememberViewModelStoreNavEntryDecorator]
 * every `koinViewModel()` below resolves to the ACTIVITY's ViewModelStore, so
 * ViewModels (and their parameters/state) leak across back-stack entries:
 * opening photo B after A would reuse A's detail ViewModel, a deleted latch
 * would pop every later detail, and camera collectors would replay stale
 * one-shot state on re-entry. Entry-scoping (the decorator creates/clears a
 * ViewModelStore per entry) is the Nav3 contract for this integration — the
 * `lifecycle-viewmodel-navigation3` dependency exists for exactly this.
 *
 * Navigation callbacks are top-of-stack guarded: a double-tap must not push
 * duplicate entries, and pops only remove the entry they belong to.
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
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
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
                                onOpenCamera = {
                                    if (backStack.lastOrNull() != CameraRoute) {
                                        backStack.add(CameraRoute)
                                    }
                                },
                                onOpenDetail = { id ->
                                    val route = MediaDetailRoute(id)
                                    if (backStack.lastOrNull() != route) {
                                        backStack.add(route)
                                    }
                                },
                            )
                        }
                        entry<CameraRoute> {
                            CameraScreen(
                                viewModel = koinViewModel(),
                                onCaptured = { mediaId ->
                                    // Pop only OUR entry (a racing system-back
                                    // could have changed the top), then push
                                    // detail unless it is already on top.
                                    if (backStack.lastOrNull() == CameraRoute) {
                                        backStack.removeLastOrNull()
                                    }
                                    val route = MediaDetailRoute(mediaId)
                                    if (backStack.lastOrNull() != route) {
                                        backStack.add(route)
                                    }
                                },
                                onBack = {
                                    if (backStack.lastOrNull() == CameraRoute) {
                                        backStack.removeLastOrNull()
                                    }
                                },
                            )
                        }
                        entry<MediaDetailRoute> { route ->
                            MediaDetailScreen(
                                viewModel = koinViewModel(
                                    parameters = { parametersOf(route.mediaId) },
                                ),
                                onBack = {
                                    if (backStack.lastOrNull() is MediaDetailRoute) {
                                        backStack.removeLastOrNull()
                                    }
                                },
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
