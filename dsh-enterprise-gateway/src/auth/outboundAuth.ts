import { validateHeaderName, validateHeaderValue } from 'node:http';
import { HttpError, type OutboundAuth } from '../types.js';

/** Service credentials and the employee JWT are independent authentication layers. */
export function buildOutboundAuthHeaders(target: OutboundAuth, userJwt: string): Record<string, string> {
  if (target.authType !== undefined && !['NONE', 'BEARER', 'API_KEY', 'INTERNAL_JWT'].includes(target.authType)) throw new HttpError(400, 'Invalid outbound authType');
  for (const key of ['authHeader', 'authSecret'] as const) {
    if (target[key] !== undefined && typeof target[key] !== 'string') throw new HttpError(400, `Invalid outbound ${key}`);
  }
  if (target.passUserJwt !== undefined && typeof target.passUserJwt !== 'boolean') throw new HttpError(400, 'Invalid outbound passUserJwt');
  const headers: Record<string, string> = {};
  if (target.authHeader) {
    try { validateHeaderName(target.authHeader); }
    catch { throw new HttpError(400, 'Invalid outbound authHeader'); }
  }
  if (target.authType === 'BEARER' || target.authType === 'API_KEY') {
    if (!target.authSecret?.trim()) throw new HttpError(400, 'Outbound authentication requires authSecret');
    const header = target.authHeader || (target.authType === 'BEARER' ? 'Authorization' : 'X-API-Key');
    const value = target.authType === 'BEARER' ? `Bearer ${target.authSecret}` : target.authSecret;
    try { validateHeaderValue(header, value); }
    catch { throw new HttpError(400, 'Invalid outbound credential header value'); }
    headers[header] = value;
  }
  if (target.authType === 'INTERNAL_JWT' || target.passUserJwt === true) {
    for (const key of Object.keys(headers)) if (key.toLowerCase() === 'x-internal-user-token') delete headers[key];
    headers['X-Internal-User-Token'] = userJwt;
  }
  return headers;
}
