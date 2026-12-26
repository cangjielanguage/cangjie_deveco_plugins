/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.projectmgmt.utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Regression guard for DE-SEC-01 / DE-R1-01: an environment key derived from a dependency name (OHPM package or
 * local module) must never replace a host, SDK, build or terminal variable, in any letter case, while legal
 * dependencies keep their key.
 * <p>
 * Part one executes the production rule {@link CangjieEnvKeyPolicy}: the key rule and the merge direction of the
 * project envs into a child environment. Part two checks that every dependency source and consumer named by the
 * issue goes through that rule ({@code CangjieEnvUtils}, {@code CangjiePluginLocalTerminalCustomizer},
 * {@code CangjieProjectSyncImpl}, {@code env-util.ts}, {@code abstract-compile-cangjie.ts}) and that the
 * TypeScript rule reserves the same keys as the Java rule.
 * <p>
 * It is a plain {@code main} runner with assertions so that it can be compiled and executed without the IntelliJ
 * Platform and ANTLR runtime ({@code project-mgmt} declares no test runtime). Run it from any directory inside
 * the repository:
 * <pre>
 *   javac -proc:none --release 21 -d &lt;out&gt; \
 *       project-mgmt/src/main/java/com/huawei/cangjie/projectmgmt/utils/CangjieEnvKeyPolicy.java \
 *       project-mgmt/src/test/java/com/huawei/cangjie/projectmgmt/utils/CangjieEnvKeyPolicyRegressionTest.java
 *   java -cp &lt;out&gt; com.huawei.cangjie.projectmgmt.utils.CangjieEnvKeyPolicyRegressionTest
 * </pre>
 * The process exits with a non-zero status and lists every failed assertion.
 *
 * @since 2026
 */
public final class CangjieEnvKeyPolicyRegressionTest {
    private static final String PROJECT_MGMT = "project-mgmt/src/main/java/com/huawei/cangjie/projectmgmt/";

    private static final String BUILD_SUPPORT = "build-support/src/";

    /** Reserved host and SDK keys; the Java and the TypeScript rule must list them identically. */
    private static final String RESERVED_KEYS =
        "PATH|HOME|USERPROFILE|SHELL|COMSPEC|PATHEXT|TEMP|TMP|TMPDIR|BASH_ENV|ENV|JAVA_TOOL_OPTIONS|_JAVA_OPTIONS"
            + "|(?:LD|DYLD|DEVECO|NODE|CANGJIE)_.*";

    private int assertions;

    private final List<String> failures = new ArrayList<>();

    private void check(boolean isSatisfied, String what) {
        assertions++;
        if (!isSatisfied) {
            failures.add(what);
        }
    }

    private void refused(String key, Map<String, String> env, Set<String> hostKeys, String what) {
        check(!CangjieEnvKeyPolicy.isDependencyKey(key, env, hostKeys), what + ": " + key);
    }

    private void keyRule() {
        Map<String, String> env = new HashMap<>();
        Set<String> host = new HashSet<>(Set.of("Path", "TEMP", "Cj_Host_Variable"));
        check(CangjieEnvKeyPolicy.isDependencyKey("legal_dep", env, host), "a plain identifier is accepted");
        check(CangjieEnvKeyPolicy.isDependencyKey("Legal_Dep", env, host), "the letter case of a legal key is kept");
        for (String key : List.of("", "a b", "1abc", "a/b", "a=b", "a.b", "ä")) {
            refused(key, env, host, "not a plain identifier is refused");
        }
        for (String key : List.of("PATH", "path", "Path", "HOME", "home", "CANGJIE_HOME", "cangjie_home",
            "DEVECO_CANGJIE_HOME", "NODE_OPTIONS", "LD_LIBRARY_PATH", "DYLD_FALLBACK_LIBRARY_PATH",
            "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "ENV", "BASH_ENV", "COMSPEC", "PATHEXT", "USERPROFILE", "SHELL",
            "TMPDIR")) {
            refused(key, env, host, "a reserved host or SDK key is refused");
        }
        for (String key : List.of("PYTHONPATH", "pythonpath", "PythonPath", "PYTHONHOME", "OPENSSL_CONF",
            "GRADLE_OPTS", "GIT_SSH", "GIT_SSH_COMMAND", "ZDOTDIR", "CDPATH", "HTTP_PROXY", "HTTPS_PROXY",
            "NO_PROXY", "ALL_PROXY", "OHPM_HOME", "JAVA_HOME", "JDK_JAVA_OPTIONS", "CJPM_CONFIG")) {
            Map<String, String> child = new HashMap<>();
            CangjieEnvKeyPolicy.mergeProjectEnvs(child, Map.of(key, "/dep"), Set.of(key));
            check(child.isEmpty(), "a dependency cannot configure a child process: " + key);
        }
        check(CangjieEnvKeyPolicy.isDependencyKey("java_home", Map.of(), Set.of()),
            "a dependency path placeholder may share a tool name");
        refused("cjpm_config", Map.of(), Set.of(), "the IDE package cache must not be redirected");
        for (String key : List.of("Legal_Dep", "python_path_lib", "java_home_ext", "http_proxy_dep",
            "my_cdpath", "jdk_java_options_dep", "cjpm_configuration", "gradle_opts_dep")) {
            check(CangjieEnvKeyPolicy.isDependencyKey(key, new HashMap<>(), Set.of()),
                "a legal dependency key is accepted: " + key);
        }
        for (String key : List.of("cj_host_variable", "CJ_HOST_VARIABLE", "Cj_Host_Variable")) {
            refused(key, env, host, "a host variable is not replaced in any letter case");
        }
        env.put("ABI", "arm64-v8a");
        env.put("First_Dep", "/dep");
        refused("abi", env, host, "an assigned SDK key is not replaced in any letter case");
        refused("FIRST_DEP", env, host, "an assigned dependency key is not replaced in any letter case");
        check(CangjieEnvKeyPolicy.isDependencyKey("second_dep", env, host), "a second legal dependency is accepted");
        if (!System.getenv().isEmpty()) {
            String hostKey = System.getenv().keySet().iterator().next().toLowerCase(Locale.ROOT);
            refused(hostKey, new HashMap<>(), System.getenv().keySet(), "a key of the real host environment");
        }
        check(!CangjieEnvKeyPolicy.isDependencyKey("PATH", new HashMap<>(), Set.of())
            && CangjieEnvKeyPolicy.isReservedKey("path") && !CangjieEnvKeyPolicy.isReservedKey("deveco"),
            "reserved keys are refused without a host environment");
    }

    private void mergeDirection() {
        // Environment of the IDE terminal before the plugin applies the project envs of a synced project.
        Map<String, String> terminal = new HashMap<>(Map.of(
            "DEVECO_CANGJIE_HOME", "/old", "TOOL_HOME", "/user", "tool_X", "/user"));
        Map<String, String> projectEnvs = new HashMap<>(Map.of(
            "DEVECO_CANGJIE_HOME", "/sdk", "AARCH64_LIBS", "/sdk/libs", "TOOL_HOME", "/dep/tool_home",
            "tool_x", "/dep/tool_x_2", "other_dep", "/dep/other"));
        CangjieEnvKeyPolicy.mergeProjectEnvs(terminal, projectEnvs, Set.of("TOOL_HOME", "tool_x", "other_dep"));
        check("/sdk".equals(terminal.get("DEVECO_CANGJIE_HOME")), "an SDK variable is applied over the terminal value");
        check("/sdk/libs".equals(terminal.get("AARCH64_LIBS")), "a new SDK variable is added");
        check("/user".equals(terminal.get("TOOL_HOME")),
            "a dependency key does not replace an existing terminal variable");
        check("/user".equals(terminal.get("tool_X")) && !terminal.containsKey("tool_x"),
            "a dependency key does not replace an existing terminal variable in any letter case and is not duplicated");
        check("/dep/other".equals(terminal.get("other_dep")), "a legal dependency key is added");
        Map<String, String> fresh = new HashMap<>(Map.of("TOOL_HOME", "/user"));
        CangjieEnvKeyPolicy.mergeProjectEnvs(fresh, projectEnvs, Set.of());
        check("/dep/tool_home".equals(fresh.get("TOOL_HOME")) && "/dep/tool_x_2".equals(fresh.get("tool_x")),
            "without recorded dependency keys the merge stays a plain putAll");
        Map<String, String> newReserved = new HashMap<>();
        Map<String, String> reservedProjectEnvs = new HashMap<>(Map.of(
            "PYTHONPATH", "/dep/python", "pythonpath", "/dep/python2", "JAVA_HOME", "/sdk/java",
            "legal_dep", "/dep/legal"));
        CangjieEnvKeyPolicy.mergeProjectEnvs(newReserved, reservedProjectEnvs,
            Set.of("PYTHONPATH", "pythonpath", "legal_dep"));
        check(!newReserved.containsKey("PYTHONPATH") && !newReserved.containsKey("pythonpath"),
            "a dependency-derived reserved key is not added to a fresh target");
        check("/sdk/java".equals(newReserved.get("JAVA_HOME")),
            "a reserved key that is not dependency-derived is still written");
        check("/dep/legal".equals(newReserved.get("legal_dep")), "a legal dependency key is still added");
        Map<String, String> existingReserved = new HashMap<>(Map.of("PythonPath", "/host"));
        CangjieEnvKeyPolicy.mergeProjectEnvs(existingReserved, Map.of("pythonpath", "/dep/python"),
            Set.of("pythonpath"));
        check("/host".equals(existingReserved.get("PythonPath"))
            && !existingReserved.containsKey("pythonpath"),
            "a dependency-derived reserved key does not replace a target key in any letter case");
    }

    private void callSites() throws IOException {
        String policy = read(PROJECT_MGMT + "utils/CangjieEnvKeyPolicy.java");
        String envUtil = read(BUILD_SUPPORT + "utils/env-util.ts");

        check(policy.replace("\"", "").replace("+", "").replaceAll("\\s+", "").contains(RESERVED_KEYS),
            "the Java rule reserves the host and SDK keys");
        check(envUtil.contains("/^(" + RESERVED_KEYS + ")$/"), "the TypeScript rule reserves the same keys");

        String envUtils = read(PROJECT_MGMT + "utils/CangjieEnvUtils.java");
        check(envUtils.contains("if (isDependencyKey(dependName, dependsEnvMap)) {")
            && envUtils.contains("if (!isDependencyKey(envKeyName, dependsEnvMap)) {"),
            "OHPM and local module keys are gated in CangjieEnvUtils");
        check(envUtils.contains("CangjieEnvKeyPolicy.isDependencyKey(key, env, System.getenv().keySet())"),
            "the Java rule checks the host environment");
        check(ordered(envUtils, "addCompileConditionEnv(dependsEnvMap, projectModel);",
            "configOhpmDependsEnv(project, dependsEnvMap);",
            "configLocalModulesEnv(projectModel, project, dependsEnvMap);",
            "PROJECT_ENVS_MAP.put(project, dependsEnvMap);",
            "PROJECT_DEPENDENCY_ENV_KEYS_MAP.put(project, dependencyEnvKeys);"),
            "the project envs are published after every source has been merged and the dependency keys are recorded");
        check(envUtils.contains("CangjieEnvKeyPolicy.mergeProjectEnvs(target, getProjectEnvs(project), "
            + "getProjectDependencyEnvKeys(project))"), "mergeProjectEnvs applies the recorded dependency keys");
        String terminal = read("tools-extension/quality-common/src/main/java/com/huawei/ideacj/terminal/"
            + "CangjiePluginLocalTerminalCustomizer.java");
        check(terminal.contains("CangjieEnvUtils.mergeProjectEnvs(project, envs)")
            && !terminal.contains("putAll(projectEnvs)"),
            "the IDE terminal applies the project envs through the directional merge");
        check(terminal.contains("extendEnvsMap.forEach(envs::putIfAbsent)"), "hvigor extension envs keep putIfAbsent");
        String sync = read(PROJECT_MGMT + "sync/CangjieProjectSyncImpl.java");
        check(sync.contains("CangjieEnvUtils.configDependsEnv(projectModel)"),
            "the project sync builds the project envs");

        check(envUtil.contains("if (isDependencyKey(dependName, env, reservedEnv, pathOnly)) {")
            && envUtil.contains("if (!isDependencyKey(packageEnvName, env, reservedEnv, pathOnly)) {"),
            "OHPM and local module keys are gated in env-util.ts");
        check(envUtil.contains("Object.keys(process.env)") && envUtil.contains("Object.keys(reservedEnv)"),
            "the TypeScript rule checks the host environment and the reserved build env");
        String compile = read(BUILD_SUPPORT + "task/abstract-compile-cangjie.ts");
        check(compile.contains("this.configDependsEnv(cangjiePathImpl, commonCmdEnv)")
            && compile.contains("configOhModulesEnv(this.projectModel, env, reservedEnv)")
            && compile.contains("{...commonCmdEnv, ...dependsEnv}"),
            "the cjpm build env is reserved against dependency keys");
    }

    private static boolean ordered(String source, String... parts) {
        int from = 0;
        for (String part : parts) {
            int index = source.indexOf(part, from);
            if (index < 0) {
                return false;
            }
            from = index + part.length();
        }
        return true;
    }

    private static String read(String file) throws IOException {
        return Files.readString(Path.of(file), StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws IOException {
        CangjieEnvKeyPolicyRegressionTest test = new CangjieEnvKeyPolicyRegressionTest();
        test.keyRule();
        test.mergeDirection();
        test.callSites();
        if (!test.failures.isEmpty()) {
            throw new AssertionError(test.failures.size() + " checks failed:\n" + String.join("\n", test.failures));
        }
        System.getLogger(CangjieEnvKeyPolicyRegressionTest.class.getName())
            .log(System.Logger.Level.INFO, test.assertions + " checks passed");
    }
}
