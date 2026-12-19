/** A push to one device. Every value is a string, as FCM data messages require. */
export interface PushMessage {
  token: string;
  data: Record<string, string>;
}

/**
 * Delivers pushes to devices. FCM in production; tests and machines without
 * Firebase credentials use a sender that delivers nothing.
 */
export interface PushSender {
  /** Sends every message and returns the tokens the push service no longer knows. */
  send(messages: PushMessage[]): Promise<string[]>;
}

export const PUSH_SENDER = Symbol('PUSH_SENDER');
