/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

import {Json5Reader, ProjectModel} from '../../types/hvigor-imports';
import path from 'path';
import fs from 'fs';
import {dependToPlaceHolder, formatEnvName} from './common-utils';
import {cangjieSrcRelatePath} from './cangjie-file-util';
import {AbiEnum} from '../enums/cangjie-cpu-abi-enum';

/**
 * A dependency name becomes an environment key only when it is a plain identifier, is not a reserved host or SDK
 * key and does not collide, in any letter case, with a host variable, with a key already assigned in {@code env}
 * or with a key of {@code reservedEnv} (the build variables the caller merges the dependency env into). Every
 * dependency source goes through this rule so that host, SDK and build variables are kept (DE-SEC-01, DE-R1-01).
 */
export function isDependencyKey(key: string, env: NodeJS.ProcessEnv, reservedEnv?: NodeJS.ProcessEnv,
  pathOnly = false): boolean {
  const upper = key.toUpperCase();
  const reserved = /^(PATH|HOME|USERPROFILE|SHELL|COMSPEC|PATHEXT|TEMP|TMP|TMPDIR|BASH_ENV|ENV|JAVA_TOOL_OPTIONS|_JAVA_OPTIONS|(?:LD|DYLD|DEVECO|NODE|CANGJIE)_.*)$/;
  const toolKey = new RegExp('^(PYTHONPATH|PYTHONHOME|OPENSSL_CONF|GRADLE_OPTS|GIT_SSH|GIT_SSH_COMMAND|ZDOTDIR|CDPATH' +
    '|HTTP_PROXY|HTTPS_PROXY|NO_PROXY|ALL_PROXY|OHPM_HOME|JAVA_HOME|JDK_JAVA_OPTIONS|CJPM_CONFIG)$');
  const occupied = Object.keys(process.env).concat(Object.keys(env));
  if (reservedEnv !== undefined) {
    occupied.push(...Object.keys(reservedEnv));
  }
  return /^[A-Za-z_][A-Za-z0-9_]*$/.test(key) && !reserved.test(upper) &&
    (pathOnly || !toolKey.test(upper)) && !occupied.some(name => name.toUpperCase() === upper);
}

export function configOhModulesEnv(projectModel: ProjectModel, env: NodeJS.ProcessEnv,
  reservedEnv?: NodeJS.ProcessEnv, pathOnly = false): void {
  const ohpmPath = path.join(projectModel.getProjectDir(), 'oh_modules', '.ohpm');
  if (!fs.existsSync(ohpmPath)) {
    return;
  }
  const childAllFiles = fs.readdirSync(ohpmPath);
  if (childAllFiles.length === 0) {
    return;
  }
  for (const childFile of childAllFiles) {
    if (!fs.lstatSync(path.join(ohpmPath, childFile)).isDirectory() || childFile === 'oh_modules') {
      continue;
    }
    const splitIndex = childFile.startsWith('@') ? childFile.indexOf('@', 1) : childFile.indexOf('@');
    if (splitIndex === -1) {
      continue;
    }
    let dependName = childFile.substring(0, splitIndex);
    const dependNameArr = dependName.split('+');
    dependName = formatEnvName(dependName);
    const dependPath = path.join(ohpmPath, childFile, 'oh_modules', ...dependNameArr);
    if (!fs.existsSync(path.join(dependPath, cangjieSrcRelatePath())) && !hasLibs(dependPath)) {
      continue;
    }
    if (isDependencyKey(dependName, env, reservedEnv, pathOnly)) {
      env[dependName] = dependPath;
    }
  }
  configLocalModulesEnv(projectModel, env, reservedEnv, pathOnly);
}

function hasLibs(dependPath: string): boolean {
  for (const key in AbiEnum) {
    if (Object.prototype.hasOwnProperty.call(AbiEnum, key)) {
      const abi = AbiEnum[key as keyof typeof AbiEnum];
      if (fs.existsSync(path.join(dependPath, 'libs', abi))) {
        return true;
      }
    }
  }
  return false;
}

export function configLocalModulesEnv(projectModel: ProjectModel, env: NodeJS.ProcessEnv,
  reservedEnv?: NodeJS.ProcessEnv, pathOnly = false): void {
  const allModules = projectModel.getAllModules();
  for (const moduleItem of allModules) {
    if (moduleItem.isHapModule()) {
      continue;
    }
    const ohPackageJson5Path = moduleItem.isOhpmProject() ? moduleItem.getOhPackageJson5Path() :
      moduleItem.getPackageJsonPath();
    if (!fs.existsSync(ohPackageJson5Path)) {
      continue;
    }
    const json = Json5Reader.getJson5Obj(ohPackageJson5Path);
    const packageName: string | undefined = json?.name;
    if (typeof packageName !== 'string' || packageName === '') {
      continue;
    }
    const packageEnvName = dependToPlaceHolder(packageName);
    if (!isDependencyKey(packageEnvName, env, reservedEnv, pathOnly)) {
      continue;
    }
    env[packageEnvName] = moduleItem.getProjectDir();
  }
}
