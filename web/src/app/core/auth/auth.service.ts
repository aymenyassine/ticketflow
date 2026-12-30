import { computed, Injectable, signal } from '@angular/core';

export const ACCESS_TOKEN_STORAGE_KEY = 'ticketflow_access_token';

const BASE64_URL_SEGMENT_REGEX = /^[A-Za-z0-9_-]+$/;

interface JwtClaims {
  readonly expiresAt: number | null;
  readonly sub: string | null;
  readonly roles: readonly string[];
  readonly ticketEvents: readonly string[];
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function decodeBase64UrlSegment(segment: string): string | null {
  if (!BASE64_URL_SEGMENT_REGEX.test(segment)) {
    return null;
  }
  const normalized = segment.replace(/-/g, '+').replace(/_/g, '/');
  const paddingLength = (4 - (normalized.length % 4)) % 4;
  const padded = normalized + '='.repeat(paddingLength);
  try {
    const binary = atob(padded);
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    return new TextDecoder().decode(bytes);
  } catch {
    return null;
  }
}

function extractRoles(payload: Record<string, unknown>): readonly string[] {
  const realmAccess = payload['realm_access'];
  if (!isRecord(realmAccess)) {
    return [];
  }
  const rawRoles = realmAccess['roles'];
  if (!Array.isArray(rawRoles)) {
    return [];
  }
  return rawRoles.filter((role): role is string => typeof role === 'string' && role.trim().length > 0);
}

function decodeJwtPayload(rawToken: string | null): JwtClaims | null {
  if (rawToken === null) {
    return null;
  }
  const trimmed = rawToken.trim();
  if (trimmed.length === 0) {
    return null;
  }
  const segments = trimmed.split('.');
  if (segments.length !== 3) {
    return null;
  }
  const [headerSegment, payloadSegment, signatureSegment] = segments;
  if (
    !headerSegment ||
    !payloadSegment ||
    !signatureSegment ||
    !BASE64_URL_SEGMENT_REGEX.test(headerSegment) ||
    !BASE64_URL_SEGMENT_REGEX.test(signatureSegment)
  ) {
    return null;
  }

  const decodedJson = decodeBase64UrlSegment(payloadSegment);
  if (decodedJson === null) {
    return null;
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(decodedJson);
  } catch {
    return null;
  }

  if (!isRecord(parsed)) {
    return null;
  }

  const exp = parsed['exp'];
  if (typeof exp === 'number' && Number.isFinite(exp) && exp * 1000 <= Date.now()) {
    return null;
  }

  const rawSub = parsed['sub'];
  const sub = typeof rawSub === 'string' && rawSub.trim().length > 0 ? rawSub.trim() : null;
  const roles = extractRoles(parsed);
  const rawEvents = parsed['ticket_events'];
  const ticketEvents = Array.isArray(rawEvents)
    ? rawEvents.filter((item): item is string => typeof item === 'string' && item.trim().length > 0)
    : typeof rawEvents === 'string' && rawEvents.trim().length > 0
      ? rawEvents.split(',').map((item) => item.trim()).filter(Boolean)
      : [];

  return { sub, roles, ticketEvents, expiresAt: typeof exp === 'number' ? exp * 1000 : null };
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly tokenSignal = signal<string | null>(this.readInitialToken());
  private readonly claims = computed<JwtClaims | null>(() => decodeJwtPayload(this.tokenSignal()));

  readonly token = this.tokenSignal.asReadonly();
  readonly expiresAt = computed(() => this.claims()?.expiresAt ?? null);
  readonly isAuthenticated = computed<boolean>(() => this.claims() !== null);
  readonly subject = computed<string | null>(() => this.claims()?.sub ?? null);
  readonly roles = computed<readonly string[]>(() => this.claims()?.roles ?? []);
  readonly ticketEvents = computed<readonly string[]>(() => this.claims()?.ticketEvents ?? []);

  hasAnyRole(requiredRoles: readonly string[]): boolean {
    const activeRoles = this.roles();
    return requiredRoles.some((role) => activeRoles.includes(role));
  }

  setToken(rawToken: string): boolean {
    const trimmed = rawToken.trim();
    if (decodeJwtPayload(trimmed) === null) {
      this.clearSession();
      return false;
    }
    this.writeStorage(trimmed);
    this.tokenSignal.set(trimmed);
    return true;
  }

  clearSession(): void {
    this.removeStorage();
    this.tokenSignal.set(null);
  }

  private readInitialToken(): string | null {
    const stored = this.readStorage();
    if (stored === null) {
      return null;
    }
    if (decodeJwtPayload(stored) === null) {
      this.removeStorage();
      return null;
    }
    return stored;
  }

  private readStorage(): string | null {
    if (typeof sessionStorage === 'undefined') {
      return null;
    }
    try {
      return sessionStorage.getItem(ACCESS_TOKEN_STORAGE_KEY);
    } catch {
      return null;
    }
  }

  private writeStorage(token: string): void {
    if (typeof sessionStorage === 'undefined') {
      return;
    }
    try {
      sessionStorage.setItem(ACCESS_TOKEN_STORAGE_KEY, token);
    } catch {
      // Ignore storage quota / privacy mode errors; in-memory signal remains active.
    }
  }

  private removeStorage(): void {
    if (typeof sessionStorage === 'undefined') {
      return;
    }
    try {
      sessionStorage.removeItem(ACCESS_TOKEN_STORAGE_KEY);
    } catch {
      // Ignore storage errors on cleanup.
    }
  }
}
