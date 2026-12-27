package io.konektis.ems.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.model.Spare
import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.ui.theme.LocalEmsColors

/** Whether this is a good moment to start the laundry or the dishwasher. */
@Composable
fun SpareCard(spare: Spare) = when (spare) {
    is Spare.Known -> if (spare.enough) Enough(spare.watts) else Quiet(stringResource(R.string.spare_not_enough))
    Spare.Unknown -> Quiet(stringResource(R.string.spare_unknown))
}

@Composable
private fun Enough(watts: Int) {
    val scheme = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(scheme.primaryContainer, scheme.onPrimaryContainer)) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(32.dp))
            Column {
                Text(stringResource(R.string.spare_enough), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.spare_amount, formatWatts(watts)), fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun Quiet(text: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(text, fontSize = 14.sp, color = LocalEmsColors.current.idle, modifier = Modifier.padding(16.dp))
    }
}
