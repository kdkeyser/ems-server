package io.konektis.users

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Role {
    @SerialName("admin") ADMIN,
    @SerialName("user") USER,
}

/** What a request may do beyond everyday use. Endpoints check these, never a [Role]. */
@Serializable
enum class Permission {
    MANAGE_USERS,
    MANAGE_SETUP,
    /** Switch the EMS between automatic and manual. In manual nothing is steered for the whole house. */
    CHANGE_MODE,
    VIEW_LOGS,
}

/** The only place that maps roles to permissions; finer-grained access control replaces this. */
fun Role.permissions(): Set<Permission> = when (this) {
    Role.ADMIN -> setOf(Permission.MANAGE_USERS, Permission.MANAGE_SETUP, Permission.CHANGE_MODE, Permission.VIEW_LOGS)
    Role.USER -> emptySet()
}
