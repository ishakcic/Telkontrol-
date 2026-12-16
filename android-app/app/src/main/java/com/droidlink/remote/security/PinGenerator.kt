package com.droidlink.remote.security

import java.security.SecureRandom

object PinGenerator {
    private const val CHARSET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789"
    private val random = SecureRandom()

    fun generateComplexPin(): String {
        val groups = (1..5).map {
            buildString {
                repeat(4) {
                    append(CHARSET[random.nextInt(CHARSET.length)])
                }
            }
        }
        return groups.joinToString("-")
    }
}
