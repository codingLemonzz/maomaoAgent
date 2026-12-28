import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile, mkdir, mkdtemp, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, join } from 'node:path';
import { extractZipToDirectory } from '../src/skills/zipExtract.js';
import { temporaryDirectory } from './helpers.js';
import { zip } from './fixtures/zip.js';

test('ZIP: existing and new targets under real os.tmpdir() and /tmp work', { skip: !['darwin', 'linux'].includes(process.platform) }, async () => {
  const temp = await mkdtemp(join(tmpdir(), 'gateway-zip-'));
  const newTmpTarget = join('/tmp', `${basename(temp)}-target`);
  try {
    for (const target of [temp, join(temp, 'missing', 'target'), join(newTmpTarget, 'nested')]) {
      assert.deepEqual(extractZipToDirectory(zip([{ name: 'scripts/test.py', data: 'print("ok")' }]), target), ['scripts/test.py']);
      assert.equal(await readFile(join(target, 'scripts/test.py'), 'utf8'), 'print("ok")');
    }
  } finally { await rm(temp, { recursive: true, force: true }); await rm(newTmpTarget, { recursive: true, force: true }); }
});

test('ZIP: STORED/DEFLATE, nested UTF-8 paths, directories, comments and noise stripping', async () => {
  const temp = await temporaryDirectory();
  try {
    const archive = zip([{ name: 'SKILL.md', data: '# Skill' }, { name: 'scripts/' }, { name: 'scripts/分析.py', data: 'print("你好")', method: 8 },
      { name: '__MACOSX/._SKILL.md', data: 'noise' }, { name: '.DS_Store' }, { name: 'scripts/__pycache__/x.pyc' }, { name: '.git/config' }]);
    archive.writeUInt16LE(7, archive.length - 2);
    const files = extractZipToDirectory(Buffer.concat([archive, Buffer.from('comment')]), temp.root);
    assert.deepEqual(files, ['SKILL.md', 'scripts/分析.py']);
    assert.equal(await readFile(join(temp.root, files[1]!), 'utf8'), 'print("你好")');
  } finally { await temp.cleanup(); }
});

test('ZIP: traversal, symlinks, binaries, bombs and malformed archives are rejected', async t => {
  const cases: [string, Buffer, RegExp][] = [];
  for (const name of ['../escape', '/absolute', '\\server\\file', 'a\\b', 'C:escape', 'a/../b', 'a\0b']) cases.push([name, zip([{ name }]), /path traversal/]);
  cases.push(['symlink', zip([{ name: 'link', attributes: (0o120777 << 16) >>> 0, data: 'outside' }]), /symlink/]);
  for (const name of ['x.exe', 'x.DLL', 'x.so', 'x.dylib', 'x.bin', 'x.msi', 'x.com']) cases.push([name, zip([{ name }]), /native binary/]);
  for (const magic of ['7f454c46', 'feedface', 'feedfacf', 'cefaedfe', 'cffaedfe', 'cafebabe', '4d5a']) cases.push([magic, zip([{ name: 'script.py', data: Buffer.from(magic, 'hex') }]), /native binary/]);
  cases.push(['ratio', zip([{ name: 'bomb', data: Buffer.alloc(1024 * 1024 + 1), method: 8 }]), /compression ratio/]);
  cases.push(['file size', zip([{ name: 'huge', size: 5 * 1024 * 1024 + 1 }]), /size exceeds/]);
  cases.push(['archive size', Buffer.alloc(20 * 1024 * 1024 + 1), /archive exceeds/]);
  cases.push(['entry count', zip(Array.from({ length: 201 }, (_, i) => ({ name: `${i}.txt` }))), /entry count/]);
  cases.push(['encryption', zip([{ name: 'a', flags: 1 }]), /Encrypted/]);
  cases.push(['compression method', zip([{ name: 'a', method: 99 }]), /unsupported/]);
  cases.push(['size mismatch', zip([{ name: 'a', data: 'x', size: 2 }]), /size mismatch/]);
  cases.push(['duplicate', zip([{ name: 'a' }, { name: './a' }]), /duplicate/]);
  cases.push(['reserved marker', zip([{ name: '.ready' }]), /Invalid/]);
  const corrupt = zip([{ name: 'a', data: 'text' }]); corrupt[31] = 0;
  cases.push(['CRC', corrupt, /CRC/]);
  const zip64 = zip([]); zip64.writeUInt16LE(0xffff, 10); cases.push(['ZIP64', zip64, /ZIP64/]);
  const multiDisk = zip([]); multiDisk.writeUInt16LE(1, 4); cases.push(['multi disk', multiDisk, /Multi-disk/]);
  cases.push(['truncated', zip([{ name: 'a' }]).subarray(0, 35), /Invalid ZIP/]);
  for (const [name, archive, error] of cases) await t.test(name, async () => {
    const temp = await temporaryDirectory();
    try { assert.throws(() => extractZipToDirectory(archive, temp.root), error); } finally { await temp.cleanup(); }
  });
});

test('ZIP: total size limit and existing destination symlinks cannot be bypassed', async () => {
  const temp = await temporaryDirectory();
  try {
    assert.throws(() => extractZipToDirectory(zip([{ name: 'a', data: '1234' }, { name: 'b', data: '5678' }]), join(temp.root, 'total'), { maxTotalBytes: 7 }), /size exceeds/);
    await mkdir(join(temp.root, 'outside'));
    await mkdir(join(temp.root, 'target'));
    await symlink(join(temp.root, 'outside'), join(temp.root, 'target', 'nested'));
    assert.throws(() => extractZipToDirectory(zip([{ name: 'nested/escape' }]), join(temp.root, 'target')), /Unsafe/);
    assert.throws(() => extractZipToDirectory(zip([]), join(temp.root, 'target/nested')), /Unsafe/);
    assert.throws(() => extractZipToDirectory(zip([]), join(temp.root, 'target/nested/new/target')), /Unsafe/);
    await symlink(join(temp.root, 'missing'), join(temp.root, 'dangling'));
    assert.throws(() => extractZipToDirectory(zip([]), join(temp.root, 'dangling')), /Unsafe/);
    assert.throws(() => extractZipToDirectory(zip([]), join(temp.root, 'dangling/new')), /Unsafe/);
    await writeFile(join(temp.root, 'file'), 'existing file');
    assert.throws(() => extractZipToDirectory(zip([]), join(temp.root, 'file')), /Unsafe/);
    await symlink(join(temp.root, 'file'), join(temp.root, 'target/existing-file'));
    assert.throws(() => extractZipToDirectory(zip([{ name: 'existing-file', data: 'replacement' }]), join(temp.root, 'target')), /EEXIST|ELOOP/);
    assert.equal(await readFile(join(temp.root, 'file'), 'utf8'), 'existing file');
  } finally { await temp.cleanup(); }
});
