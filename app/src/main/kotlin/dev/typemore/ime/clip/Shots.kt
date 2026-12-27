package dev.typemore.ime.clip

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.provider.MediaStore
import android.util.Log
import dev.typemore.ime.Prefs

/** Notices new screenshots. Looks at nothing else among the pictures, and at none from before it was turned on. */
class Shots(private val ctx: Context, private val io: Handler, private val found: (Uri, String) -> Unit) {
    private val look = Runnable { try { look() } catch (e: Exception) { Log.w("Typemore", "screenshots", e) } }
    /** A new picture is announced several times while it is being written. */
    private val observer = object : ContentObserver(io) { override fun onChange(self: Boolean) { io.removeCallbacks(look); io.postDelayed(look, 250) } }
    @Volatile private var on = false
    /** Call again whenever the setting or the permission may have changed. */
    fun set(want: Boolean) {
        val now = want && allowed(ctx); if (now == on) return; on = now
        if (!now) { ctx.contentResolver.unregisterContentObserver(observer); io.removeCallbacks(look); return }
        if (Prefs.shotSec == 0L) Prefs.shotSec = ClipStore.now() / 1000
        ctx.contentResolver.registerContentObserver(ALL, true, observer); io.post(look)
    }
    private fun look() {
        if (!on) return; val sec = Prefs.shotSec; val id = Prefs.shotId; val since = maxOf(sec, ClipStore.now() / 1000 - Prefs.clipBrief * 60L)
        val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DISPLAY_NAME)
        val new = ArrayList<Pair<Uri, String>>(); var last = sec to id
        ctx.contentResolver.query(ALL, cols, "${cols[1]}>=? AND ${MediaStore.Images.Media.IS_PENDING}=0", arrayOf(since.toString()), "${cols[1]}, ${cols[0]}")?.use { c -> while (c.moveToNext()) {
            val i = c.getLong(0); val t = c.getLong(1); if (t < sec || t == sec && i <= id) continue; last = t to i
            if (shot(c.getString(3) ?: "", c.getString(4) ?: "")) new += ContentUris.withAppendedId(ALL, i) to (c.getString(2) ?: "image/png")
        } }
        if (last != sec to id) { Prefs.shotSec = last.first; Prefs.shotId = last.second }; for ((u, m) in new.takeLast(5)) found(u, m)
    }

    companion object {
        private val ALL: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        private val NAMES = Regex("screen[ _-]?shot|截图|截屏|截圖|螢幕擷取|スクリーンショット", RegexOption.IGNORE_CASE)
        internal fun shot(path: String, name: String) = NAMES.containsMatchIn(path) || NAMES.containsMatchIn(name)
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        /** What to ask for. Naming the second one makes Android 14 tell us when only some pictures were allowed. */
        val ask = if (Build.VERSION.SDK_INT >= 34) arrayOf(permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else arrayOf(permission)
        /** From now on, whatever was switched off in between. */
        fun begin(c: Context) { Prefs.clip = true; Prefs.clipImages = true; Prefs.clipShots = true; Prefs.shotSec = ClipStore.now() / 1000; ClipStore.get(c).watch() }
        fun allowed(c: Context) = c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        /** Only pictures picked by hand may be seen, which never includes a new one. */
        fun partly(c: Context) = Build.VERSION.SDK_INT >= 34 && !allowed(c) && c.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    }
}
