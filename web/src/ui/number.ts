/** A count as the language of the page writes it: 1951 is "1.951" in Vietnamese. */
export const number = (value: number) => value.toLocaleString(document.documentElement.lang || undefined);
