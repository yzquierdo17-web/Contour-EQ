package com.contour.eq.ui

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.contour.eq.billing.Pro

/** Shows [content] when Pro is unlocked; otherwise a short card that offers the unlock. */
@Composable
fun ProGate(title: String, icon: ImageVector, pitch: String, content: @Composable () -> Unit) {
    val unlocked by Pro.unlocked.collectAsStateWithLifecycle()
    if (unlocked) { content(); return }
    var sheet by remember { mutableStateOf(false) }
    SectionCard {
        IconTitle(icon, title) { ProBadge() }
        Text(pitch, color = TextDim, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        Button(onClick = { sheet = true }) {
            Icon(Icons.Filled.Lock, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Unlock with Contour Pro")
        }
    }
    if (sheet) ProSheet { sheet = false }
}

@Composable
fun ProBadge() {
    Surface(color = Accent.copy(alpha = 0.16f), shape = MaterialTheme.shapes.small) {
        Text("PRO", color = Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/** What Pro includes, the price, and the buy / restore buttons. */
@Composable
fun ProSheet(onDone: () -> Unit) {
    val context = LocalContext.current
    val store by Pro.store.collectAsStateWithLifecycle()
    val unlocked by Pro.unlocked.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { Pro.refresh() }
    LaunchedEffect(unlocked) { if (unlocked) { Toaster.show("Contour Pro unlocked. Thank you!"); onDone() } }
    AlertDialog(
        onDismissRequest = onDone,
        icon = { Icon(Icons.Filled.AutoAwesome, null, tint = Accent) },
        title = { Text("Contour Pro") },
        text = {
            Column {
                Text("One purchase, yours on every phone with your Google account. No subscription.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Pro.FEATURES.forEach { f ->
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.CheckCircle, null, tint = Accent, modifier = Modifier.size(18.dp).padding(top = 1.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(f, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("EQ, AutoEQ, per-device sound and the music player stay free.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                when (val s = store) {
                    is Pro.Store.Unavailable -> { Spacer(Modifier.height(8.dp)); Text("${tr("Not available right now:")} ${s.reason}", color = Warn, style = MaterialTheme.typography.bodySmall) }
                    Pro.Store.Pending -> { Spacer(Modifier.height(8.dp)); Text("Payment pending. Pro unlocks as soon as it goes through.", color = Warn, style = MaterialTheme.typography.bodySmall) }
                    else -> {}
                }
            }
        },
        confirmButton = {
            val s = store
            Button(enabled = s is Pro.Store.Ready, onClick = { (context as? Activity)?.let { Pro.buy(it) } }) {
                Text(if (s is Pro.Store.Ready && s.price.isNotBlank()) "${tr("Unlock for")} ${s.price}" else tr("Unlock"))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { Pro.refresh(); Toaster.show("Checking your purchases…") }) { Text("Restore") }
                TextButton(onClick = onDone) { Text("Not now") }
            }
        },
    )
}
