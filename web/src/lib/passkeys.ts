// SPDX-License-Identifier: AGPL-3.0-or-later
// Passkeys (WebAuthn) in the browser: the server sends options as JSON with base64url binary
// fields; the answer goes back as PublicKeyCredential.toJSON() (built by hand where it's missing).
import { api } from './api';

export interface PasskeyOptions { challengeId: string; publicKey: Record<string, unknown> }
export interface Passkey { id: string; label: string; createdAt: string; lastUsed?: string | null }

/** Passkeys need a browser that has them and a secure page (HTTPS, or localhost). */
export function passkeysAvailable(): boolean {
  return typeof window !== 'undefined' && window.isSecureContext && 'PublicKeyCredential' in window && !!navigator.credentials;
}

function fromB64url(s: string): ArrayBuffer {
  const b = atob(s.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(s.length / 4) * 4, '='));
  const out = new Uint8Array(b.length);
  for (let i = 0; i < b.length; i++) out[i] = b.charCodeAt(i);
  return out.buffer;
}

function toB64url(buf: ArrayBuffer | null | undefined): string | undefined {
  if (!buf) return undefined;
  let s = '';
  for (const byte of new Uint8Array(buf)) s += String.fromCharCode(byte);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

function creationOptions(o: Json): CredentialCreationOptions {
  return { publicKey: {
    ...o,
    challenge: fromB64url(o.challenge),
    user: { ...o.user, id: fromB64url(o.user.id) },
    excludeCredentials: (o.excludeCredentials ?? []).map((c: Json) => ({ ...c, id: fromB64url(c.id) })),
  } as PublicKeyCredentialCreationOptions };
}

function requestOptions(o: Json): CredentialRequestOptions {
  return { publicKey: { ...o, challenge: fromB64url(o.challenge) } as PublicKeyCredentialRequestOptions };
}

/** The credential as JSON, the shape the server reads. */
function credentialJson(c: PublicKeyCredential): Json {
  const own = (c as PublicKeyCredential & { toJSON?: () => Json }).toJSON;
  if (typeof own === 'function') return own.call(c);
  const created = c.response as AuthenticatorAttestationResponse;
  const asserted = c.response as AuthenticatorAssertionResponse;
  return {
    id: c.id, rawId: toB64url(c.rawId), type: c.type, clientExtensionResults: c.getClientExtensionResults?.() ?? {},
    response: 'attestationObject' in c.response
      ? { clientDataJSON: toB64url(created.clientDataJSON), attestationObject: toB64url(created.attestationObject), transports: created.getTransports?.() ?? [] }
      : { clientDataJSON: toB64url(asserted.clientDataJSON), authenticatorData: toB64url(asserted.authenticatorData), signature: toB64url(asserted.signature), userHandle: toB64url(asserted.userHandle) },
  };
}

/** Words for what went wrong, for the common browser refusals. */
export function passkeyError(e: unknown): string {
  if (e instanceof DOMException) {
    if (e.name === 'NotAllowedError') return 'Cancelled, or no passkey was chosen.';
    if (e.name === 'InvalidStateError') return 'This device already has a passkey for this account.';
    if (e.name === 'SecurityError') return 'Passkeys need this site on HTTPS (with a domain name, not an IP address).';
  }
  return e instanceof Error ? e.message : 'Something went wrong';
}

/** Signs in with a passkey the browser offers; returns the new token. */
export async function signInWithPasskey(deviceLabel: string): Promise<{ token: string }> {
  const o = await api.post<PasskeyOptions>('/auth/passkey/options', {});
  const cred = await navigator.credentials.get(requestOptions(o.publicKey)) as PublicKeyCredential | null;
  if (!cred) throw new Error('No passkey was chosen.');
  return api.post<{ token: string }>('/auth/passkey', { challengeId: o.challengeId, credential: credentialJson(cred), deviceLabel });
}

/** Adds a passkey on this device to the signed-in account (after checking the password). */
export async function addPasskey(password: string, label: string): Promise<Passkey> {
  const o = await api.post<PasskeyOptions>('/account/passkeys/options', { password });
  const cred = await navigator.credentials.create(creationOptions(o.publicKey)) as PublicKeyCredential | null;
  if (!cred) throw new Error('No passkey was made.');
  return api.post<Passkey>('/account/passkeys', { challengeId: o.challengeId, credential: credentialJson(cred), label });
}
