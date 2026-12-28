import test from 'node:test';
import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import { HttpError } from '../src/types.js';
import { issuer, jwtSecret, token } from './helpers.js';
const options = { secret: jwtSecret, issuer };
test('JWT: Java-compatible HS256 claims are accepted', () => {
  const user = verifyInternalJwt(token('s1'), 's1', options);
  assert.equal(user.userId, '101'); assert.deepEqual(user.roleIds, [1, '2']);
});
test('JWT: missing token is 401', () => assert.throws(() => verifyInternalJwt(undefined, 's1', options), (error: unknown) => error instanceof HttpError && error.status === 401));
test('JWT: Java nullable deptId and string Long IDs are accepted without precision loss', () => {
  const user = verifyInternalJwt(token('s1', { userId: '9223372036854775807', deptId: null, roleIds: ['9007199254740993'] }), 's1', options);
  assert.equal(user.deptId, null); assert.equal(user.userId, '9223372036854775807');
});
test('JWT: expired token is 401', () => assert.throws(() => verifyInternalJwt(token('s1', { iat: 1, exp: 2 }), 's1', options), /Expired/));
test('JWT: tampered signature is rejected', () => {
  const original = token('s1');
  const parts = original.split('.'); parts[1] = Buffer.from(JSON.stringify({ userId: 'evil' })).toString('base64url');
  assert.throws(() => verifyInternalJwt(parts.join('.'), 's1', options), /signature/);
});
test('JWT: wrong session is 403', () => assert.throws(() => verifyInternalJwt(token('other'), 's1', options), (error: unknown) => error instanceof HttpError && error.status === 403));
test('JWT: wrong issuer and future issue time are rejected', () => {
  assert.throws(() => verifyInternalJwt(token('s1', { iss: 'attacker' }), 's1', options), /issuer/);
  const iat = Math.floor(Date.now() / 1000) + 1000;
  assert.throws(() => verifyInternalJwt(token('s1', { iat, exp: iat + 300 }), 's1', options), /not yet valid/);
});
test('JWT: algorithm confusion and invalid role claims are rejected', () => {
  const original = token('s1').split('.');
  const header = Buffer.from(JSON.stringify({ alg: 'none' })).toString('base64url');
  const input = `${header}.${original[1]}`;
  const invalid = `${input}.${createHmac('sha256', jwtSecret).update(input).digest('base64url')}`;
  assert.throws(() => verifyInternalJwt(invalid, 's1', options), /claims/);
  assert.throws(() => verifyInternalJwt(token('s1', { roleIds: [{}] as never }), 's1', options), /claims/);
});
