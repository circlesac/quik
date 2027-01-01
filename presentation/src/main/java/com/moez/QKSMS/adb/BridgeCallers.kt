/*
 * Copyright (C) 2026
 *
 * This file is part of QUIK.
 *
 * QUIK is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.octoshrimpy.quik.adb

/**
 * On-device apps, besides QUIK itself and the adb shell, that may call the bridge. An app is trusted
 * only when its package name is listed here and it is signed with one of the listed certificates, so
 * a different app that takes a listed package name while the real one is absent is still refused.
 *
 * Binder Dev (circlesac/binder) is the phone-side server that agents drive over WSS. It is built as a
 * debug build, so its certificate is the debug key it is built and installed with.
 */
internal object BridgeCallers {
    /** Package name to the SHA-256 digests (lowercase hex) of the signing certificates it may use. */
    val TRUSTED: Map<String, Set<String>> = mapOf(
        "ac.circles.binder.android.dev" to setOf(
            "fca8720c88771743d7e832e5f12976b6964d5aa12bc25dbe6f81a85834d70960"
        )
    )

    /**
     * Whether any of [packages] (the packages sharing the caller's uid) is a trusted caller.
     * [hasCertificate] answers whether a package is signed with the certificate whose SHA-256
     * digest is given; it is PackageManager.hasSigningCertificate on the device.
     */
    fun isTrusted(
        packages: Array<out String>?,
        hasCertificate: (packageName: String, sha256: ByteArray) -> Boolean
    ): Boolean = packages.orEmpty().any { name ->
        TRUSTED[name].orEmpty().any { digest -> hasCertificate(name, hexToBytes(digest)) }
    }

    internal fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "odd hex length" }
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
}
