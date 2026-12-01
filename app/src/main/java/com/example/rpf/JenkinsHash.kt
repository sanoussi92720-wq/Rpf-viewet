package com.example.rpf

object JenkinsHash {
    /**
     * Standard GTA V / RAGE JOAAT (Jenkins one-at-a-time) lowercase hash.
     */
    fun hash(input: String): UInt {
        var hash = 0u
        for (ch in input) {
            val c = ch.lowercaseChar().code.toUInt() and 0xFFu
            hash += c
            hash += (hash shl 10)
            hash = hash xor (hash shr 6)
        }
        hash += (hash shl 3)
        hash = hash xor (hash shr 11)
        hash += (hash shl 15)
        return hash
    }
}
