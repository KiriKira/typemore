package dev.typemore.ime

import android.app.Application
import android.content.Context

class App : Application() { override fun onCreate() { super.onCreate(); Crash.init(this); words = this; Prefs.init(this) } }

private lateinit var words: Context
/** A text from the resources, in the language of the system, also where there is no context at hand. */
fun str(id: Int, vararg a: Any): String = if (a.isEmpty()) words.getString(id) else words.getString(id, *a)
/** The same for a text that depends on the number [n], which it is given as well. */
fun count(id: Int, n: Int): String = words.resources.getQuantityString(id, n, n)
/** What the system knows this app as; one that is only for trying out has another name. */
val appId: String get() = words.packageName
/** What stands in a row, such as names. */
fun List<String>.listed() = joinToString(str(R.string.sep_list))
