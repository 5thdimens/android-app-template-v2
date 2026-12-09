package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.template.uikit.theme.LocalAppSpacing

/** Full-screen loading state shared by features (UDF: Loading). */
@Composable
fun AppLoadingState(modifier: Modifier = Modifier, message: String? = null) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(LocalAppSpacing.current.lg)
            // Announce loading to accessibility services when the caller
            // provides a localised message (ui-kit hardcodes no copy).
            .then(
                if (message != null) {
                    Modifier.semantics { contentDescription = message }
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = LocalAppSpacing.current.md),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Full-screen empty state (UDF: Empty). */
@Composable
fun AppEmptyState(
    title: String,
    message: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(LocalAppSpacing.current.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = LocalAppSpacing.current.sm),
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction, modifier = Modifier.padding(top = LocalAppSpacing.current.md)) {
                Text(actionLabel)
            }
        }
    }
}

/** Inline error banner/card (UDF: ErrorBanner) — safe internal messages only, never stack traces. */
@Composable
fun AppErrorCard(
    message: String,
    onRetry: (() -> Unit)? = null,
    // No default label: callers must pass a localised string (ui-kit
    // components never hardcode user-visible copy).
    retryLabel: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.padding(LocalAppSpacing.current.md),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(modifier = Modifier.padding(LocalAppSpacing.current.md)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (onRetry != null) {
                Button(onClick = onRetry, modifier = Modifier.padding(top = LocalAppSpacing.current.sm)) {
                    Text(retryLabel)
                }
            }
        }
    }
}
