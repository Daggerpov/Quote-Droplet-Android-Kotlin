package com.danielagapov.quotedroplet.ui.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.danielagapov.quotedroplet.AppContainer
import com.danielagapov.quotedroplet.data.StoredFeedback
import com.danielagapov.quotedroplet.ui.LocalAppContainer
import com.danielagapov.quotedroplet.ui.community.formatDate
import com.danielagapov.quotedroplet.ui.components.BackTopBar
import com.danielagapov.quotedroplet.ui.components.EmptyState
import com.danielagapov.quotedroplet.ui.components.PageTitle
import com.danielagapov.quotedroplet.ui.components.PaletteCard
import com.danielagapov.quotedroplet.ui.components.ScreenBackground
import com.danielagapov.quotedroplet.ui.theme.LocalPalette
import kotlinx.coroutines.launch

class FeedbackHistoryViewModel(private val container: AppContainer) : ViewModel() {
    val items = container.feedbackStore.items

    var refreshing by mutableStateOf(false)
        private set
    var refreshFailed by mutableStateOf(false)
        private set

    /** The screen shows the change itself, so no notification is posted for what this refresh finds. */
    fun refresh() {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            refreshFailed = !container.feedbackHistory.refresh(notify = false)
            refreshing = false
        }
    }
}

/**
 * "Your feedback": what this device has sent, with each submission's status ("Received" or "Resolved") and the
 * resolution note. Shows the saved copy right away (so it works offline) and refreshes from the backend.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackHistoryScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: FeedbackHistoryViewModel = viewModel { FeedbackHistoryViewModel(container) }
    val items by vm.items.collectAsStateWithLifecycle()
    val palette = LocalPalette.current
    LaunchedEffect(Unit) { vm.refresh() }

    ScreenBackground {
        Scaffold(containerColor = Color.Transparent, topBar = { BackTopBar(onBack) }) { padding ->
            PullToRefreshBox(
                isRefreshing = vm.refreshing,
                onRefresh = vm::refresh,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item {
                        PageTitle("Your Feedback")
                        Text(
                            "Feedback you've sent from this device, and what came of it. I'll also notify you when one is resolved.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.secondaryText,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        if (vm.refreshFailed && items.isNotEmpty()) {
                            Text(
                                "Couldn't refresh. Showing what was saved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondaryText,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    if (items.isEmpty()) {
                        item {
                            EmptyState(
                                icon = Icons.Outlined.Inbox,
                                title = "Nothing sent yet",
                                message = "Feedback you send from About > Send Feedback will show up here, along with when it's been looked at.",
                            )
                        }
                    } else {
                        items(items, key = { it.token }) { FeedbackCard(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedbackCard(item: StoredFeedback) {
    val palette = LocalPalette.current
    PaletteCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.type.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.2.sp,
                color = palette.accent,
            )
            Spacer(Modifier.weight(1f))
            Text(formatDate(item.createdAt), style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        }
        Text(
            item.text,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.text,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp),
        )
        StatusChip(item.isResolved, Modifier.padding(top = 12.dp))
        val note = item.resolutionNote
        if (item.isResolved && note != null) {
            Column(
                Modifier
                    .padding(top = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.raised)
                    .padding(12.dp),
            ) {
                Text(
                    "WHAT CHANGED",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.2.sp,
                    color = palette.secondaryText,
                )
                Text(note, style = MaterialTheme.typography.bodyMedium, color = palette.text, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun StatusChip(resolved: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val content = if (resolved) palette.onAccent else palette.accent
    Row(
        modifier
            .clip(CircleShape)
            .background(if (resolved) palette.accent else palette.accent.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            if (resolved) Icons.Outlined.CheckCircle else Icons.Outlined.Inbox,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(15.dp),
        )
        Text(if (resolved) "Resolved" else "Received", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = content)
    }
}
