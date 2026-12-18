package com.danielagapov.quotedroplet.ui.quote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danielagapov.quotedroplet.data.Quote
import com.danielagapov.quotedroplet.data.isAuthorValid
import com.danielagapov.quotedroplet.ui.LocalAppContainer
import com.danielagapov.quotedroplet.ui.components.BackTopBar
import com.danielagapov.quotedroplet.ui.components.OutlinedActionButton
import com.danielagapov.quotedroplet.ui.components.PageTitle
import com.danielagapov.quotedroplet.ui.components.PaletteCard
import com.danielagapov.quotedroplet.ui.components.QuoteCard
import com.danielagapov.quotedroplet.ui.components.ScreenBackground
import com.danielagapov.quotedroplet.ui.theme.LocalPalette

/** One quote on its own page, with its details (opened by tapping a quote notification; QuoteDetailView in the iOS app). */
@Composable
fun QuoteScreen(quote: Quote, onBack: () -> Unit, onOpenAuthor: (String) -> Unit) {
    val container = LocalAppContainer.current
    val likeCounts by container.repository.likeCounts.collectAsStateWithLifecycle()
    // The notification only carries the text, so fetch the current like count
    LaunchedEffect(quote.id) { if (!quote.isCustom && quote.id > 0) container.repository.refreshLikeCounts(listOf(quote.id)) }

    ScreenBackground {
        Scaffold(containerColor = Color.Transparent, topBar = { BackTopBar(onBack) }) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item { PageTitle("Your quote", eyebrow = "From your notification") }
                item { QuoteCard(quote, onAuthorClick = onOpenAuthor) }
                item {
                    PaletteCard(padding = 20.dp) {
                        DetailRow("Category", categoryName(quote))
                        if (!quote.isCustom) {
                            val likes = likeCounts[quote.id] ?: quote.likes ?: 0
                            DetailRow("Likes", "$likes")
                        }
                        if (isAuthorValid(quote.author)) DetailRow("Author", quote.author.orEmpty().trim())
                    }
                }
                if (isAuthorValid(quote.author) && !quote.isCustom) {
                    item {
                        val author = quote.author.orEmpty().trim()
                        OutlinedActionButton(
                            text = "More quotes by $author",
                            icon = Icons.Filled.Person,
                            onClick = { onOpenAuthor(author) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

private fun categoryName(quote: Quote): String =
    quote.classification?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() } ?: "Unknown"

@Composable
private fun DetailRow(label: String, value: String) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.secondaryText)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.text,
            modifier = Modifier.padding(start = 16.dp).weight(1f, fill = false),
        )
    }
}
