/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.testframework.runner;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Validation and construction of the device test launch arguments.
 * <p>
 * Every argument is validated on its own immediately before it is placed on a command line, so a caller that
 * builds only part of the commands (for example the wake-up command) gets the same protection as the caller
 * that builds all of them. The separators of the {@code -s class} value (',' between classes, '#' between a
 * class and a method) are only ever inserted here and can never be supplied by the input.
 * <p>
 * This class has no dependency on the IDE or DevEco so it can be exercised standalone.
 *
 * @since 2026/06/01
 */
public final class CangjieTestLaunchArgs {
    /**
     * bundle, module, ability: a leading '-' or '.' would be taken for an option, anything beyond the
     * characters below could split or terminate the argument on the hdc command line
     */
    private static final Pattern TOKEN = Pattern.compile("[a-zA-Z0-9_][a-zA-Z0-9_.-]*");

    /**
     * comma separated class list, '.' is kept for qualified class names
     */
    private static final Pattern CLASS_LIST = Pattern.compile("[\\p{L}\\p{N}_,.]*");

    /**
     * a method name is a plain identifier: ',' would be taken for a class separator and '#' for the
     * class#method separator
     */
    private static final Pattern METHOD_NAME = Pattern.compile("[\\p{L}\\p{N}_]+");

    private static final String CLASS_METHOD_SEPARATOR = "#";

    private CangjieTestLaunchArgs() {
    }

    /**
     * isValidToken
     *
     * @param value bundle name, module name or ability name
     * @return true when the value can be placed on the command line as a single argument
     */
    public static boolean isValidToken(String value) {
        return value != null && TOKEN.matcher(value).matches();
    }

    /**
     * isValidClassList
     *
     * @param className class name or comma separated class list, may be empty
     * @return true when the value is a valid class list
     */
    public static boolean isValidClassList(String className) {
        return className != null && CLASS_LIST.matcher(className).matches();
    }

    /**
     * isValidMethodName
     *
     * @param methodName method name
     * @return true when the value is a plain method identifier
     */
    public static boolean isValidMethodName(String methodName) {
        return methodName != null && METHOD_NAME.matcher(methodName).matches();
    }

    /**
     * builds the value of the {@code -s class} argument: the class list, or a single class followed by '#'
     * and the method name
     *
     * @param className class name or comma separated class list
     * @param methodName method name, empty or null for a whole class or package
     * @return the argument value, or an empty {@code Optional} when a component is invalid and the tests must
     * not be launched; an empty class list is valid and yields an empty value
     */
    public static Optional<String> buildTestClassArg(String className, String methodName) {
        if (!isValidClassList(className)) {
            return Optional.empty();
        }
        if (methodName == null || methodName.isEmpty()) {
            return Optional.of(className);
        }
        if (!isValidMethodName(methodName)) {
            return Optional.empty();
        }
        return Optional.of(className + CLASS_METHOD_SEPARATOR + methodName);
    }

    /**
     * builds the wake-up command {@code aa start -b <bundle> -a <ability> -m <module>}
     *
     * @param bundleName bundle name
     * @param abilityName ability name
     * @param moduleName module name
     * @return the command, or an empty {@code Optional} when any argument is invalid
     */
    public static Optional<String> buildWakeupCommand(String bundleName, String abilityName, String moduleName) {
        if (!isValidToken(bundleName) || !isValidToken(abilityName) || !isValidToken(moduleName)) {
            return Optional.empty();
        }
        return Optional.of(String.join(" ", "aa", "start", "-b", bundleName, "-a", abilityName, "-m", moduleName));
    }
}
