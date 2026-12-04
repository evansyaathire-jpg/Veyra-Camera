package com.veyra.camera

/** Bahasa aplikasi: Inggris (default) atau Indonesia. */
object Lang {
    @Volatile var indo: Boolean = false
}

fun tr(en: String, id: String): String = if (Lang.indo) id else en
