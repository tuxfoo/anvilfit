/**
 * Up to two initials: the first letter or digit of each of the first two words that have one, so
 * "Sam (demo coach)" is "SD", not "S(". Same rule as core's initials() on Android.
 */
export function initials(name: string): string {
  const letters = name.trim().split(/\s+/)
    .map((word) => word.match(/[\p{L}\p{N}]/u)?.[0])
    .filter((c): c is string => !!c)
    .slice(0, 2);
  return letters.join('').toUpperCase() || '?';
}
