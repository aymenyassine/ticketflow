import { inject, Injectable } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';

// Keep unresolved operations separate across accounts, reloads and changes of selection.
@Injectable({ providedIn: 'root' })
export class OperationKeyService {
  private auth = inject(AuthService);
  private memory = new Map<string, string>();
  begin(...parts: (string | number)[]) {
    const name = 'ticketflow.operation.' + JSON.stringify([this.auth.subject(), ...parts]);
    let key = this.memory.get(name);
    try {
      key ??= sessionStorage.getItem(name) ?? undefined;
    } catch {
      /* memory only */
    }
    key ??= crypto.randomUUID();
    this.memory.set(name, key);
    try {
      sessionStorage.setItem(name, key);
    } catch {
      /* memory only */
    }
    return {
      key,
      complete: () => {
        this.memory.delete(name);
        try {
          sessionStorage.removeItem(name);
        } catch {
          /* memory only */
        }
      },
    };
  }
}
