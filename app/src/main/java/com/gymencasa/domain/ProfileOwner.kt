package com.gymencasa.domain

/** Decides whether the profile cached on this phone belongs to the signed-in account. */
object ProfileOwner {
    /** Owner of a cached profile left behind by an unidentified account: it never matches a real user id. */
    const val UNKNOWN = "unknown"

    /**
     * [owner] is null only for profiles saved before owners were recorded (they belong to the session that is still open).
     * [userId] is null while signed out or in local-only mode.
     */
    fun matches(owner: String?, userId: String?): Boolean = owner == null || userId == null || owner == userId
}
