package com.example.splendit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.splendit.R
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.theme.Sw

/**
 * Where one of my writes has got to. The word is always shown, so the status never depends on
 * colour alone; screen readers get a full sentence. A failed item offers Retry.
 */
@Composable
fun SyncChip(status: SyncStatus, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val (label, description) = when (status) {
        SyncStatus.PENDING -> R.string.sync_pending to R.string.sync_pending_desc
        SyncStatus.SYNCED -> R.string.sync_synced to R.string.sync_synced_desc
        SyncStatus.FAILED -> R.string.sync_failed to R.string.sync_failed_desc
    }
    val describe = stringResource(description)
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            stringResource(label),
            fontSize = 10.5.sp,
            fontWeight = if (status == SyncStatus.FAILED) FontWeight.Medium else FontWeight.Normal,
            color = when (status) {
                SyncStatus.PENDING -> Sw.colors.neutral500
                SyncStatus.SYNCED -> Sw.colors.neutral600
                SyncStatus.FAILED -> Sw.colors.accent300
            },
            modifier = Modifier.semantics { contentDescription = describe }
        )
        if (status == SyncStatus.FAILED) {
            Text(
                stringResource(R.string.sync_retry),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = Sw.colors.accent100,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Sw.colors.accent800)
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

/** "Offline · last synced 14:05", above the content. Data below it is the cached copy. */
@Composable
fun OfflineBanner(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        fontSize = 12.sp,
        color = Sw.colors.neutral200,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Sw.colors.neutral800)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}
