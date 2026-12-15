package com.contour.eq.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Repository
import kotlin.random.Random

private const val ROUNDS = 5

/** Which real profile "X" is in a round, and the score so far. */
class BlindTest(val a: EqProfile, val b: EqProfile, private val rnd: Random = Random.Default) {
    var round = 0; private set
    var aWins = 0; private set
    var xIsA = rnd.nextBoolean(); private set
    val done get() = round >= ROUNDS

    fun profileFor(x: Boolean) = if (x == xIsA) a else b

    /** Records a pick ("X" = true) and reshuffles for the next round. */
    fun pick(x: Boolean) {
        if (done) return
        if (profileFor(x).id == a.id) aWins++
        round++
        xIsA = rnd.nextBoolean()
    }

    val winner: EqProfile? get() = when { aWins * 2 > ROUNDS -> a; aWins * 2 < ROUNDS -> b; else -> null }
}

/**
 * Blind A/B: two profiles play as "X" and "Y", reshuffled every round, so you judge only
 * by ear. After five rounds it reveals which one you actually preferred.
 */
@Composable
fun BlindTestDialog(repo: Repository, onDone: () -> Unit) {
    val state = repo.state.value
    val all = remember { repo.allProfiles(state) }
    var a by remember { mutableStateOf(repo.activeProfile()) }
    var b by remember { mutableStateOf(all.firstOrNull { it.id != a.id } ?: a) }
    var test by remember { mutableStateOf<BlindTest?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var listening by remember { mutableStateOf<Boolean?>(null) } // true = X
    var picking by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(Unit) { onDispose { repo.setPreview(null) } }
    fun listen(x: Boolean) {
        val t = test ?: return
        listening = x
        repo.setPreview(t.profileFor(x).id)
    }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Blind A/B test") },
        text = {
            Column {
                val t = test
                if (tick < 0) return@Column // read so each pick redraws
                when {
                    t == null -> {
                        Text("Pick two sounds. They'll play as X and Y in random order, so only your ears decide.", color = TextDim)
                        Spacer(Modifier.height(12.dp))
                        listOf(0 to a, 1 to b).forEach { (i, p) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                Text(if (i == 0) "1" else "2", color = Accent, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(10.dp))
                                Text(p.name, Modifier.weight(1f))
                                DepthChip("Change", false, onClick = { picking = i })
                            }
                        }
                    }
                    !t.done -> {
                        Text("Round ${t.round + 1} of $ROUNDS", color = TextDim)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(true, false).forEach { x ->
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    DepthChip(if (x) "  X  " else "  Y  ", listening == x, onClick = { listen(x) })
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("Switch between X and Y while music plays. Which sounds better?", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DepthChip("X is better", false, onClick = { t.pick(true); listening = null; repo.setPreview(null); tick++ })
                            DepthChip("Y is better", false, onClick = { t.pick(false); listening = null; repo.setPreview(null); tick++ })
                        }
                    }
                    else -> {
                        val w = t.winner
                        Text(
                            if (w == null) "It's a tie" else w.name,
                            fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Accent,
                        )
                        Text(
                            "You chose ${t.a.name} ${t.aWins} of $ROUNDS times and ${t.b.name} ${ROUNDS - t.aWins} of $ROUNDS.",
                            color = TextDim,
                        )
                        if (w != null) {
                            Spacer(Modifier.height(10.dp))
                            DepthChip("Use ${w.name} on ${repo.currentDevice.value.name}", false, onClick = {
                                repo.assignDevice(repo.currentDevice.value.key, w.id); onDone()
                            })
                        }
                    }
                }
            }
        },
        confirmButton = {
            val t = test
            when {
                t == null -> TextButton(enabled = a.id != b.id, onClick = { test = BlindTest(a, b); listen(true) }) { Text("Start") }
                else -> TextButton(onClick = onDone) { Text(if (t.done) "Close" else "Stop") }
            }
        },
        dismissButton = { if (test == null) TextButton(onClick = onDone) { Text("Cancel") } },
    )

    picking?.let { i ->
        ProfilePickerDialog(
            "Profile ${i + 1}", all, if (i == 0) a.id else b.id,
            onPick = { id -> all.firstOrNull { it.id == id }?.let { if (i == 0) a = it else b = it }; picking = null },
            onDismiss = { picking = null },
        )
    }
}
