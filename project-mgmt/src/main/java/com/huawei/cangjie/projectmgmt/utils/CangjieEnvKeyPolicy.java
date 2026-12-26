/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.projectmgmt.utils;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Key and conflict rule of dependency-derived environment variables (DE-SEC-01, DE-R1-01).
 * <p>
 * Every dependency source (OHPM package, local module) turns a dependency name into an environment key only
 * through {@link #isDependencyKey}: the name must be a plain identifier, must not be a reserved host or SDK key
 * and must not collide, in any letter case, with a host variable or with a key that was assigned before it
 * (SDK, extension and build variables). When the project envs are applied to a child environment, a
 * dependency-derived key never replaces a variable the target already holds, so the host, the IDE terminal and
 * the SDK configuration always win ({@link #mergeProjectEnvs}).
 * <p>
 * The class only uses the JDK so that the regression runner can execute the rule without the IntelliJ Platform.
 *
 * @since 2026
 */
public final class CangjieEnvKeyPolicy {
    /** Host and SDK keys that change the interpreter, the search path or the SDK lookup of a child process. */
    private static final Pattern RESERVED_KEY = Pattern.compile(
        "PATH|HOME|USERPROFILE|SHELL|COMSPEC|PATHEXT|TEMP|TMP|TMPDIR|BASH_ENV|ENV|JAVA_TOOL_OPTIONS|_JAVA_OPTIONS"
            + "|(?:LD|DYLD|DEVECO|NODE|CANGJIE)_.*");

    // These names are valid dependency placeholders, but must not configure tools run by the IDE.
    private static final Pattern TOOL_KEY = Pattern.compile(
        "PYTHONPATH|PYTHONHOME|OPENSSL_CONF|GRADLE_OPTS|GIT_SSH|GIT_SSH_COMMAND|ZDOTDIR|CDPATH"
            + "|HTTP_PROXY|HTTPS_PROXY|NO_PROXY|ALL_PROXY|OHPM_HOME|JAVA_HOME|JDK_JAVA_OPTIONS|CJPM_CONFIG");

    private static final Pattern IDENTIFIER_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private CangjieEnvKeyPolicy() {
    }

    /**
     * Is reserved host or SDK key boolean.
     *
     * @param key environment key
     * @return true when the key, in any letter case, is a reserved host or SDK key
     */
    public static boolean isReservedKey(String key) {
        String upper = key.toUpperCase(Locale.ROOT);
        return RESERVED_KEY.matcher(upper).matches() || TOOL_KEY.matcher(upper).matches();
    }

    /**
     * Contains key ignoring case boolean.
     *
     * @param keys keys to look in
     * @param key key to look for
     * @return true when {@code keys} holds {@code key} in any letter case
     */
    public static boolean containsIgnoreCase(Collection<String> keys, String key) {
        return keys.stream().anyMatch(key::equalsIgnoreCase);
    }

    /**
     * May a dependency name be used as an environment key.
     *
     * @param key candidate key
     * @param env keys assigned so far (SDK, extension and earlier dependency keys)
     * @param hostKeys keys of the host environment
     * @return true when the key is a plain identifier that collides with neither a reserved key nor {@code env}
     *         nor {@code hostKeys}
     */
    public static boolean isDependencyKey(String key, Map<String, String> env, Collection<String> hostKeys) {
        // CJPM_CONFIG is also read by the IDE itself to locate the package cache.
        return IDENTIFIER_KEY.matcher(key).matches() && !RESERVED_KEY.matcher(key.toUpperCase(Locale.ROOT)).matches()
            && !"CJPM_CONFIG".equalsIgnoreCase(key)
            && !containsIgnoreCase(hostKeys, key) && !containsIgnoreCase(env.keySet(), key);
    }

    /**
     * Applies the project envs to the environment of a child process such as the IDE terminal. SDK and build
     * variables are set as before; a dependency-derived key never replaces a variable the target already holds.
     *
     * @param target child environment to update
     * @param projectEnvs project envs
     * @param dependencyEnvKeys keys of {@code projectEnvs} that were derived from dependency names
     */
    public static void mergeProjectEnvs(Map<String, String> target, Map<String, String> projectEnvs,
        Set<String> dependencyEnvKeys) {
        projectEnvs.forEach((key, value) -> {
            if (containsIgnoreCase(dependencyEnvKeys, key)
                && (isReservedKey(key) || containsIgnoreCase(target.keySet(), key))) {
                return;
            }
            target.put(key, value);
        });
    }
}
