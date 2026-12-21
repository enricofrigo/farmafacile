package eu.frigo.farmafacile.domain.model

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class AppLanguage(val languageTag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    ITALIAN("it");

    companion object {
        fun fromTag(tag: String?): AppLanguage {
            val normalized = tag?.trim()?.lowercase().orEmpty()
            return when {
                normalized.startsWith("it") -> ITALIAN
                normalized.startsWith("en") -> ENGLISH
                else -> SYSTEM
            }
        }
    }
}
