/** Lowercase with accents stripped. đ is mapped by hand: Unicode does not decompose it (StoreScreen.kt). */
export const foldForSearch = (text: string): string =>
  text.toLowerCase().normalize("NFD").replace(/\p{Mn}+/gu, "").replace(/đ/g, "d");

/** Case- and accent-blind containment in any field (spec §3 Store search); a blank query matches all. */
export function matchesQuery(query: string, ...fields: (string | null | undefined)[]): boolean {
  const q = foldForSearch(query.trim());
  return q === "" || fields.some((f) => f != null && foldForSearch(f).includes(q));
}
