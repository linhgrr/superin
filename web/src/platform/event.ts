/** A one-shot event: a missed emission is dropped, as Kotlin's SharedFlow with no collector. */
export function event<T>() {
  const fns = new Set<(v: T) => void>();
  return {
    on: (fn: (v: T) => void): (() => void) => {
      fns.add(fn);
      return () => void fns.delete(fn);
    },
    emit: (v: T) => fns.forEach((fn) => fn(v)),
  };
}
