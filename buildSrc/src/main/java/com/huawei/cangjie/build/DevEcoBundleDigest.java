/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.build;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * SHA-256 verification of the DevEco dependency bundle ({@code deveco-dependencies-<version>.zip}).
 *
 * <p>The class is deliberately free of Gradle and third-party dependencies so that it can be exercised by the
 * plain-Java self test {@code DevEcoBundleDigestSelfTest} in offline environments. The root build script calls
 * {@link #verify(File, String, String)} before the archive is handed to {@code zipTree} or an already extracted
 * copy is reused from the up-to-date check or the build cache.
 *
 * <p>The expected digest is trusted input that must belong to the given bundle version. It is never derived from
 * the archive itself and never fetched from the same location as the archive.
 *
 * @since 2026
 */
public final class DevEcoBundleDigest {
    /** Gradle project property carrying the trusted digest (command line, gradle.properties, ORG_GRADDE_PROJECT_). */
    public static final String SHA256_PROPERTY = "devecoDependencySha256";

    /** Environment variable carrying the trusted digest. */
    public static final String SHA256_ENVIRONMENT_VARIABLE = "DEVECO_DEPENDENCY_SHA256";

    private static final int SHA256_HEX_LENGTH = 64;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final int BUFFER_SIZE = 1 << 16;

    private DevEcoBundleDigest() {
    }

    /** Raised when no usable trusted digest is configured or the archive does not match it. */
    public static final class VerificationException extends Exception {
        private static final long serialVersionUID = 1L;

        VerificationException(String message) {
            super(message);
        }
    }

    /**
     * Streams the file through SHA-256 and returns the digest as lowercase hex.
     *
     * @param file the file to hash; must be readable
     * @return the SHA-256 of the file content as 64 lowercase hexadecimal characters
     * @throws IOException if the file cannot be read
     */
    public static String sha256Hex(File file) throws IOException {
        MessageDigest digest = newDigest();
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = Files.newInputStream(file.toPath())) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return toHex(digest.digest());
    }

    /**
     * Verifies that {@code archive} hashes to the trusted digest configured for {@code version}.
     *
     * @param archive the resolved bundle archive; must be a readable file
     * @param version the DevEco dependency version the digest has to belong to
     * @param configuredDigest the digest as supplied by the invoking environment; may be {@code null} or blank
     * @throws IOException if the archive cannot be read
     * @throws VerificationException if the digest is missing or malformed, or the archive does not match it
     */
    public static void verify(File archive, String version, String configuredDigest)
            throws IOException, VerificationException {
        if (archive == null || !archive.isFile()) {
            throw new VerificationException("DevEco dependency bundle " + version
                    + ": bundle archive not found: " + archive);
        }
        String expected = normalize(configuredDigest, version, archive);
        String actual = sha256Hex(archive);
        if (!MessageDigest.isEqual(parseHex(expected), parseHex(actual))) {
            throw new VerificationException("DevEco dependency bundle " + version + ": SHA-256 mismatch, refusing to "
                    + "unpack " + archive + ".\n"
                    + "  expected: " + expected + "\n"
                    + "  actual:   " + actual + "\n"
                    + "The archive was replaced or corrupted, or the configured digest belongs to a different "
                    + "version.\n"
                    + "Compare the configured digest with the SHA-256 of deveco-dependencies-" + version
                    + ".zip from a "
                    + "trusted source. If the copy in the Gradle dependency cache (<GRADLE_USER_HOME>/caches/modules-2/"
                    + "files-2.1/com.huawei.deveco/deveco-dependencies/" + version + ") was tampered with, delete that "
                    + "directory and run the build again.");
        }
    }

    private static String normalize(String configuredDigest, String version, File archive)
            throws VerificationException {
        if (configuredDigest == null || configuredDigest.trim().isEmpty()) {
            throw new VerificationException("DevEco dependency bundle " + version + ": no trusted SHA-256 digest is "
                    + "configured, refusing to unpack " + archive + ".\n"
                    + "Configure the SHA-256 of deveco-dependencies-" + version + ".zip as published by a trusted "
                    + "source (never derived from the downloaded archive itself) through one of:\n"
                    + "  - command line:     -P" + SHA256_PROPERTY + "=<64 hex characters>\n"
                    + "  - environment:      " + SHA256_ENVIRONMENT_VARIABLE + "=<64 hex characters>"
                    + "  (or ORG_GRADDE_PROJECT_" + SHA256_PROPERTY + ")\n"
                    + "  - user properties:  <GRADLE_USER_HOME>/gradle.properties with " + SHA256_PROPERTY
                    + "=<64 hex characters>\n"
                    + "The digest must be the one that belongs to version " + version + " and must be updated together "
                    + "with devecoDependencyVersion.");
        }
        String trimmed = configuredDigest.trim();
        if (trimmed.length() != SHA256_HEX_LENGTH || !isHex(trimmed)) {
            throw new VerificationException("DevEco dependency bundle " + version
                    + ": the configured SHA-256 digest is "
                    + "malformed (expected " + SHA256_HEX_LENGTH + " hexadecimal characters): '" + trimmed + "'\n"
                    + "Set " + SHA256_PROPERTY + " (-P" + SHA256_PROPERTY + " or " + SHA256_ENVIRONMENT_VARIABLE
                    + ") to the " + SHA256_HEX_LENGTH + " hex character SHA-256 of deveco-dependencies-" + version
                    + ".zip from a trusted source.");
        }
        return trimmed.toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean isHexDigit = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!isHexDigit) {
                return false;
            }
        }
        return true;
    }

    private static byte[] parseHex(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    private static String toHex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            chars[i * 2] = HEX[(bytes[i] >> 4) & 0xF];
            chars[i * 2 + 1] = HEX[bytes[i] & 0xF];
        }
        return new String(chars);
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
