import '@testing-library/jest-dom/vitest';
import { vi } from 'vitest';

// Node can expose a storage getter before Vitest installs the jsdom globals.
const browser = (globalThis as typeof globalThis & { jsdom?: { window: Window } }).jsdom?.window;
if (browser && typeof globalThis.localStorage === 'undefined') {
  vi.stubGlobal('localStorage', browser.localStorage);
}
