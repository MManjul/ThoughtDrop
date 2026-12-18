/**
 * ThoughtDrop Vault Crypto (Web Crypto API)
 * Cross-platform PBKDF2 (HMAC-SHA256, 100k iterations) + AES-256-GCM.
 * Format: "<ivBase64>:<cipherWithAuthTagBase64>"
 */

const VERIFIER_TEXT = 'THOUGHTDROP_VAULT_OK';
const PBKDF2_ITERATIONS = 100000;

function bytesToBase64(bytes) {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin);
}

function base64ToBytes(b64) {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) {
    out[i] = bin.charCodeAt(i);
  }
  return out;
}

export function generateSaltBase64() {
  const salt = crypto.getRandomValues(new Uint8Array(16));
  return bytesToBase64(salt);
}

export async function deriveVaultKey(pin, saltBase64) {
  const enc = new TextEncoder();
  const baseKey = await crypto.subtle.importKey(
    'raw',
    enc.encode(String(pin)),
    'PBKDF2',
    false,
    ['deriveKey']
  );
  return crypto.subtle.deriveKey(
    {
      name: 'PBKDF2',
      salt: base64ToBytes(saltBase64),
      iterations: PBKDF2_ITERATIONS,
      hash: 'SHA-256'
    },
    baseKey,
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt', 'decrypt']
  );
}

export async function encryptVaultText(plainText, cryptoKey) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const enc = new TextEncoder();
  const cipherBuf = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv },
    cryptoKey,
    enc.encode(String(plainText || ''))
  );
  return `${bytesToBase64(iv)}:${bytesToBase64(new Uint8Array(cipherBuf))}`;
}

export async function decryptVaultText(payload, cryptoKey) {
  if (!payload || !payload.includes(':')) {
    throw new Error('Invalid encrypted payload');
  }
  const [ivB64, cipherB64] = payload.split(':');
  const iv = base64ToBytes(ivB64);
  const cipherBytes = base64ToBytes(cipherB64);
  const plainBuf = await crypto.subtle.decrypt(
    { name: 'AES-GCM', iv },
    cryptoKey,
    cipherBytes
  );
  return new TextDecoder().decode(plainBuf);
}

export async function createPinVerifier(cryptoKey) {
  return encryptVaultText(VERIFIER_TEXT, cryptoKey);
}

export async function verifyPinWithVerifier(pin, saltBase64, pinVerifier) {
  const key = await deriveVaultKey(pin, saltBase64);
  const text = await decryptVaultText(pinVerifier, key);
  if (text !== VERIFIER_TEXT) {
    throw new Error('Incorrect PIN');
  }
  return key;
}

export function generateStrongPassword(length = 16) {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_';
  const rand = crypto.getRandomValues(new Uint32Array(length));
  let out = '';
  for (let i = 0; i < length; i++) {
    out += chars[rand[i] % chars.length];
  }
  return out;
}

export function generateRecoveryCode() {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  const arr = crypto.getRandomValues(new Uint8Array(12));
  const raw = Array.from(arr, b => alphabet[b % alphabet.length]).join('');
  return `TD-${raw.slice(0, 4)}-${raw.slice(4, 8)}-${raw.slice(8, 12)}`;
}

export async function createRecoveryBlob(pin, recoveryCode, saltBase64) {
  const normalized = String(recoveryCode || '').trim().toUpperCase();
  const recoveryKey = await deriveVaultKey(normalized, saltBase64);
  return encryptVaultText(String(pin), recoveryKey);
}

export async function recoverPinFromBlob(recoveryCode, saltBase64, recoveryBlob) {
  const normalized = String(recoveryCode || '').trim().toUpperCase();
  const recoveryKey = await deriveVaultKey(normalized, saltBase64);
  return decryptVaultText(recoveryBlob, recoveryKey);
}
