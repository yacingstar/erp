// Runs before every test file (vite.config.ts > test.setupFiles).
import { configure } from '@testing-library/react'

// findBy... / waitFor wait up to 5 s (default 1 s): antd is slow in jsdom, especially with many test files in parallel.
configure({ asyncUtilTimeout: 5000 })

// jsdom has no window.matchMedia; antd uses it for responsive components
if (!window.matchMedia) {
  window.matchMedia = (query: string) =>
    ({
      matches: false,
      media: query,
      onchange: null,
      addListener: () => {},
      removeListener: () => {},
      addEventListener: () => {},
      removeEventListener: () => {},
      dispatchEvent: () => false,
    }) as MediaQueryList
}

// jsdom has no ResizeObserver either; antd's Table, Tabs and Drawer measure their size with it.
if (!('ResizeObserver' in window)) {
  class ResizeObserverStub {
    observe() {}
    unobserve() {}
    disconnect() {}
  }
  Object.defineProperty(window, 'ResizeObserver', { value: ResizeObserverStub, writable: true, configurable: true })
  Object.defineProperty(globalThis, 'ResizeObserver', { value: ResizeObserverStub, writable: true, configurable: true })
}
