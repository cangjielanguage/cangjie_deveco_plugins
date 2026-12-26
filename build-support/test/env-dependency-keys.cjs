/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

// Regression for DE-SEC-01 / DE-R1-01: an environment key derived from a dependency name (OHPM package or local
// module) must never replace a host, SDK or build variable, in any letter case, while legal dependencies keep
// their key. The production rule of src/utils/env-util.ts runs directly against a temporary project; only the
// hvigor runtime is stubbed. The cjpm environment of AbstractCompileCangjie.doCangjieCompile is reproduced from
// the same inputs (build env first, dependency env last).
// Run: tsc -p build-support/tsconfig.json --outDir <out>, then
//      node build-support/test/env-dependency-keys.cjs [<out>]   (default <out>: build-support/src, in-place emit)

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Module = require('node:module');

const out = process.argv[2] ?? path.join(__dirname, '..', 'src');

// hvigor is not installed here. Everything it exports is answered by a permissive proxy, except the JSON5 reader
// behind the local module names, which reads the plain JSON written by this test. The compiled hvigor-imports.js
// re-exports @ohos/hvigor through Object.keys, so the proxy has to name that one key.
function permissive() {
  const factory = function () {
    return permissive();
  };
  return new Proxy(factory, {
    get: (target, key) => key === '__esModule' ? true : key === Symbol.toPrimitive ? () => '' : permissive(),
    construct: () => permissive(),
    apply: () => permissive()
  });
}
const json5Reader = {getJson5Obj: (file) => JSON.parse(fs.readFileSync(file, 'utf8'))};
const hvigorRuntime = new Proxy({}, {
  get: (target, key) => key === 'Json5Reader' ? json5Reader : permissive(),
  ownKeys: () => ['Json5Reader'],
  getOwnPropertyDescriptor: (target, key) => key === 'Json5Reader' ?
    {configurable: true, enumerable: true, writable: true, value: json5Reader} : undefined
});
const originalLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (/^@ohos\//.test(request) || request === 'log4js') {
    return hvigorRuntime;
  }
  return originalLoad.call(this, request, parent, isMain);
};

const {configOhModulesEnv, isDependencyKey} = require(path.join(out, 'utils', 'env-util'));

const root = fs.mkdtempSync(path.join(os.tmpdir(), 'cj-envkeys-'));
const CJ = path.join('src', 'main', 'cangjie');
let projectDir;
let OHPM;
let modules = [];
const projectModel = {getProjectDir: () => projectDir, getAllModules: () => modules};

// configOhModulesEnv scans the whole oh_modules/.ohpm directory, so every test case gets its own project.
let projectCounter = 0;

function freshProject() {
  projectDir = path.join(root, `project-${projectCounter++}`);
  OHPM = path.join(projectDir, 'oh_modules', '.ohpm');
  modules = [];
}

function write(file, content) {
  fs.mkdirSync(path.dirname(file), {recursive: true});
  fs.writeFileSync(file, content);
}

// oh_modules/.ohpm/<name>@<version>/oh_modules/<name>: the layout configOhModulesEnv scans. Returns the depend path.
function ohpm(name, {cangjie = true, libs = false} = {}) {
  const dir = path.join(OHPM, `${name}@1.0.0`, 'oh_modules', name);
  if (cangjie) {
    write(path.join(dir, CJ, 'a.cj'), '// cangjie\n');
  }
  if (libs) {
    write(path.join(dir, 'libs', 'arm64-v8a', 'libcj.so'), 'so');
  }
  return dir;
}

function localModule(name, {hap = false} = {}) {
  const dir = path.join(projectDir, name);
  write(path.join(dir, 'oh-package.json5'), JSON.stringify({name}));
  return {
    name, dir, isHapModule: () => hap, isOhpmProject: () => true,
    getOhPackageJson5Path: () => path.join(dir, 'oh-package.json5'),
    getPackageJsonPath: () => path.join(dir, 'package.json'), getProjectDir: () => dir
  };
}

const RESERVED = ['path', 'home', 'userprofile', 'comspec', 'temp', 'cangjie_home', 'deveco_cangjie_home',
  'ld_library_path', 'dyld_fallback_library_path', 'node_options', 'java_tool_options', 'bash_env',
  'pythonpath', 'pythonhome', 'openssl_conf', 'gradle_opts', 'git_ssh', 'git_ssh_command', 'zdotdir', 'cdpath',
  'http_proxy', 'https_proxy', 'no_proxy', 'all_proxy', 'ohpm_home', 'java_home', 'jdk_java_options', 'cjpm_config'];

let passed = 0;
let failed = 0;

async function test(name, run) {
  try {
    await run();
    passed += 1;
    console.log(`PASS ${name}`);
  } catch (e) {
    failed += 1;
    process.exitCode = 1;
    console.error(`FAIL ${name}\n${e.stack}`);
  }
}

async function main() {
  await test('legal OHPM and local dependencies keep their key; packages without Cangjie sources are skipped', () => {
    freshProject();
    const good = ohpm('good_dep');
    const prebuilt = ohpm('prebuilt_dep', {cangjie: false, libs: true});
    ohpm('arkts_only_dep', {cangjie: false, libs: false});
    const dashed = ohpm('dashed-dep');
    const dotted = ohpm('dotted.dep');
    modules = [localModule('lib_a'), localModule('entry', {hap: true})];
    const env = {};
    configOhModulesEnv(projectModel, env);
    assert.deepEqual(env, {
      good_dep: good,
      prebuilt_dep: prebuilt,
      dashed_dep: dashed,
      dotted_dep: dotted,
      lib_a: path.join(projectDir, 'lib_a')
    });
  });

  await test('reserved host and SDK keys are refused for OHPM packages and for local modules', () => {
    freshProject();
    RESERVED.forEach((name) => ohpm(name));
    modules = RESERVED.map((name) => localModule(name));
    const env = {};
    configOhModulesEnv(projectModel, env);
    assert.deepEqual(env, {});
  });

  await test('a dependency name that collides with a host variable is refused in any letter case', () => {
    freshProject();
    process.env.CJ_HOST_VARIABLE = 'host';
    try {
      ['cj_host_variable', 'CJ_HOST_VARIABLE', 'Cj_Host_Variable'].forEach((name) => ohpm(name));
      modules = [localModule('cj_host_variable'), localModule('CJ_HOST_VARIABLE'), localModule('untouched_dep')];
      const env = {};
      configOhModulesEnv(projectModel, env);
      assert.deepEqual(env, {untouched_dep: path.join(projectDir, 'untouched_dep')});
      assert.equal(process.env.CJ_HOST_VARIABLE, 'host');
    } finally {
      delete process.env.CJ_HOST_VARIABLE;
    }
  });

  await test('case conflicts between dependencies and with SDK keys are refused: the first assignment wins', () => {
    freshProject();
    const first = ohpm('first_dep');
    ohpm('FIRST_DEP');
    ohpm('abi');
    ohpm('AARCH64_LIBS');
    modules = [localModule('First_Dep'), localModule('ABI'), localModule('second_dep')];
    const env = {ABI: 'arm64-v8a', AARCH64_LIBS: '/sdk/libs'};
    configOhModulesEnv(projectModel, env);
    // The directory order decides which of the two OHPM spellings wins; exactly one of them is kept.
    const keys = Object.keys(env).sort();
    assert.equal(keys.length, 4);
    assert.equal(keys.includes('ABI') && keys.includes('AARCH64_LIBS') && keys.includes('second_dep'), true);
    assert.equal(keys.includes('first_dep') !== keys.includes('FIRST_DEP'), true);
    assert.equal(env.first_dep ?? env.FIRST_DEP, first);
    assert.equal(env.ABI, 'arm64-v8a');
    assert.equal(env.AARCH64_LIBS, '/sdk/libs');
    assert.equal(env.second_dep, path.join(projectDir, 'second_dep'));
  });

  await test('build variables merged into the cjpm environment are reserved for dependency keys', () => {
    freshProject();
    // Build env of getCjpmProcessEnv: COMPILE_CONDITION, CURRENT_PACKAGE_NAME, moduleName, ... are not host variables.
    const commonCmdEnv = {
      COMPILE_CONDITION: 'APILevel_level=12,product=default,target=default',
      CURRENT_PACKAGE_NAME: 'entry',
      moduleName: 'entry',
      OVERRIDE_COMPILE_OPTION: '"--pgo-instr-gen=/data/pgo.profraw"'
    };
    ['compile_condition', 'current_package_name', 'ModuleName', 'override_compile_option', 'clean_dep']
      .forEach((name) => ohpm(name));
    modules = [localModule('compile_condition'), localModule('current_package_name')];
    const dependsEnv = {};
    configOhModulesEnv(projectModel, dependsEnv, commonCmdEnv);
    // Merge order of doCangjieCompile: the dependency env is appended to the build env.
    const cmdEnv = {...commonCmdEnv, ...dependsEnv};
    assert.deepEqual(Object.keys(dependsEnv), ['clean_dep']);
    assert.deepEqual(cmdEnv, {...commonCmdEnv, clean_dep: path.join(OHPM, 'clean_dep@1.0.0', 'oh_modules', 'clean_dep')});
    // Without the reservation the same dependency keys would replace the build values.
    const unreserved = {};
    configOhModulesEnv(projectModel, unreserved);
    for (const key of ['compile_condition', 'current_package_name', 'ModuleName', 'override_compile_option']) {
      assert.equal(typeof unreserved[key], 'string', key);
    }
  });

  await test('isDependencyKey accepts plain identifiers that collide with nothing', () => {
    ['', 'a b', '1abc', 'a/b', 'a=b', 'ä'].forEach((key) => assert.equal(isDependencyKey(key, {}), false, key));
    assert.equal(isDependencyKey('legal_dep', {}), true);
    assert.equal(isDependencyKey('legal_dep', {LEGAL_DEP: '/x'}), false);
    assert.equal(isDependencyKey('legal_dep', {}, {Legal_Dep: '/y'}), false);
    RESERVED.concat('PYTHONPATH', 'Java_Home').forEach(key => assert.equal(isDependencyKey(key, {}), false, key));
    ['python_path_lib', 'java_home_ext', 'http_proxy_dep', 'my_cdpath', 'jdk_java_options_dep',
      'cjpm_configuration', 'gradle_opts_dep'].forEach((key) => assert.equal(isDependencyKey(key, {}), true, key));
  });

  await test('the compile task reserves its build env for the dependency keys it merges', () => {
    const source = fs.readFileSync(path.join(__dirname, '..', 'src', 'task', 'abstract-compile-cangjie.ts'), 'utf8');
    assert.match(source, /this\.configDependsEnv\(cangjiePathImpl, commonCmdEnv\)/);
    assert.match(source, /configOhModulesEnv\(this\.projectModel, env, reservedEnv\)/);
    assert.match(source, /\{\.\.\.commonCmdEnv, \.\.\.dependsEnv\}/);
    assert.match(source, /copyResultFile\(cangjiePathImpl, dependencyPaths, tomlName\)/);
  });

  await test('TOML placeholders retain their paths without exporting tool or build keys', () => {
    freshProject();
    const javaHome = process.env.JAVA_HOME;
    delete process.env.JAVA_HOME;
    try {
      const javaPath = ohpm('java-home');
      modules = [localModule('override-compile-option')];
      const env = {};
      configOhModulesEnv(projectModel, env, {OVERRIDE_COMPILE_OPTION: 'configured'});
      const paths = {...env};
      configOhModulesEnv(projectModel, paths, undefined, true);
      assert.deepEqual(paths, {java_home: javaPath, override_compile_option: modules[0].dir});
      assert.deepEqual(env, {});
    } finally {
      if (javaHome !== undefined) {
        process.env.JAVA_HOME = javaHome;
      }
    }
  });
}

main().then(() => {
  fs.rmSync(root, {recursive: true, force: true});
  console.log(`env-dependency-keys: ${passed} passed, ${failed} failed`);
}, (e) => {
  fs.rmSync(root, {recursive: true, force: true});
  console.error(e.stack);
  process.exitCode = 1;
});
