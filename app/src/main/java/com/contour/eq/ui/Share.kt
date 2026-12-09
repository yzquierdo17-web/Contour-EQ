package com.contour.eq.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Repository
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Renders [text] as a QR code bitmap (black on white, small margin). */
fun qrBitmap(text: String, size: Int = 720): Bitmap {
    val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L)
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
}

/** Shows a profile as a QR code plus a shareable link. */
@Composable
fun ShareProfileDialog(profile: EqProfile, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val link = remember(profile) { Repository.encodeShare(profile) }
    val qr = remember(link) { runCatching { qrBitmap(link) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share ${profile.name}") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (qr != null) {
                    Box(Modifier.background(Color.White, RoundedCornerShape(16.dp)).padding(10.dp)) {
                        Image(qr.asImageBitmap(), "QR code for ${profile.name}", Modifier.size(240.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Scan with Contour EQ on another phone (Profiles → Scan), or send the link.",
                        color = TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text("This profile is too big for a QR code. Send the link instead.", color = TextDim)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Contour EQ profile: ${profile.name}")
                    .putExtra(Intent.EXTRA_TEXT, "${profile.name} for Contour EQ:\n$link")
                context.startActivity(Intent.createChooser(send, "Share ${profile.name}"))
            }) { Text("Send link") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Confirms importing a profile someone shared. */
@Composable
fun ImportSharedDialog(text: String, repo: Repository, onDone: () -> Unit) {
    val parsed = remember(text) { runCatching { Repository.decodeShare(text) } }
    val profile = parsed.getOrNull()
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (profile != null) "Add shared profile?" else "Not a Contour EQ code") },
        text = {
            if (profile != null) {
                Column {
                    Text(profile.name, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    CurveGraph(profile, 1.0)
                }
            } else {
                Text("That link or QR code doesn't contain a Contour EQ profile.", color = TextDim)
            }
        },
        confirmButton = {
            if (profile != null) TextButton(onClick = { repo.addProfile(profile, assignToCurrent = true); onDone() }) { Text("Add & use") }
            else TextButton(onClick = onDone) { Text("OK") }
        },
        dismissButton = { if (profile != null) TextButton(onClick = onDone) { Text("Cancel") } },
    )
}
