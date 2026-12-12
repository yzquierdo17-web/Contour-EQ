package com.contour.eq.pro

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.os.Process
import android.util.Log
import com.contour.eq.Diagnostics

/**
 * Silences the original audio of apps the Pro engine is processing, so you hear only the
 * processed copy. Android's capture taps each app's audio before its session effects, so a
 * -100 dB gain on the session mutes the speaker path but not the captured copy.
 */
class SessionMuter(
    private val context: Context,
    private val excludedPackages: () -> Set<String>,
    private val ownSessions: () -> Set<Int>,
) {
    private val muted = HashMap<Int, DynamicsProcessing>()
    /** Apps whose original we couldn't silence (they'd be heard twice: an echo). */
    var unmuted: List<String> = emptyList()
        private set
    /** uid -> package names, cached. */
    private val pkgCache = HashMap<Int, List<String>>()
    private val myUid = Process.myUid()

    /** Updates the muted set; returns the package names currently being processed. */
    fun tick(): List<String> {
        val players = AudioSessions.read()
        val excluded = excludedPackages()
        val own = ownSessions()
        val want = HashMap<Int, PlayerInfo>()
        for (p in players) {
            if (p.session <= 0 || p.uid == myUid || p.session in own) continue
            if (p.usage !in AudioSessions.CAPTURABLE || p.state == "released") continue
            if (packagesOf(p.uid).any { it in excluded }) continue
            want[p.session] = p
        }
        // release sessions that went away
        val gone = muted.keys - want.keys
        for (s in gone) muted.remove(s)?.let { release(it) }
        // mute new ones
        val failed = ArrayList<String>()
        for ((s, info) in want) {
            if (muted.containsKey(s)) {
                // another app's effect can take a session over; then it isn't muted anymore
                if (muted[s]?.hasControl() == false) failed += packagesOf(info.uid)
                continue
            }
            try {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2,
                    false, 0, false, 0, false, 0, false,
                ).build()
                val dp = DynamicsProcessing(Int.MAX_VALUE, s, cfg)
                dp.setInputGainAllChannelsTo(-100f)
                dp.setEnabled(true)
                muted[s] = dp
                if (!dp.hasControl()) failed += packagesOf(info.uid)
            } catch (e: Throwable) {
                Log.w("ContourPro", "Couldn't mute session $s", e)
                failed += packagesOf(info.uid)
            }
        }
        unmuted = failed.distinct()
        return want.values.filter { it.session in muted }.flatMap { packagesOf(it.uid) }.distinct()
    }

    fun releaseAll() {
        muted.values.forEach { release(it) }
        muted.clear()
    }

    private fun release(dp: DynamicsProcessing) {
        try { dp.setEnabled(false); dp.release() } catch (e: Throwable) { Diagnostics.nonFatal(context, "unmute", e) }
    }

    private fun packagesOf(uid: Int): List<String> = pkgCache.getOrPut(uid) {
        context.packageManager.getPackagesForUid(uid)?.toList() ?: emptyList()
    }
}
