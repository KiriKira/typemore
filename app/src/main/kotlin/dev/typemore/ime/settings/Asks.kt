package dev.typemore.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import dev.typemore.ime.R.string as S
import dev.typemore.ime.clip.Shots
import dev.typemore.ime.code.Codes
import dev.typemore.ime.str

// Permissions that only the user can give, asked for in the settings and in the guide alike.

fun Activity.appInfo() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

/** Says why codes need a page of the system's settings, and goes there. */
fun Activity.askForCodes() {
    val grey = Build.VERSION.SDK_INT >= 33; val ask = str(if (Codes.byAccess) S.codes_ask_access else S.codes_ask_listen, getString(S.app_name)) + if (grey) "\n\n" + str(S.codes_grey) else ""
    AlertDialog.Builder(this).setTitle(str(S.page_codes)).setMessage(ask).setPositiveButton(str(S.open_settings)) { _, _ -> startActivity(Codes.ask(this)) }.setNegativeButton(str(S.cancel), null)
        .apply { if (grey) setNeutralButton(str(S.app_info)) { _, _ -> startActivity(appInfo()) } }.show()
}

/** After the system's question about pictures was answered with less than what screenshots need. */
fun Activity.shotsRefused() {
    val part = Shots.partly(this); if (!part && shouldShowRequestPermissionRationale(Shots.permission)) { Toast.makeText(this, str(S.shots_denied), Toast.LENGTH_SHORT).show(); return }
    AlertDialog.Builder(this).setTitle(str(S.shots_title)).setMessage(str(if (part) S.shots_partly else S.shots_never)).setPositiveButton(str(S.open_settings)) { _, _ -> startActivity(appInfo()) }.setNegativeButton(str(S.cancel), null).show()
}
