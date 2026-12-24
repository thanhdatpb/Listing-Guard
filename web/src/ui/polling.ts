import { useRef } from 'react';

const EVERY_MS = 5000;
const FOR_MS = 120_000;

/**
 * When a query asks again for something the server still works on, such as an answer of the USPTO or a check that runs: every five seconds, for two minutes from when
 * that was first seen. The next time it waits starts a new two minutes. The key tells the queries of one screen apart.
 */
export function usePolling() {
  const since = useRef(new Map<string, number>());
  return (key: string, pending: boolean | undefined) => {
    if (!pending) {
      since.current.delete(key);
      return false;
    }
    const start = since.current.get(key) ?? Date.now();
    since.current.set(key, start);
    return Date.now() - start < FOR_MS ? EVERY_MS : false;
  };
}
