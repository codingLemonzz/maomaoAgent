import { createHmac, timingSafeEqual } from 'node:crypto';
import { HttpError, type UserClaims } from '../types.js';

export interface JwtOptions { secret: string; issuer: string; now?: () => number }
export function verifyInternalJwt(token: string | undefined, sessionId: string, options: JwtOptions): UserClaims {
  if (!token) throw new HttpError(401, 'Missing X-Internal-User-Token');
  if (token.length > 16384) throw new HttpError(401, 'Internal JWT too large');
  if (Buffer.byteLength(options.secret) < 32) throw new Error('Internal JWT secret must contain at least 32 UTF-8 bytes');
  const parts = token.split('.');
  if (parts.length !== 3 || parts.some(part => !/^[A-Za-z0-9_-]+$/.test(part))) throw new HttpError(401, 'Invalid internal JWT');
  const [header, payload, signature] = parts as [string, string, string];
  const expected = createHmac('sha256', options.secret).update(`${header}.${payload}`).digest();
  const actual = Buffer.from(signature, 'base64url');
  if (actual.length !== expected.length || !timingSafeEqual(actual, expected)) throw new HttpError(401, 'Invalid internal JWT signature');
  let claims: UserClaims;
  try {
    const metadata = JSON.parse(Buffer.from(header, 'base64url').toString()) as Record<string, unknown>;
    if (metadata.alg !== 'HS256' || (metadata.typ !== undefined && metadata.typ !== 'JWT') || metadata.crit !== undefined) throw new Error();
    const data: unknown = JSON.parse(Buffer.from(payload, 'base64url').toString());
    if (!data || typeof data !== 'object') throw new Error();
    claims = data as UserClaims;
    for (const id of [claims.userId, ...(claims.deptId === null ? [] : [claims.deptId])]) {
      if (!((typeof id === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(id)) || (typeof id === 'number' && Number.isSafeInteger(id) && id >= 0))) throw new Error();
    }
    if (!Array.isArray(claims.roleIds) || claims.roleIds.some(id => !((typeof id === 'string' && /^[1-9][0-9]*$/.test(id)) || (typeof id === 'number' && Number.isSafeInteger(id) && id > 0))) ||
      typeof claims.sessionId !== 'string' || (claims.scope !== undefined && typeof claims.scope !== 'string') || typeof claims.traceId !== 'string' || !claims.traceId ||
      !Number.isSafeInteger(claims.iat) || claims.iat < 0 || !Number.isSafeInteger(claims.exp) || claims.exp <= claims.iat || claims.exp - claims.iat > 7200 || claims.iss !== options.issuer) throw new Error();
  } catch { throw new HttpError(401, 'Invalid internal JWT claims or issuer'); }
  const now = Math.floor((options.now?.() ?? Date.now()) / 1000);
  if (claims.exp <= now || claims.iat > now) throw new HttpError(401, 'Expired or not yet valid internal JWT');
  if (claims.sessionId !== sessionId) throw new HttpError(403, 'JWT session mismatch');
  return claims;
}
