package com.contour.eq.service

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.contour.eq.R
import com.contour.eq.data.AppState
import com.contour.eq.data.Presets
import com.contour.eq.data.Repository
import com.contour.eq.ui.MainActivity
import com.contour.eq.ui.tr

/** Long-press the app icon: your favorite profiles (up to 3) and Music. */
object Shortcuts {
    const val ACTION_USE_PROFILE = "com.contour.eq.USE_PROFILE"
    const val EXTRA_PROFILE = "profile"
    private var lastKey: String? = null

    fun update(context: Context, s: AppState) {
        val repo = Repository.get(context)
        val favs = (s.favorites.toList().mapNotNull { id -> repo.allProfiles(s).firstOrNull { it.id == id } }
            .ifEmpty { listOfNotNull(Presets.all.firstOrNull { it.id == "preset.vshape" }, Presets.all.firstOrNull { it.id == "preset.late_night" }) })
            .take(3)
        val key = favs.joinToString { it.id + it.name } + com.contour.eq.ui.I18n.lang
        if (key == lastKey) return
        lastKey = key
        val list = favs.mapIndexed { i, p ->
            ShortcutInfoCompat.Builder(context, "profile_$i")
                .setShortLabel(p.name.take(24)).setLongLabel("${tr("Use")} ${p.name}".take(40))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_eq_glyph))
                .setIntent(Intent(context, MainActivity::class.java).setAction(ACTION_USE_PROFILE).putExtra(EXTRA_PROFILE, p.id))
                .setRank(i).build()
        } + ShortcutInfoCompat.Builder(context, "music")
            .setShortLabel(tr("Music")).setLongLabel(tr("Contour Player"))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_eq_glyph))
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MUSIC))
            .setRank(favs.size).build()
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, list) }
    }
}
