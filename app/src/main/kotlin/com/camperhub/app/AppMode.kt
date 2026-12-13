package com.camperhub.app

import android.content.Context

internal object AppMode {
    private const val PREFERENCES = "app_mode"
    private const val COMPANION = "companion"

    fun isCompanion(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(COMPANION, false)

    fun setCompanion(context: Context, enabled: Boolean) {
        check(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean(COMPANION, enabled).commit()) { "Could not save app mode" }
    }
}
