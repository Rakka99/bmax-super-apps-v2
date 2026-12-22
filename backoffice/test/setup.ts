import { afterEach } from "vitest";
import { cleanup } from "@testing-library/react";

afterEach(() => {
  cleanup();
  document.body.style.overflow = "";
});

Object.defineProperty(window, "matchMedia", {
  configurable: true,
  writable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  }),
});

Object.defineProperty(window, "requestAnimationFrame", {
  configurable: true,
  writable: true,
  value: (callback: FrameRequestCallback) =>
    window.setTimeout(() => callback(window.performance.now()), 0),
});

// jsdom has no layout engine. Give connected elements a non-empty client rect
// so the focus-trap visibility check behaves like it does in a browser.
Object.defineProperty(HTMLElement.prototype, "getClientRects", {
  configurable: true,
  value() {
    if (!this.isConnected) return [];
    return [
      {
        x: 0,
        y: 0,
        top: 0,
        left: 0,
        right: 1,
        bottom: 1,
        width: 1,
        height: 1,
        toJSON: () => ({}),
      },
    ];
  },
});
