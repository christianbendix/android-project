package com.example.splendit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.splendit.R
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.theme.Sw

/**
 * Where one of my writes has got to. The word is always shown, so the status never depends on
 * colour alone; screen readers get a full sentence. Anything the others can't see yet stands out
 * and says so: in the user tests a small "Pending" was missed, and it could be read as a friend
 * who had not paid. A failed item offers Retry.
 */
@Composable
fun SyncChip(status: SyncStatus, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val (label, description) = when (status) {
        SyncStatus.PENDING -> R.string.sync_pending to R.string.sync_pending_desc
        SyncStatus.SYNCED -> R.string.sync_synced to R.string.sync_synced_desc
        SyncStatus.FAILED -> R.string.sync_failed to R.string.sync_failed_desc
    }
    val describe = stringResource(description)
    val unsent = status != SyncStatus.SYNCED
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            stringResource(label),
            fontSize = 12.sp,
            fontWeight = if (unsent) FontWeight.Medium else FontWeight.Normal,
            color = if (unsent) Sw.colors.background else Sw.colors.neutral500,
            modifier = Modifier
                .semantics { contentDescription = describe }
                .then(
                    if (unsent) {
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Sw.colors.neutral200)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    } else {
                        Modifier
                    }
                )
        )
        if (unsent) {
            Text(
                stringResource(R.string.sync_not_visible),
                fontSize = 12.sp,
                color = Sw.colors.neutral300
            )
        }
        if (status == SyncStatus.FAILED) {
            Text(
                stringResource(R.string.sync_retry),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Sw.colors.accent100,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Sw.colors.accent800)
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

/**
 * "Offline · last synced 14:05" and what that means for new expenses, above the content. Data
 * below it is the cached copy. Dark on light (and the reverse) so it is not mistaken for a card.
 */
@Composable
fun OfflineBanner(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Sw.colors.neutral200)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Sw.colors.background
        )
        Text(
            stringResource(R.string.offline_explainer),
            fontSize = 12.5.sp,
            color = Sw.colors.background
        )
    }
}
