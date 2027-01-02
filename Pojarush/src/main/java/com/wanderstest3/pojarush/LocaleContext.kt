package com.wanderstest3.pojarush

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** [base] in the language the player chose. */
fun Locales.wrap(base: Context): Context {
    val tag = saved(base)
    if (tag.isEmpty()) return base
    val locale = Locale.forLanguageTag(tag)
    Locale.setDefault(locale)
    val config = Configuration(base.resources.configuration)
    config.setLocale(locale)
    config.setLayoutDirection(locale)
    return base.createConfigurationContext(config)
}
