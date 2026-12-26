/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

// Boundary regression for DE-R1-02: generated register entries and IDL declarations must never be written to,
// removed from, or collected from a sibling module, even when src-dir, cangjieOptions.path or a link points there.
// The production helpers of src/utils/cangjie-file-util.ts and the build output collectors of
// src/module/cangjie-dependency.ts (non-flat HAR branch) and src/module/cangjie-hap-dependency.ts are executed
// directly; only the hvigor runtime is stubbed.
// Run: tsc -p build-support/tsconfig.json (emits .js next to the .ts sources), then
//      node build-support/test/generated-output-boundary.cjs

const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Module = require('node:module');

// hvigor is not installed here. Everything it exports is answered by a permissive proxy, except the two file
// primitives behind linkFile(), which are backed by real fs calls so that the HAR copy whitelist can be observed.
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

const hvigorFileUtil = {
  exists: async (file) => fs.existsSync(file),
  linkFile: async (src, dest) => {
    fs.mkdirSync(path.dirname(dest), {recursive: true});
    fs.copyFileSync(src, dest);
  }
};
const hvigorRuntime = new Proxy({}, {
  get: (target, key) => key === 'FileUtil' ? hvigorFileUtil :
    key === 'InjectUtil' ? {isOhosTest: () => false} : permissive()
});
const originalLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (/^@ohos\//.test(request) || request === 'log4js') {
    return hvigorRuntime;
  }
  return originalLoad.call(this, request, parent, isMain);
};

const {
  checkOutputPath,
  copySpecifiedFiles,
  removeGeneratedFiles,
  syncGeneratedFile,
  walkSync,
  walkSyncWithFilter
} = require('../src/utils/cangjie-file-util');
const {CangjieDependency} = require('../src/module/cangjie-dependency');
const {CangjieHapDependency} = require('../src/module/cangjie-hap-dependency');
const {CjBuildDirConst} = require('../src/constants/cangjie-build-dir-const');

const INVALID = /Invalid generated output path/;
const CJ = path.join('src', 'main', 'cangjie');
const ABI = 'ability_mainability_entry.cj';
const STAGE = (name) => `module_${name}_entry.cj`;

function write(file, content) {
  fs.mkdirSync(path.dirname(file), {recursive: true});
  fs.writeFileSync(file, content);
}

// Summary of a module: digest over every regular file below the directory (links are never followed).
function digest(dir) {
  const hash = crypto.createHash('sha256');
  for (const rel of walkSync(dir).sort()) {
    hash.update(rel).update('\0').update(fs.readFileSync(path.join(dir, rel))).update('\0');
  }
  return hash.digest('hex');
}

// Two sibling modules with identical file names on both sides: stale generated entries and shared declarations.
// The modules live in `<root>/project` so that an escaping write lands inside `root` and is cleaned up per run.
function createProject() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'cj-boundary-'));
  const project = path.join(root, 'project');
  const moduleA = path.join(project, 'moduleA');
  const moduleB = path.join(project, 'moduleB');
  for (const [dir, name] of [[moduleA, 'moduleA'], [moduleB, 'moduleB']]) {
    write(path.join(dir, 'cjpm.toml'), `[package]\n  name = "${name}"\n  src-dir = "./src/main/cangjie"\n`);
    write(path.join(dir, CJ, ABI), `// stale ${name}\n`);
    write(path.join(dir, CJ, STAGE(name.toUpperCase())), `// stale ${name}\n`);
    write(path.join(dir, CJ, 'ark_interop_api', 'shared', 'types.d.ts'), `// ${name} shared\n`);
    write(path.join(dir, CJ, 'ark_interop_api', name, 'only.d.ts'), `// ${name} only\n`);
  }
  return {root, moduleA, moduleB};
}

function linkDirectory(target, linkPath) {
  fs.symlinkSync(target, linkPath, 'junction');
}

function removeLink(linkPath) {
  if (fs.lstatSync(linkPath, {throwIfNoEntry: false})?.isSymbolicLink()) {
    fs.unlinkSync(linkPath);
  }
}

// Layout of the non-flat (flattenLibs = false) HAR branch of AbstractCompileCangjie.copyResultFile: the cjpm build
// output, the macro output and the prebuilt libraries declared in cjpm.toml of moduleA, next to the sibling moduleB.
function createHarProject() {
  const {root, moduleA, moduleB} = createProject();
  const prebuilt = path.join(root, 'project', 'prebuilt');
  write(path.join(prebuilt, 'libnative.so'), 'native');
  write(path.join(prebuilt, 'native', 'libnative.so'), 'native');
  write(path.join(prebuilt, 'native', 'native.cjo'), 'native');
  const srcA = path.join(moduleA, CJ);
  const toml = (file) => file.split(path.sep).join('/');
  write(path.join(srcA, 'cjpm.toml'), [
    '[package]',
    '  name = "moduleA"',
    '',
    '[dependencies.dep1]',
    '  path = "./dep1"',
    '',
    '[package-requires]',
    `  path-option = ["${toml(prebuilt)}"]`,
    '',
    '[package-requires.package-option]',
    `  native = "${toml(path.join(prebuilt, 'native', 'native.cjo'))}"`,
    ''
  ].join('\n'));
  write(path.join(srcA, 'dep1', 'cjpm.toml'), '[package]\n  name = "dep1"\n');
  const intermediates = path.join(moduleA, 'build', 'intermediates', 'cj');
  const release = path.join(intermediates, 'build', 'default', 'release');
  write(path.join(release, 'moduleA', 'libmoduleA.so'), 'moduleA so');
  write(path.join(release, 'moduleA', 'moduleA.cjo'), 'moduleA cjo');
  write(path.join(release, 'dep1', 'dep1.cjo'), 'dep1 cjo');
  write(path.join(release, 'other', 'other.cjo'), 'not an included package');
  write(path.join(release, '.cached', 'cached.cjo'), 'cache');
  write(path.join(release, 'loose.so'), 'loose so');
  write(path.join(release, 'loose.cjo.md'), 'not a cjo');
  write(path.join(release, 'loose.txt'), 'not collected');
  const macro = path.join(intermediates, 'build', 'default', 'macro');
  write(path.join(macro, 'pkg1', 'a.cjo'), 'a');
  const libs = path.join(intermediates, 'extend_libs', 'default', 'arm64-v8a');
  return {root, moduleA, moduleB, srcA, release, macro, libs};
}

function harCollector(project) {
  const collector = new CangjieDependency('arm64-v8a', {}, undefined,
    [path.join(project.root, 'project')]);
  collector.srcFilterHarPaths = [];
  collector.binFilterHarPaths = [];
  collector.packageName = 'moduleA';
  return collector;
}

// Mirrors the collection calls of copyResultFile for the non-flat HAR branch (isHar) and for the flat branch.
async function collectBuildOutput(collector, project, isHar) {
  collector.doFindAllDependencies(project.srcA, []);
  await collector.doCopyCompileLibs(project.release, '', true, project.libs, isHar);
  await collector.doCopyDependencies(project.libs, isHar);
  if (isHar) {
    await collector.doCopyMacroCjoForBinHar(project.macro, path.join(project.libs, CjBuildDirConst.BIN_LIBS));
  }
}

function collected(project) {
  return walkSync(project.libs).map((rel) => rel.split(path.sep).join('/')).sort();
}

const NON_FLAT_HAR = [
  'cjbins/dep1/dep1.cjo',
  'cjbins/loose.so',
  'cjbins/moduleA/libmoduleA.so',
  'cjbins/moduleA/moduleA.cjo',
  'cjbins/pkg1/a.cjo',
  'libnative.so',
  'native/native.cjo'
];

const skipped = [];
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
  await test('normal generation writes only into the owning module and leaves the sibling untouched', () => {
    const {root, moduleA, moduleB} = createProject();
    try {
      syncGeneratedFile(moduleA, path.join(moduleA, CJ, ABI), 'package moduleA\n// generated\n');
      syncGeneratedFile(moduleA, path.join(moduleA, CJ, STAGE('MODULEA')), 'package moduleA\n// stage\n');
      syncGeneratedFile(moduleB, path.join(moduleB, CJ, ABI), 'package moduleB\n// generated\n');
      assert.equal(fs.readFileSync(path.join(moduleA, CJ, ABI), 'utf8'), 'package moduleA\n// generated\n');
      assert.equal(fs.readFileSync(path.join(moduleA, CJ, STAGE('MODULEA')), 'utf8'), 'package moduleA\n// stage\n');
      assert.equal(fs.readFileSync(path.join(moduleB, CJ, ABI), 'utf8'), 'package moduleB\n// generated\n');
      assert.equal(fs.readFileSync(path.join(moduleB, CJ, STAGE('MODULEB')), 'utf8'), '// stale moduleB\n');
      assert.equal(digest(moduleA) === digest(moduleB), false);
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('generation removal branch only removes inside the owning module', () => {
    const {root, moduleA, moduleB} = createProject();
    try {
      const siblingBefore = digest(moduleB);
      syncGeneratedFile(moduleA, path.join(moduleA, CJ, ABI), undefined);
      assert.equal(fs.existsSync(path.join(moduleA, CJ, ABI)), false);
      syncGeneratedFile(moduleA, path.join(moduleA, CJ, 'never_generated.cj'), undefined);
      assert.throws(() => syncGeneratedFile(moduleA, path.join(moduleB, CJ, ABI), undefined), INVALID);
      assert.equal(fs.readFileSync(path.join(moduleB, CJ, ABI), 'utf8'), '// stale moduleB\n');
      assert.equal(digest(moduleB), siblingBefore);
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('src-dir escaping to the sibling module is rejected before any write', () => {
    const {root, moduleA, moduleB} = createProject();
    try {
      const siblingBefore = digest(moduleB);
      const ownBefore = digest(moduleA);
      const escaping = path.resolve(moduleA, '..', 'moduleB', CJ);
      assert.throws(() => syncGeneratedFile(moduleA, path.join(escaping, ABI), 'package moduleA\n'), INVALID);
      assert.throws(() => syncGeneratedFile(moduleA, path.join(escaping, 'brand_new.cj'), 'x'), INVALID);
      assert.throws(() => checkOutputPath(moduleA, path.join(escaping, STAGE('MODULEB'))), INVALID);
      assert.equal(fs.existsSync(path.join(escaping, 'brand_new.cj')), false);
      assert.equal(digest(moduleB), siblingBefore);
      assert.equal(digest(moduleA), ownBefore);
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('escaping target with a missing parent reports the boundary, not ENOENT, and creates nothing', () => {
    const {root, moduleA, moduleB} = createProject();
    try {
      const siblingBefore = digest(moduleB);
      const missing = path.join(moduleB, 'src', 'main', 'cangjie-new');
      assert.throws(() => syncGeneratedFile(moduleA, path.join(missing, ABI), 'x'),
        (e) => INVALID.test(e.message) && e.code === undefined);
      assert.throws(() => checkOutputPath(moduleA, path.join(missing, ABI)), INVALID);
      assert.equal(fs.existsSync(missing), false);
      assert.equal(digest(moduleB), siblingBefore);
      // A missing parent inside the owning module is allowed and is created by the write.
      const own = path.join(moduleA, 'src', 'main', 'cangjie-new', ABI);
      checkOutputPath(moduleA, own);
      syncGeneratedFile(moduleA, own, 'x');
      assert.equal(fs.readFileSync(own, 'utf8'), 'x');
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('output equal to the module directory or above it is rejected', () => {
    const {root, moduleA} = createProject();
    try {
      assert.throws(() => checkOutputPath(moduleA, moduleA), INVALID);
      assert.throws(() => checkOutputPath(moduleA, root), INVALID);
      assert.throws(() => checkOutputPath(moduleA, path.join(moduleA, '..', 'moduleA')), INVALID);
      checkOutputPath(moduleA, path.join(moduleA, CJ, ABI));
      checkOutputPath(moduleA, path.join(moduleA, CJ, ABI).toUpperCase());
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('src-dir linked (junction) to the sibling module is rejected and nothing is written through it', () => {
    const {root, moduleA, moduleB} = createProject();
    const junction = path.join(moduleA, 'src', 'main', 'cangjie-linked');
    try {
      const siblingBefore = digest(moduleB);
      linkDirectory(path.join(moduleB, CJ), junction);
      assert.throws(() => syncGeneratedFile(moduleA, path.join(junction, ABI), 'package moduleA\n'), INVALID);
      assert.throws(() => syncGeneratedFile(moduleA, path.join(junction, 'brand_new.cj'), 'x'), INVALID);
      assert.equal(fs.existsSync(path.join(moduleB, CJ, 'brand_new.cj')), false);
      assert.equal(digest(moduleB), siblingBefore);
    } finally {
      removeLink(junction);
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('declaration cleanup removes only .d.ts files of the owning module', () => {
    const {root, moduleA, moduleB} = createProject();
    try {
      const siblingBefore = digest(moduleB);
      const idl = path.join(moduleA, CJ, 'ark_interop_api');
      write(path.join(idl, 'shared', 'keep.cj'), '// user\n');
      write(path.join(idl, 'shared', 'keep.cjo'), '// user\n');
      removeGeneratedFiles(moduleA, idl, '.d.ts');
      assert.deepEqual(walkSync(idl).sort(), [path.join('shared', 'keep.cj'), path.join('shared', 'keep.cjo')]);
      assert.equal(fs.readFileSync(path.join(moduleA, CJ, ABI), 'utf8'), '// stale moduleA\n');
      assert.equal(digest(moduleB), siblingBefore);
      removeGeneratedFiles(moduleA, path.join(moduleA, CJ, 'not_exist'), '.d.ts');
      removeGeneratedFiles(moduleA, path.join(moduleA, 'cjpm.toml'), '.d.ts');
      assert.equal(fs.readFileSync(path.join(moduleA, 'cjpm.toml'), 'utf8').length > 0, true);
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('declaration cleanup pointing at the sibling module is rejected and its declarations survive', () => {
    const {root, moduleA, moduleB} = createProject();
    try {
      const siblingBefore = digest(moduleB);
      const siblingIdl = path.join(moduleB, CJ, 'ark_interop_api');
      assert.throws(() => removeGeneratedFiles(moduleA, siblingIdl, '.d.ts'), INVALID);
      assert.equal(fs.readFileSync(path.join(siblingIdl, 'shared', 'types.d.ts'), 'utf8'), '// moduleB shared\n');
      assert.equal(digest(moduleB), siblingBefore);
    } finally {
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('declaration cleanup never follows a linked idl directory or a linked subdirectory', () => {
    const {root, moduleA, moduleB} = createProject();
    const ownIdl = path.join(moduleA, CJ, 'ark_interop_api');
    const linkedIdl = path.join(moduleA, CJ, 'ark_interop_linked');
    const linkedSub = path.join(ownIdl, 'shared_link');
    try {
      const siblingBefore = digest(moduleB);
      linkDirectory(path.join(moduleB, CJ, 'ark_interop_api'), linkedIdl);
      assert.throws(() => removeGeneratedFiles(moduleA, linkedIdl, '.d.ts'), INVALID);
      linkDirectory(path.join(moduleB, CJ, 'ark_interop_api', 'shared'), linkedSub);
      removeGeneratedFiles(moduleA, ownIdl, '.d.ts');
      assert.equal(fs.existsSync(path.join(ownIdl, 'shared', 'types.d.ts')), false);
      assert.equal(fs.existsSync(path.join(ownIdl, 'moduleA', 'only.d.ts')), false);
      assert.equal(fs.readFileSync(path.join(moduleB, CJ, 'ark_interop_api', 'shared', 'types.d.ts'), 'utf8'),
        '// moduleB shared\n');
      assert.equal(digest(moduleB), siblingBefore);
      assert.deepEqual(walkSync(ownIdl), []);
    } finally {
      removeLink(linkedSub);
      removeLink(linkedIdl);
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('a linked file at the generated path is refused', () => {
    const {root, moduleA, moduleB} = createProject();
    const target = path.join(moduleA, CJ, ABI);
    const backup = path.join(moduleA, CJ, 'entry.backup');
    try {
      const siblingBefore = digest(moduleB);
      fs.renameSync(target, backup);
      try {
        fs.symlinkSync(path.join(moduleB, CJ, ABI), target, 'file');
      } catch (e) {
        if (e.code !== 'EPERM') {
          throw e;
        }
        skipped.push('file symlink creation needs Developer Mode or administrator rights');
        return;
      }
      assert.throws(() => syncGeneratedFile(moduleA, target, 'x'), INVALID);
      assert.equal(fs.readFileSync(path.join(moduleB, CJ, ABI), 'utf8'), '// stale moduleB\n');
      assert.equal(digest(moduleB), siblingBefore);
    } finally {
      removeLink(target);
      if (fs.existsSync(backup)) {
        fs.renameSync(backup, target);
      }
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('HAR file list excludes links and the copy whitelist stays below the source directory', async () => {
    const {root, moduleA, moduleB} = createProject();
    const junction = path.join(moduleA, CJ, 'linked_dir');
    try {
      const siblingBefore = digest(moduleB);
      linkDirectory(path.join(moduleB, CJ), junction);
      write(path.join(moduleA, CJ, 'pkg1', 'a.cjo'), 'a');
      write(path.join(moduleA, CJ, 'pkg1', 'b.cjo'), 'b');
      write(path.join(moduleA, CJ, 'pkg2', 'c.cjo'), 'c');
      write(path.join(moduleA, CJ, 'libs.so'), 'so');
      const har = walkSync(moduleA).map((rel) => rel.split(path.sep).join('/'));
      assert.equal(har.includes('src/main/cangjie/linked_dir/ability_mainability_entry.cj'), false);
      assert.equal(har.includes('src/main/cangjie/pkg1/a.cjo'), true);
      assert.deepEqual(walkSyncWithFilter(path.join(moduleA, CJ), '.cjo', ['pkg2']).sort(),
        [path.join('pkg1', 'a.cjo'), path.join('pkg1', 'b.cjo')]);
      const dest = path.join(moduleA, 'build', 'har');
      // The second entry resolves to the existing stale entry of the sibling module and must not be carried.
      const srcDir = path.join(moduleA, CJ);
      const escapingEntry = path.relative(srcDir, path.join(moduleB, CJ, ABI));
      assert.equal(path.resolve(srcDir, escapingEntry), path.join(moduleB, CJ, ABI));
      const linkedEntry = path.join('linked_dir', ABI);
      await copySpecifiedFiles(['pkg1/a.cjo', escapingEntry, linkedEntry, 'missing.cjo'], srcDir, dest);
      assert.deepEqual(walkSync(dest), [path.join('pkg1', 'a.cjo')]);
      const sdkLink = path.join(srcDir, 'sdk_libs');
      write(path.join(moduleA, 'runtime', 'libstd.so'), 'std');
      linkDirectory(path.join(moduleA, 'runtime'), sdkLink);
      const sdkEntry = path.join('sdk_libs', 'libstd.so');
      await copySpecifiedFiles([sdkEntry], srcDir, dest, moduleA);
      assert.equal(fs.readFileSync(path.join(dest, sdkEntry), 'utf8'), 'std');
      removeLink(sdkLink);
      // Without the boundary the escaping entry would be written to destPath/escapingEntry, i.e. outside the module.
      assert.equal(fs.existsSync(path.resolve(dest, escapingEntry)), false);
      assert.deepEqual(fs.readdirSync(root), ['project']);
      assert.equal(digest(moduleB), siblingBefore);
      assert.equal(walkSync(moduleB).some((rel) => rel.endsWith('brand_new.cj')), false);
    } finally {
      removeLink(junction);
      fs.rmSync(root, {recursive: true, force: true});
    }
  });

  await test('non-flat HAR collection keeps the package layout, applies the include filter and leaves the sibling ' +
    'module untouched', async () => {
    const project = createHarProject();
    try {
      const siblingBefore = digest(project.moduleB);
      await collectBuildOutput(harCollector(project), project, true);
      // .so and .cjo of the included packages go to cjbins/<package>, macro cjo through the whitelist, declared
      // prebuilt libraries stay as before; .cached, packages that are not included and other file types are dropped.
      assert.deepEqual(collected(project), NON_FLAT_HAR);
      assert.equal(fs.readFileSync(path.join(project.libs, 'cjbins', 'moduleA', 'moduleA.cjo'), 'utf8'),
        'moduleA cjo');
      assert.equal(fs.readFileSync(path.join(project.libs, 'native', 'native.cjo'), 'utf8'), 'native');
      assert.equal(digest(project.moduleB), siblingBefore);
      assert.deepEqual(fs.readdirSync(path.join(project.root)), ['project']);
    } finally {
      fs.rmSync(project.root, {recursive: true, force: true});
    }
  });

  await test('non-flat HAR collection never follows a linked directory inside the build output or the macro output',
    async () => {
      const project = createHarProject();
      const siblingRelease = path.join(project.moduleB, 'build', 'intermediates', 'cj', 'build', 'default',
        'release');
      const linkedBuild = path.join(project.release, 'dep1', 'linked');
      const linkedMacro = path.join(project.macro, 'linked');
      try {
        write(path.join(siblingRelease, 'moduleB', 'libmoduleB.so'), 'moduleB so');
        write(path.join(siblingRelease, 'moduleB', 'moduleB.cjo'), 'moduleB cjo');
        linkDirectory(siblingRelease, linkedBuild);
        linkDirectory(siblingRelease, linkedMacro);
        const siblingBefore = digest(project.moduleB);
        await collectBuildOutput(harCollector(project), project, true);
        // Without the boundary the sibling artifacts would be collected as cjbins/dep1/linked/moduleB/*.
        assert.deepEqual(collected(project), NON_FLAT_HAR);
        assert.equal(digest(project.moduleB), siblingBefore);
        assert.equal(fs.lstatSync(linkedBuild).isSymbolicLink(), true);
        assert.equal(fs.lstatSync(linkedMacro).isSymbolicLink(), true);
      } finally {
        removeLink(linkedBuild);
        removeLink(linkedMacro);
        fs.rmSync(project.root, {recursive: true, force: true});
      }
    });

  await test('flat collection of HAP/HSP modules and of a HAR with flattenLibs keeps flattening .so files only and ' +
    'never follows links', async () => {
    const project = createHarProject();
    const siblingRelease = path.join(project.moduleB, 'build', 'intermediates', 'cj', 'build', 'default',
      'release');
    const linkedBuild = path.join(project.release, 'dep1', 'linked');
    try {
      write(path.join(siblingRelease, 'moduleB', 'libmoduleB.so'), 'moduleB so');
      write(path.join(siblingRelease, 'moduleB', 'moduleB.cjo'), 'moduleB cjo');
      linkDirectory(siblingRelease, linkedBuild);
      const siblingBefore = digest(project.moduleB);
      for (const collector of [
        harCollector(project),
        new CangjieHapDependency('arm64-v8a', {}, [path.join(project.root, 'project')])
      ]) {
        await collectBuildOutput(collector, project, false);
        assert.deepEqual(collected(project), ['libmoduleA.so', 'libnative.so', 'loose.so']);
      }
      assert.equal(digest(project.moduleB), siblingBefore);
    } finally {
      removeLink(linkedBuild);
      fs.rmSync(project.root, {recursive: true, force: true});
    }
  });

  for (const [name, createCollector] of [
    ['CangjieDependency', (project) => new CangjieDependency('arm64-v8a', {}, undefined, [project.moduleA])],
    ['CangjieHapDependency', (project) => new CangjieHapDependency('arm64-v8a', {}, [project.moduleA])]
  ]) {
    await test(`${name} doCopyDependencies keeps approved .so files and rejects other roots and directory links`,
      async () => {
        const project = createProject();
        const out = path.join(project.moduleA, 'build', 'deps-output');
        const approved = path.join(project.moduleA, 'libs', 'libapproved.so');
        const outsideDir = path.join(project.moduleB, 'libs');
        const outside = path.join(outsideDir, 'liboutside.so');
        const linkedDir = path.join(project.moduleA, 'linked_libs');
        try {
          fs.mkdirSync(out, {recursive: true});
          write(approved, 'approved');
          write(outside, 'outside');
          linkDirectory(outsideDir, linkedDir);

          const collectorWith = (files) => {
            const collector = createCollector(project);
            collector.dependenciesMap.set('approved', files);
            return collector;
          };

          await collectorWith([approved]).doCopyDependencies(out, false);
          assert.deepEqual(walkSync(out), ['libapproved.so']);

          for (const files of [[outside], [linkedDir]]) {
            await assert.rejects(collectorWith(files).doCopyDependencies(out, false),
              /Dependency path is not allowed/);
            assert.deepEqual(walkSync(out), ['libapproved.so']);
          }

          const cjo = path.join(outsideDir, 'approved.cjo');
          const target = path.join(out, 'actual');
          const link = path.join(out, 'approved');
          write(cjo, 'approved module');
          const collector = collectorWith([cjo]);
          collector.dependencyRoots.push(project.moduleB);
          linkDirectory(outsideDir, link);
          await assert.rejects(collector.doCopyDependencies(out, true), INVALID);
          removeLink(link);
          fs.mkdirSync(target);
          linkDirectory(target, link);
          await collector.doCopyDependencies(out, true);
          assert.equal(fs.readFileSync(path.join(target, 'approved.cjo'), 'utf8'), 'approved module');
          removeLink(link);

          const version = approved + '.1';
          write(version, 'versioned');
          try {
            fs.symlinkSync(version, path.join(path.dirname(approved), 'libalias.so'), 'file');
          } catch (e) {
            if (e.code !== 'EPERM') {
              throw e;
            }
            skipped.push(name + ' versioned file link requires symlink privileges');
            return;
          }
          await collectorWith([path.dirname(approved)]).doCopyDependencies(out, false);
          assert.equal(fs.readFileSync(path.join(out, 'libalias.so'), 'utf8'), 'versioned');
        } finally {
          removeLink(linkedDir);
          fs.rmSync(project.root, {recursive: true, force: true});
        }
      });
  }
}

main().then(() => {
  for (const item of skipped) {
    console.log(`SKIP ${item}`);
  }
  console.log(`generated-output-boundary: ${passed} passed, ${failed} failed, ${skipped.length} skipped`);
});
