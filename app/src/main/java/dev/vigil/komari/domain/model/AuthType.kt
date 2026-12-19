package dev.vigil.komari.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class AuthType {
    PASSWORD,
    API_KEY,
    GUEST,
}
