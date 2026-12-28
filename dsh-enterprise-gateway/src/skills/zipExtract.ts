import { constants, lstatSync, mkdirSync, openSync, closeSync, realpathSync, writeFileSync } from 'node:fs';
import { basename, dirname, join, resolve, sep } from 'node:path';
import { inflateRawSync } from 'node:zlib';

export interface ZipLimits { maxArchiveBytes: number; maxTotalBytes: number; maxFileBytes: number; maxEntries: number }
const defaults: ZipLimits = { maxArchiveBytes: 20 * 1024 * 1024, maxTotalBytes: 50 * 1024 * 1024, maxFileBytes: 5 * 1024 * 1024, maxEntries: 200 };
const crcTable = Uint32Array.from({ length: 256 }, (_, value) => {
  for (let bit = 0; bit < 8; bit++) value = value & 1 ? 0xedb88320 ^ (value >>> 1) : value >>> 1;
  return value >>> 0;
});

/** Central-directory sizes are checked before inflating; actual size and CRC are checked before writing. */
export function extractZipToDirectory(buffer: Buffer, targetDir: string, limits: Partial<ZipLimits> = {}): string[] {
  const cap = { ...defaults, ...limits };
  if (Object.values(cap).some(value => !Number.isSafeInteger(value) || value < 1)) throw new Error('Invalid ZIP limits');
  if (buffer.length > cap.maxArchiveBytes) throw new Error('ZIP archive exceeds size limit');
  let eocd = -1;
  for (let offset = buffer.length - 22; offset >= Math.max(0, buffer.length - 22 - 65535); offset--) {
    if (buffer.readUInt32LE(offset) === 0x06054b50 && offset + 22 + buffer.readUInt16LE(offset + 20) === buffer.length) { eocd = offset; break; }
  }
  if (eocd < 0) throw new Error('Invalid ZIP end of central directory');
  const count = buffer.readUInt16LE(eocd + 10);
  const centralSize = buffer.readUInt32LE(eocd + 12);
  const centralOffset = buffer.readUInt32LE(eocd + 16);
  if (count === 0xffff || centralSize === 0xffffffff || centralOffset === 0xffffffff ||
    (eocd >= 20 && buffer.readUInt32LE(eocd - 20) === 0x07064b50)) throw new Error('ZIP64 is not supported');
  if (buffer.readUInt16LE(eocd + 4) || buffer.readUInt16LE(eocd + 6) || buffer.readUInt16LE(eocd + 8) !== count) throw new Error('Multi-disk ZIP is not supported');
  if (count > cap.maxEntries) throw new Error('ZIP entry count exceeds limit');
  if (centralOffset + centralSize !== eocd) throw new Error('Invalid ZIP central directory bounds');
  let root = resolve(targetDir);
  const missing: string[] = [];
  let ancestor = root;
  while (true) {
    try {
      const info = lstatSync(ancestor);
      // Only macOS system aliases may be symlink ancestors; the target itself may never be one.
      const systemAlias = ancestor !== root && process.platform === 'darwin' && ['/tmp', '/var'].includes(ancestor);
      if (info.isSymbolicLink() ? !systemAlias : !info.isDirectory()) throw new Error('Unsafe ZIP target directory');
      root = realpathSync(ancestor);
      if (info.isSymbolicLink() && (root !== `/private${ancestor}` || !lstatSync(root).isDirectory())) throw new Error('Unsafe ZIP target directory');
      break;
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error;
      missing.unshift(basename(ancestor)); ancestor = dirname(ancestor);
    }
  }
  // Create only below the canonical ancestor, checking components that appeared in the meantime.
  for (const part of missing) {
    root = join(root, part);
    try { const info = lstatSync(root); if (info.isSymbolicLink() || !info.isDirectory()) throw new Error('Unsafe ZIP target directory'); }
    catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error; mkdirSync(root, { mode: 0o700 }); }
  }
  const files: string[] = [];
  const seen = new Set<string>();
  let total = 0;
  let cursor = centralOffset;
  for (let index = 0; index < count; index++) {
    if (cursor + 46 > eocd || buffer.readUInt32LE(cursor) !== 0x02014b50) throw new Error('Invalid ZIP central entry');
    const flags = buffer.readUInt16LE(cursor + 8);
    const method = buffer.readUInt16LE(cursor + 10);
    const crc = buffer.readUInt32LE(cursor + 16);
    const compressedSize = buffer.readUInt32LE(cursor + 20);
    const size = buffer.readUInt32LE(cursor + 24);
    const nameLength = buffer.readUInt16LE(cursor + 28);
    const extraLength = buffer.readUInt16LE(cursor + 30);
    const commentLength = buffer.readUInt16LE(cursor + 32);
    const attributes = buffer.readUInt32LE(cursor + 38);
    const localOffset = buffer.readUInt32LE(cursor + 42);
    const end = cursor + 46 + nameLength + extraLength + commentLength;
    if (end > eocd || !nameLength) throw new Error('Invalid ZIP entry bounds');
    if ([compressedSize, size, localOffset].includes(0xffffffff)) throw new Error('ZIP64 is not supported');
    if (buffer.readUInt16LE(cursor + 34)) throw new Error('Multi-disk ZIP is not supported');
    for (let extra = cursor + 46 + nameLength; extra < cursor + 46 + nameLength + extraLength;) {
      if (extra + 4 > cursor + 46 + nameLength + extraLength) throw new Error('Invalid ZIP extra field');
      const field = buffer.readUInt16LE(extra); const length = buffer.readUInt16LE(extra + 2);
      if (field === 1) throw new Error('ZIP64 is not supported');
      extra += 4 + length;
      if (extra > cursor + 46 + nameLength + extraLength) throw new Error('Invalid ZIP extra field');
    }
    if (flags & (1 | 0x40 | 0x2000) || ![0, 8].includes(method)) throw new Error('Encrypted or unsupported ZIP entry');
    if (((attributes >>> 16) & 0o170000) === 0o120000) throw new Error('ZIP symlink denied');
    const nameBytes = buffer.subarray(cursor + 46, cursor + 46 + nameLength);
    const name = new TextDecoder('utf-8', { fatal: true }).decode(nameBytes);
    const parts = name.split('/');
    if (name.startsWith('/') || name.includes('\\') || name.includes('\0') || /^[A-Za-z]:/.test(name) || parts.includes('..')) throw new Error('ZIP path traversal denied');
    const directory = name.endsWith('/');
    const path = parts.filter(part => part && part !== '.').join('/');
    if (!path || path === '.ready' || seen.has(path)) throw new Error('Invalid or duplicate ZIP path');
    seen.add(path);
    total += size;
    if (size > cap.maxFileBytes || total > cap.maxTotalBytes) throw new Error('ZIP uncompressed size exceeds limit');
    if (compressedSize > 0 && size > 1024 * 1024 && size / compressedSize > 100) throw new Error('ZIP bomb compression ratio denied');
    if (localOffset + 30 > centralOffset || buffer.readUInt32LE(localOffset) !== 0x04034b50) throw new Error('Invalid ZIP local header');
    const localNameLength = buffer.readUInt16LE(localOffset + 26);
    const dataOffset = localOffset + 30 + localNameLength + buffer.readUInt16LE(localOffset + 28);
    if (dataOffset + compressedSize > centralOffset || buffer.readUInt16LE(localOffset + 6) !== flags || buffer.readUInt16LE(localOffset + 8) !== method ||
      !buffer.subarray(localOffset + 30, localOffset + 30 + localNameLength).equals(nameBytes)) throw new Error('ZIP local header mismatch');
    cursor = end;
    if (parts.some(part => ['__MACOSX', '.DS_Store', '__pycache__', '.git'].includes(part))) continue;
    const compressed = buffer.subarray(dataOffset, dataOffset + compressedSize);
    const data = method === 0 ? compressed : inflateRawSync(compressed, { maxOutputLength: Math.min(size + 1, cap.maxFileBytes + 1) });
    if (data.length !== size) throw new Error('ZIP uncompressed size mismatch');
    let actualCrc = 0xffffffff;
    for (const byte of data) actualCrc = crcTable[(actualCrc ^ byte) & 255]! ^ (actualCrc >>> 8);
    if (((actualCrc ^ 0xffffffff) >>> 0) !== crc) throw new Error('ZIP CRC mismatch');
    if (/\.(exe|dll|so|dylib|bin|msi|com)$/i.test(path) ||
      ['7f454c46', 'feedface', 'feedfacf', 'cefaedfe', 'cffaedfe', 'cafebabe'].includes(data.subarray(0, 4).toString('hex')) ||
      data.subarray(0, 2).toString('ascii') === 'MZ') throw new Error('Unsafe native binary in ZIP');
    const destination = resolve(root, path);
    if (!destination.startsWith(root + sep)) throw new Error('ZIP path traversal denied');
    let current = root;
    for (const part of (directory ? path : path.split('/').slice(0, -1).join('/')).split('/').filter(Boolean)) {
      current = join(current, part);
      try { const info = lstatSync(current); if (info.isSymbolicLink() || !info.isDirectory()) throw new Error('Unsafe ZIP target directory'); }
      catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error; mkdirSync(current, { mode: 0o700 }); }
    }
    if (directory) { if (size) throw new Error('ZIP directory contains data'); continue; }
    const fd = openSync(destination, constants.O_WRONLY | constants.O_CREAT | constants.O_EXCL | constants.O_NOFOLLOW, 0o600);
    try { writeFileSync(fd, data); } finally { closeSync(fd); }
    files.push(path);
  }
  if (cursor !== centralOffset + centralSize) throw new Error('ZIP central directory size mismatch');
  return files.sort();
}
