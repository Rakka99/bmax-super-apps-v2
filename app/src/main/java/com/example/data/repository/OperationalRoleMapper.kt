package com.example.data.repository

/** Canonical server-side role mapping. Never reads client-editable auth metadata. */
object OperationalRoleMapper {
    fun map(rawRole: String?): UserRole? = when (rawRole?.trim()?.uppercase()) {
        "ADMIN" -> UserRole.ADMIN
        "SUPERVISOR" -> UserRole.SUPERVISOR
        "BILLER" -> UserRole.BILLER
        else -> null
    }
}
