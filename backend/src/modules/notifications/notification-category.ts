/**
 * The bottom-bar tab a notification counts toward. It follows the first part
 * of the notification type, e.g. `expense.created` counts toward `expenses`.
 */
export const notificationCategories = [
  'chat',
  'expenses',
  'chores',
  'home',
  'room',
] as const;
export type NotificationCategory = (typeof notificationCategories)[number];

const byPrefix: Record<string, NotificationCategory> = {
  message: 'chat',
  expense: 'expenses',
  payment: 'expenses',
  charge: 'expenses',
  fund: 'expenses',
  chore: 'chores',
  shopping: 'chores',
  announcement: 'home',
  poll: 'home',
  event: 'home',
  issue: 'home',
  inventory: 'home',
  asset: 'home',
  join: 'room',
  absence: 'room',
  leave: 'room',
  deposit: 'room',
  member: 'room',
  room: 'room',
};

export function categoryOf(type: string): NotificationCategory {
  const category = byPrefix[type.split('.')[0]];
  if (!category) throw new TypeError(`Unknown notification type ${type}`);
  return category;
}
