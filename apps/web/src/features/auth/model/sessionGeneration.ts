import type { SessionTicket } from "../types/session";

export function isCurrentSessionGeneration(
  session: { ticket: () => SessionTicket | undefined },
  generation: number | undefined,
) {
  return session.ticket()?.generation === generation;
}
