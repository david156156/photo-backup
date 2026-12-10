package com.photobackup.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ValidationTest {

    @Test
    fun apiId() {
        assertEquals(1234567, Validation.apiId(" 1234567 "))
        assertNull(Validation.apiId("0"))
        assertNull(Validation.apiId("-5"))
        assertNull(Validation.apiId("abc"))
        assertNull(Validation.apiId(""))
    }

    @Test
    fun apiHash() {
        val hash = "0123456789abcdef0123456789abcdef"
        assertEquals(hash, Validation.apiHash(" $hash "))
        assertEquals(hash, Validation.apiHash(hash.uppercase()))
        assertNull(Validation.apiHash(hash.dropLast(1)))
        assertNull(Validation.apiHash(hash.dropLast(1) + "g"))
    }

    @Test
    fun phoneNumber() {
        assertEquals("+972501234567", Validation.phoneNumber("+972 50-123-4567"))
        assertEquals("+972501234567", Validation.phoneNumber("050-1234567"))
        assertEquals("+972501234567", Validation.phoneNumber("00972501234567"))
        assertEquals("+12025550123", Validation.phoneNumber("+1 (202) 555-0123"))
        assertNull(Validation.phoneNumber("1234"))
        assertNull(Validation.phoneNumber("+12"))
        assertNull(Validation.phoneNumber("abc"))
    }

    @Test
    fun loginCode() {
        assertEquals("12345", Validation.loginCode("12 345"))
        assertNull(Validation.loginCode("123"))
        assertNull(Validation.loginCode("12a45"))
    }
}
