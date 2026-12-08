package com.gastos.domain.model

enum class ProfileMode {
    AUTONOMO,
    PERSONAL
}

enum class UserProfileMode {
    PARTICULAR,
    AUTONOMO;

    fun toProfileMode(): ProfileMode = when (this) {
        PARTICULAR -> ProfileMode.PERSONAL
        AUTONOMO -> ProfileMode.AUTONOMO
    }

    companion object {
        fun fromStored(raw: String?): UserProfileMode? = when (raw) {
            PARTICULAR.name, ProfileMode.PERSONAL.name -> PARTICULAR
            AUTONOMO.name -> AUTONOMO
            else -> null
        }
    }
}
