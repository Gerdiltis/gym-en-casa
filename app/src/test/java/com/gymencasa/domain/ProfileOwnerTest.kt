package com.gymencasa.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileOwnerTest {
    @Test fun ownProfileIsVisible() = assertTrue(ProfileOwner.matches("ana", "ana"))
    @Test fun anotherAccountDoesNotSeeIt() = assertFalse(ProfileOwner.matches("ana", "luis"))
    @Test fun updatingTheAppKeepsTheProfileOfTheOpenSession() = assertTrue(ProfileOwner.matches(null, "ana"))
    @Test fun unidentifiedProfileIsNotInherited() = assertFalse(ProfileOwner.matches(ProfileOwner.UNKNOWN, "ana"))
    @Test fun localModeHasNoAccount() = assertTrue(ProfileOwner.matches(ProfileOwner.UNKNOWN, null))
}
