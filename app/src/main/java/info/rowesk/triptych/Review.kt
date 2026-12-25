package info.rowesk.triptych

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun Badge(text: String, modifier: Modifier, selected: Boolean = true) {
    Text(text, modifier.clip(CircleShape).background(if (selected) Blue else Color(0xd0141414))
        .padding(horizontal = 9.dp, vertical = 4.dp),
        color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
        fontSize = 12.sp, lineHeight = 17.sp, fontWeight = Bold)
}
