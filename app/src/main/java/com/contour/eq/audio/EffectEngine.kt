package com.contour.eq.audio

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Virtualizer
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Repository
import com.contour.eq.dsp.CurveBuilder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * Owns one DynamicsProcessing chain (input gain/balance -> 96-band EQ -> limiter)
 * per audio session, plus an optional Virtualizer.
 *
 * Android routes the *output* of these effects to whatever device is active —
 * Bluetooth, USB DAC or the 3.5 mm jack — so the same engine covers all three;
 * the service just swaps in the right profile when the route changes.
 */
class EffectEngine(private val repo: Repository) {

    private class Chain(
        val session: Int,
        val owner: String,
        var dp: DynamicsProcessing,
        var virtualizer: Virtualizer?,
    )

    private val chains = LinkedHashMap<Int, Chain>()
    private val main = Handler(Looper.getMainLooper())

    private var lastProfile: EqProfile? = null
    private var lastVolume = 1.0
    private var lastEnabled = true

    /** Curve currently loaded in the processors (mid-glide values included). */
    private var shown: CurveBuilder.Result? = null
    private val rampThread = HandlerThread("ContourGlide").apply { start() }
    private val ramp = Handler(rampThread.looper)
    private var rampToken = 0

    @Synchronized
    fun attach(session: Int, owner: String): Boolean {
        if (session < 0 || chains.containsKey(session)) return chains.containsKey(session)
        return try {
            val dp = createProcessor(session)
            val virt = createVirtualizer(session)
            val chain = Chain(session, owner, dp, virt)
            chains[session] = chain
            lastProfile?.let { p ->
                val c = shown ?: CurveBuilder.build(p, lastVolume)
                // Attaching the global mix changes which chains should process: refresh all.
                if (session == GLOBAL_SESSION) chains.values.forEach { applyTo(it, p, lastEnabled, c) }
                else applyTo(chain, p, lastEnabled, c)
            }
            publish()
            true
        } catch (e: Throwable) {
            Log.w(TAG, "attach($session, $owner) failed", e)
            if (session == GLOBAL_SESSION) {
                repo.updateStatus { it.copy(globalAttached = false, globalError = e.message ?: e.javaClass.simpleName) }
            }
            false
        }
    }

    @Synchronized
    fun detach(session: Int) {
        chains.remove(session)?.let { releaseChain(it) }
        // Global mix gone: app sessions take over processing their own audio.
        if (session == GLOBAL_SESSION) lastProfile?.let { p ->
            val c = shown ?: CurveBuilder.build(p, lastVolume)
            chains.values.forEach { applyTo(it, p, lastEnabled, c) }
        }
        publish()
    }

    /**
     * Audio from an app session also flows through the global mix, so processing both
     * would apply the EQ twice. While the global mix is attached, app sessions stand by.
     */
    private fun shouldProcess(chain: Chain) =
        chain.session == GLOBAL_SESSION || !chains.containsKey(GLOBAL_SESSION)

    @Synchronized
    fun isAttached(session: Int) = chains.containsKey(session)

    /**
     * Push a profile to every attached session. Small changes (a slider drag) apply
     * instantly; big jumps (new device, new preset, AutoEQ on/off) glide over ~250 ms
     * so there's no audible step or click.
     */
    @Synchronized
    fun apply(profile: EqProfile, volumeFraction: Double, enabled: Boolean) {
        lastProfile = profile
        lastVolume = volumeFraction
        lastEnabled = enabled
        val target = CurveBuilder.build(profile, volumeFraction)
        val from = shown
        val token = ++rampToken
        ramp.removeCallbacksAndMessages(null)
        if (enabled && from != null && isBigJump(from, target)) {
            for (step in 1..GLIDE_STEPS) {
                ramp.postDelayed({ glideStep(token, profile, from, target, step) }, (step - 1) * GLIDE_STEP_MS)
            }
        } else {
            shown = target
            chains.values.forEach { applyTo(it, profile, enabled, target) }
        }
    }

    @Synchronized
    private fun glideStep(token: Int, profile: EqProfile, from: CurveBuilder.Result, to: CurveBuilder.Result, step: Int) {
        if (token != rampToken) return
        val t = step.toFloat() / GLIDE_STEPS
        val e = t * t * (3 - 2 * t) // smoothstep
        val c = if (step == GLIDE_STEPS) to else lerp(from, to, e)
        shown = c
        chains.values.forEach { applyTo(it, profile, true, c) }
    }

    private fun isBigJump(a: CurveBuilder.Result, b: CurveBuilder.Result): Boolean {
        if (kotlin.math.abs(a.preampDb - b.preampDb) > 1.5f) return true
        for (i in a.bandGainsL.indices) {
            if (kotlin.math.abs(a.bandGainsL[i] - b.bandGainsL[i]) > 1.5f) return true
            if (kotlin.math.abs(a.bandGainsR[i] - b.bandGainsR[i]) > 1.5f) return true
        }
        return false
    }

    private fun lerp(a: CurveBuilder.Result, b: CurveBuilder.Result, t: Float) = CurveBuilder.Result(
        FloatArray(a.bandGainsL.size) { a.bandGainsL[it] + (b.bandGainsL[it] - a.bandGainsL[it]) * t },
        FloatArray(a.bandGainsR.size) { a.bandGainsR[it] + (b.bandGainsR[it] - a.bandGainsR[it]) * t },
        a.preampDb + (b.preampDb - a.preampDb) * t,
        b.peakDb,
    )

    /** Let go of every session (the Pro engine is taking over) but stay usable. */
    @Synchronized
    fun detachAll() {
        ramp.removeCallbacksAndMessages(null)
        chains.values.forEach { releaseChain(it) }
        chains.clear()
        publish()
    }

    @Synchronized
    fun releaseAll() {
        ramp.removeCallbacksAndMessages(null)
        rampThread.quitSafely()
        chains.values.forEach { releaseChain(it) }
        chains.clear()
        publish()
    }

    // ---------------------------------------------------------------------

    private fun createProcessor(session: Int): DynamicsProcessing {
        val n = CurveBuilder.BAND_COUNT
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNELS,
            false, 0, // pre-EQ unused
            true, MBC_BANDS, // compressor: volume leveler + bass enhancer
            true, n,  // post-EQ: our curve
            true,     // limiter
        ).setPreferredFrameDuration(10f).build()

        config.setMbcBandAllChannelsTo(0, mbcBand(false, MBC_SPLIT_HZ, 1f, 0f))
        config.setMbcBandAllChannelsTo(1, mbcBand(false, 20000f, 1f, 0f))
        for (i in 0 until n) {
            config.setPostEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, CurveBuilder.bandCutoffs[i], 0f))
        }
        val dp = DynamicsProcessing(PRIORITY, session, config)
        dp.setControlStatusListener { _, granted ->
            if (!granted) {
                Log.i(TAG, "Lost control of session $session, another EQ took over; retrying")
                main.postDelayed({ reclaim(session) }, 1500)
            }
        }
        dp.setEnabled(true)
        return dp
    }

    private fun createVirtualizer(session: Int): Virtualizer? = try {
        Virtualizer(PRIORITY, session).also {
            if (!it.strengthSupported) repo.updateStatus { s -> s.copy(virtualizerSupported = false) }
        }
    } catch (e: Throwable) {
        repo.updateStatus { s -> s.copy(virtualizerSupported = false) }
        null
    }

    @Synchronized
    private fun reclaim(session: Int) {
        if (com.contour.eq.pro.ProEngineService.running) return // Pro engine owns sessions now
        val chain = chains[session] ?: return
        if (chain.dp.hasControl()) return
        try {
            releaseChain(chain)
            chain.dp = createProcessor(session)
            chain.virtualizer = createVirtualizer(session)
            lastProfile?.let { applyTo(chain, it, lastEnabled, shown ?: CurveBuilder.build(it, lastVolume)) }
        } catch (e: Throwable) {
            Log.w(TAG, "reclaim($session) failed", e)
            chains.remove(session)
            publish()
        }
    }

    private fun applyTo(chain: Chain, profile: EqProfile, enabled: Boolean, curve: CurveBuilder.Result) {
        val dp = chain.dp
        try {
            if (!enabled || !shouldProcess(chain)) {
                dp.setEnabled(false)
                chain.virtualizer?.setEnabled(false)
                return
            }

            // 1) Preamp + balance
            val (leftTrim, rightTrim) = balanceTrims(profile.balance)
            dp.setInputGainbyChannel(0, curve.preampDb + leftTrim)
            dp.setInputGainbyChannel(1, curve.preampDb + rightTrim)

            // 2) Compressor: leveler (both bands) and bass enhancer (low band)
            dp.setMbcAllChannelsTo(buildMbc(profile))

            // 3) The EQ curve, per ear so hearing-test corrections can differ L/R
            dp.setPostEqByChannelIndex(0, buildEq(curve.bandGainsL))
            dp.setPostEqByChannelIndex(1, buildEq(curve.bandGainsR))

            // 4) Brick-wall-ish limiter so boosts never clip
            dp.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(
                    true, profile.limiterEnabled, 0,
                    1f,    // attack ms
                    60f,   // release ms
                    10f,   // ratio
                    profile.limiterThresholdDb.toFloat(),
                    0f,    // post gain
                )
            )
            dp.setEnabled(true)

            // 5) Virtualizer / spatial
            chain.virtualizer?.let { v ->
                val strength = profile.virtualizerStrength.coerceIn(0, 1000)
                if (strength > 0 && v.strengthSupported) {
                    v.setStrength(strength.toShort())
                    v.setEnabled(true)
                } else {
                    v.setEnabled(false)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "apply to session ${chain.session} failed", e)
        }
    }

    private fun buildEq(gains: FloatArray): DynamicsProcessing.Eq {
        val eq = DynamicsProcessing.Eq(true, true, CurveBuilder.BAND_COUNT)
        for (i in 0 until CurveBuilder.BAND_COUNT) {
            eq.setBand(i, DynamicsProcessing.EqBand(true, CurveBuilder.bandCutoffs[i], gains[i]))
        }
        return eq
    }

    private fun buildMbc(p: EqProfile): DynamicsProcessing.Mbc {
        val lev = if (p.leveler) p.levelerStrength.coerceIn(0.0, 1.0).toFloat() else 0f
        val bass = p.bassEnhancer.coerceIn(0.0, 1.0).toFloat()
        val on = lev > 0f || bass > 0f
        val mbc = DynamicsProcessing.Mbc(true, on, MBC_BANDS)
        // Low band: leveler + bass enhancer compression with make-up gain = sustained punch.
        val lowRatio = maxOf(1f + 3f * lev, 1f + 3f * bass)
        mbc.setBand(0, mbcBand(on, MBC_SPLIT_HZ, lowRatio, 4f * lev + 4f * bass, attack = if (bass > 0f) 10f else 20f))
        // Everything above: leveler only.
        mbc.setBand(1, mbcBand(on, 20000f, 1f + 3f * lev, 4f * lev))
        return mbc
    }

    private fun mbcBand(
        enabled: Boolean, cutoff: Float, ratio: Float, makeupDb: Float,
        attack: Float = 20f, release: Float = 250f,
    ) = DynamicsProcessing.MbcBand(
        enabled, cutoff, attack, release,
        ratio,
        -28f,   // threshold dB
        6f,     // knee
        -90f,   // noise gate off
        1f,     // expander off
        0f,     // pre-gain
        makeupDb,
    )

    /** Returns (left dB, right dB) attenuation for a -1..1 balance. */
    private fun balanceTrims(balance: Double): Pair<Float, Float> {
        val b = balance.coerceIn(-1.0, 1.0)
        val att = if (abs(b) < 1e-3) 0.0 else max(-60.0, 20 * log10(1.0 - abs(b)))
        return if (b > 0) att.toFloat() to 0f else 0f to att.toFloat()
    }

    private fun releaseChain(c: Chain) {
        try { c.dp.setEnabled(false); c.dp.release() } catch (_: Throwable) {}
        try { c.virtualizer?.release() } catch (_: Throwable) {}
    }

    private fun publish() {
        val snapshot = chains.values.associate { it.session to it.owner }
        repo.updateStatus {
            it.copy(
                sessions = snapshot.filterKeys { k -> k != GLOBAL_SESSION },
                globalAttached = snapshot.containsKey(GLOBAL_SESSION),
                globalError = if (snapshot.containsKey(GLOBAL_SESSION)) null else it.globalError,
            )
        }
    }

    companion object {
        private const val TAG = "ContourEngine"
        const val GLOBAL_SESSION = 0
        private const val CHANNELS = 2
        private const val MBC_BANDS = 2
        private const val GLIDE_STEPS = 9
        private const val GLIDE_STEP_MS = 28L
        private const val MBC_SPLIT_HZ = 160f
        private const val PRIORITY = Int.MAX_VALUE
    }
}
