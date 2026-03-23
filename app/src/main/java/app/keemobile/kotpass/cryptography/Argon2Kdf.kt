@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER", "unused")

package app.keemobile.kotpass.cryptography

import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import com.lambdapioneer.argon2kt.Argon2Version
import com.passforge.util.Debug

object Argon2Kdf {

    fun transformKey(
        variant: Argon2Engine.Variant,
        version: Argon2Engine.Version,
        password: ByteArray,
        secretKey: ByteArray?,
        associatedData: ByteArray?,
        salt: ByteArray,
        iterations: ULong,
        parallelism: UInt,
        memory: ULong
    ): ByteArray {
        val mode = when (variant.name) {
            "Argon2d" -> Argon2Mode.ARGON2_D
            "Argon2i" -> Argon2Mode.ARGON2_I
            else -> Argon2Mode.ARGON2_ID
        }

        val ver = when (version.name) {
            "Ver10" -> Argon2Version.V10
            else -> Argon2Version.V13
        }

        val memoryKb = (memory / 1024u).toInt()

        Debug.log("Argon2Kdf(native): mode=$mode, ver=$ver, iterations=$iterations, parallelism=$parallelism, memoryKb=$memoryKb")
        val startTime = System.currentTimeMillis()

        val argon2 = Argon2Kt()
        val result = argon2.hash(
            mode = mode,
            password = password,
            salt = salt,
            tCostInIterations = iterations.toInt(),
            mCostInKibibyte = memoryKb,
            parallelism = parallelism.toInt(),
            hashLengthInBytes = 32,
            version = ver
        )

        val elapsed = System.currentTimeMillis() - startTime
        Debug.log("Argon2Kdf(native): completed in ${elapsed}ms")

        return result.rawHashAsByteArray()
    }
}
