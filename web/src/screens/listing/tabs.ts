import { lazy, type ComponentType } from 'react';

type Loader = () => Promise<{ default: ComponentType }>;
export type ListingTab = { id: string; messageKey: string; flag: string; permission: string };

const loaders = {
  CONTENT: () => import('./content'),
  ASSETS: () => import('./assets'),
  HISTORY: () => import('./history'),
} satisfies Record<string, Loader>;

export function registerTabs(definitions: Readonly<Record<string, Loader>>) {
  const components = new Map(Object.entries(definitions).map(([id, load]) => [id, lazy(load)]));
  return (tab: ListingTab) => components.get(tab.id);
}

export const listingTab = registerTabs(loaders);
