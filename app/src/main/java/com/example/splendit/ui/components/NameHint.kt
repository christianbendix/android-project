package com.example.splendit.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.splendit.R
import com.example.splendit.domain.GroupName
import com.example.splendit.ui.theme.Sw

/** Under a group name field: its length, and why saving is off when it is too long. */
@Composable
fun NameHint(tooLong: Boolean, counter: String) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        if (tooLong) {
            Text(
                stringResource(R.string.group_name_too_long, GroupName.MAX_LENGTH),
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Text(
            counter,
            fontSize = 11.5.sp,
            color = if (tooLong) MaterialTheme.colorScheme.error else Sw.colors.neutral500
        )
    }
}
