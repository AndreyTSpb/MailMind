package ru.mailmind.app.mail

object MessageIds {
    private const val SYNTHETIC_SUFFIX = "@mailmind.local"

    /**
     * Стабильный RFC Message-ID письма или null для синтетического идентификатора
     * (он строится из папки и UID и меняется при переносе).
     */
    fun stable(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value.endsWith(SYNTHETIC_SUFFIX)) return null
        return value
    }
}
