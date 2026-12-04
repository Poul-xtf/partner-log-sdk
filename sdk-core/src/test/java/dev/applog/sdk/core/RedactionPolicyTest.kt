package dev.applog.sdk.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactionPolicyTest {
    private val policy = RedactionPolicy()

    @Test fun sensitiveHeadersAreCaseInsensitive() {
        assertEquals(RedactionPolicy.REDACTED, policy.header("Authorization", "Bearer secret"))
        assertEquals(RedactionPolicy.REDACTED, policy.header("SET-COOKIE", "sid=secret"))
        assertEquals("application/json", policy.header("Content-Type", "application/json"))
    }

    @Test fun sensitiveQueryNamesAreCaseInsensitive() {
        assertTrue(policy.isPrivateQuery("ACCESS_TOKEN"))
        assertFalse(policy.isPrivateQuery("page"))
    }
}
