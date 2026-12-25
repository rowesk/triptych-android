package info.rowesk.triptych

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The number gives the manual selection its order, including at large type.
@Composable internal fun Badge(text: String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(text, modifier.background(colors.secondaryContainer, CircleShape)
        .border(1.dp, colors.onSecondaryContainer, CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
        color = colors.onSecondaryContainer, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = Bold,
        softWrap = false)
}
