package com.gastos.domain.model

enum class ProfileMode {
    AUTONOMO,
    PERSONAL
}

enum class UserProfileMode {
    PARTICULAR,
    AUTONOMO,
    NEGOCIO;

    fun allowsCountry(country: String): Boolean = this == PARTICULAR || this == workFor(country)

    fun toProfileMode(): ProfileMode = when (this) {
        PARTICULAR, NEGOCIO -> ProfileMode.PERSONAL
        AUTONOMO -> ProfileMode.AUTONOMO
    }

    companion object {
        fun workFor(country: String): UserProfileMode =
            if (DisplayRegion.canWorkIn(country)) AUTONOMO else NEGOCIO

        fun fromStored(raw: String?): UserProfileMode? = when (raw) {
            PARTICULAR.name, ProfileMode.PERSONAL.name -> PARTICULAR
            AUTONOMO.name -> AUTONOMO
            NEGOCIO.name -> NEGOCIO
            else -> null
        }
    }
}
